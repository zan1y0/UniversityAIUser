# -*- coding: utf-8 -*-
"""跨域迁移评估：源域训练 → 目标域测试，对比有无域对抗。

三个对照配置（同一目标域测试集）：
    ① source-only      只用轨 A 训练，直接测轨 B          → 跨域掉点最大的基线
    ② mixed            轨 A + 轨 B 混合训练，无域对抗       → 混合但不管域差异
    ③ mixed + DANN     轨 A + 轨 B 混合训练 + GRL          → 域不变表示

指标看两个：
    in-domain AUC   目标域内部划分的 test AUC（同分布上界）
    cross AUC       源域训练后在目标域 test 上的 AUC
    掉点 = in-domain - cross（越小越说明迁移好）

对外接口:
    build_domain_loader(track, ...)   -> DataLoader（带域标签）
    run_transfer(...)                 -> dict
"""
from __future__ import annotations

import numpy as np
import pandas as pd
import torch
import torch.nn.functional as F
from sklearn.metrics import roc_auc_score
from torch.utils.data import ConcatDataset, DataLoader, Dataset

from .data import KTDataset, build_sequences, collate_fn, load_vocab
from .evaluate import evaluate_frame, save_metrics
from .features import build_difficulty_stats, build_features, load_events, make_split
from .models.dann import IDSFreeDANN, grl, schedule_lambda
from .train import ROOT, set_seed

CKPT = ROOT / "outputs" / "checkpoints"


class DomainDataset(Dataset):
    """在 KTDataset 外包一层，附上域标签（0=源域，1=目标域）。"""

    def __init__(self, base: KTDataset, domain: int):
        self.base = base
        self.domain = domain

    def __len__(self) -> int:
        return len(self.base)

    def __getitem__(self, i: int) -> dict:
        item = self.base[i]
        item["domain"] = self.domain
        return item


def _seqs_and_norm(track: str, id_free: bool = True):
    """构建某条轨的序列与标准化参数（ID-Free 时 ids 会被置 PAD）。"""
    df = load_events(track)
    vocab = load_vocab(track)
    tr_raw, va_raw, te_raw = make_split(df, track)
    train_uids = set(tr_raw["uid"].unique())
    prior = float(tr_raw["correct"].mean())
    diff_stats = build_difficulty_stats(tr_raw)
    feat_df = build_features(df, diff_stats, prior, train_uids)

    tr_df = feat_df[feat_df["uid"].isin(train_uids)]
    va_df = feat_df[feat_df["uid"].isin(set(va_raw["uid"].unique()))]
    te_df = feat_df[feat_df["uid"].isin(set(te_raw["uid"].unique()))]

    seq_tr = build_sequences(tr_df, vocab, "knowledge_id", 100)
    seq_va = build_sequences(va_df, vocab, "knowledge_id", 100)
    seq_te = build_sequences(te_df, vocab, "knowledge_id", 100)

    arr = np.concatenate([s["feat"] for s in seq_tr], axis=0)
    mean = arr.mean(axis=0).astype("float32")
    std = arr.std(axis=0).astype("float32")
    std[std < 1e-6] = 1.0
    return {"train": seq_tr, "val": seq_va, "test": seq_te,
            "mean": mean, "std": std, "n_items": len(vocab["knowledge"]),
            "prior": prior}


def _loader(seqs, mean, std, domain=None, batch_size=256, shuffle=False):
    base = KTDataset(seqs, mean, std, id_free=True)
    ds = DomainDataset(base, domain) if domain is not None else base
    return DataLoader(ds, batch_size=batch_size, shuffle=shuffle,
                      collate_fn=collate_fn, num_workers=0)


def _train_one(model, loaders, device, epochs, lr, use_dann, patience=8):
    """训练循环。use_dann=True 时同时优化主任务 + 域分类（经 GRL）。"""
    opt = torch.optim.Adam(model.parameters(), lr=lr, weight_decay=1e-5)
    ld_tr, ld_va, ld_te = loaders
    best_auc, best_state, bad = -1.0, None, 0
    hist = []
    total_steps = epochs * max(len(ld_tr), 1)
    step = 0
    for ep in range(1, epochs + 1):
        model.train()
        tot_main, tot_dom, n = 0.0, 0.0, 0
        for batch in ld_tr:
            step += 1
            lam = schedule_lambda(min(step / max(total_steps, 1), 1.0)) if use_dann else 0.0
            ids = batch["ids"].to(device)
            resp_in = batch["resp_in"].to(device)
            feat = batch["feat"].to(device)
            label = batch["label"].to(device)
            mask = batch["mask"].to(device)
            domain = batch["domain"].to(device)

            h = model.encode(resp_in, feat)              # [B,L,H]
            logit_main = model.head_main(h).squeeze(-1)
            lv = F.binary_cross_entropy_with_logits(logit_main, label, reduction="none")
            main_loss = (lv * mask).sum() / mask.sum().clamp(min=1.0)
            loss = main_loss
            if use_dann:
                # 取每条序列最后一个有效步的隐状态作为全局表示，做域分类
                last = (mask.sum(1) - 1).long().clamp(min=0)
                g = h[torch.arange(h.size(0), device=device), last]
                logit_dom = model.head_domain(grl(g, lam))
                loss = main_loss + F.cross_entropy(logit_dom, domain)
            opt.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            opt.step()
            tot_main += float(main_loss.item())
            n += 1
        va = _predict(model, ld_va, device)
        auc = float(roc_auc_score(va["y"], va["p"]))
        hist.append({"epoch": ep, "loss": round(tot_main / max(n, 1), 4),
                     "val_auc": round(auc, 4)})
        mark = ""
        if auc > best_auc:
            best_auc, bad = auc, 0
            best_state = {k: v.detach().clone() for k, v in model.state_dict().items()}
            mark = " *"
        else:
            bad += 1
        print(f"  epoch {ep:3d}  loss={tot_main / max(n, 1):.4f}  val_auc={auc:.4f}{mark}")
        if bad >= patience:
            print(f"  早停：验证 AUC 连续 {patience} 轮未提升")
            break
    model.load_state_dict(best_state)
    return model, hist, best_auc


def _grl_unused(x, lam):
    return grl(x, lam)


@torch.no_grad()
def _predict(model, loader, device) -> dict:
    model.eval()
    ps, ys, cnts = [], [], []
    for batch in loader:
        ids = batch["ids"].to(device)
        resp_in = batch["resp_in"].to(device)
        feat = batch["feat"].to(device)
        mask = batch["mask"].to(device)
        out = model(ids, resp_in, feat, 0.0)
        logit = out[0] if isinstance(out, tuple) else out
        m = mask > 0
        ps.append(torch.sigmoid(logit)[m].cpu().numpy())
        ys.append(batch["label"].to(device)[m].cpu().numpy())
        cnts.append(batch["skill_cnt_raw"].to(device)[m].cpu().numpy())
    return {"p": np.concatenate(ps), "y": np.concatenate(ys), "cnt": np.concatenate(cnts)}


def run_transfer(source: str = "a", target: str = "b", epochs: int = 15,
                 hidden: int = 64, lr: float = 1e-3, batch_size: int = 256,
                 device: str | None = None, seed: int = 42,
                 target_ratio: float = 1.0) -> dict:
    """跑三个对照：source-only / mixed / mixed+DANN。

    target_ratio < 1 时只用目标域训练集的一部分（模拟"目标域标注很少"的半监督场景）。
    """
    dev = device or ("cuda" if torch.cuda.is_available() else "cpu")
    set_seed(seed)

    src = _seqs_and_norm(source)
    tgt = _seqs_and_norm(target)
    print(f"[域] 源={source.upper()} 序列 {len(src['train'])}  "
          f"目标={target.upper()} 序列 {len(tgt['train'])}")

    # 统一标准化参数：用源域训练集（部署时也只有源域统计）
    mean, std = src["mean"], src["std"]

    if target_ratio < 1.0:
        k = int(len(tgt["train"]) * target_ratio)
        tgt_train_seqs = tgt["train"][:k]
    else:
        tgt_train_seqs = tgt["train"]

    ld_src = _loader(src["train"], mean, std, domain=0, batch_size=batch_size, shuffle=True)
    ld_tgt = _loader(tgt_train_seqs, mean, std, domain=1, batch_size=batch_size, shuffle=True)
    ld_mix = DataLoader(ConcatDataset([ld_src.dataset, ld_tgt.dataset]),
                        batch_size=batch_size, shuffle=True,
                        collate_fn=collate_fn, num_workers=0)
    ld_tgt_val = _loader(tgt["val"], mean, std, batch_size=batch_size)
    ld_tgt_test = _loader(tgt["test"], mean, std, batch_size=batch_size)

    results: dict = {"source": source, "target": target,
                     "target_ratio": target_ratio, "seed": seed,
                     "configs": {}}

    def _eval_and_record(tag, model, ld_train, use_dann):
        model, hist, best_val = _train_one(model, (ld_train, ld_tgt_val, ld_tgt_test),
                                           dev, epochs, lr, use_dann)
        te = _predict(model, ld_tgt_test, dev)
        frame = pd.DataFrame({"correct": te["y"].astype(int), "skill_cnt": te["cnt"]})
        res = evaluate_frame(frame, te["p"], tag, target, "test")
        results["configs"][tag] = {
            "test_auc": res["overall"]["auc"],
            "acc": res["overall"]["acc"],
            "f1": res["overall"]["f1"],
            "best_val_auc": round(best_val, 4),
            "by_sample_count": res["by_sample_count"],
            "history": hist,
        }
        print(f"  [{tag}] 目标域 test AUC={res['overall']['auc']}  "
              f"ACC={res['overall']['acc']}")
        return model

    # ① source-only：只用源域训练
    m1 = IDSFreeDANN(hidden=hidden).to(dev)
    _eval_and_record("source_only", m1, ld_src, use_dann=False)
    torch.save({"state_dict": m1.state_dict(),
                "meta": {"type": "idfree-dann", "hidden": hidden,
                         "mean": mean.tolist(), "std": std.tolist()}},
               CKPT / f"dann_sourceonly_{source}2{target}.pt")

    # ② mixed：两域混合，无对抗
    m2 = IDSFreeDANN(hidden=hidden).to(dev)
    _eval_and_record("mixed", m2, ld_mix, use_dann=False)

    # ③ mixed + DANN：两域混合 + GRL
    m3 = IDSFreeDANN(hidden=hidden).to(dev)
    _eval_and_record("mixed_dann", m3, ld_mix, use_dann=True)
    torch.save({"state_dict": m3.state_dict(),
                "meta": {"type": "idfree-dann", "hidden": hidden,
                         "mean": mean.tolist(), "std": std.tolist()}},
               CKPT / f"dann_{source}2{target}.pt")

    # 掉点对比：以 mixed_dann 与 mixed 的差衡量域对抗收益
    a = results["configs"]["mixed"]["test_auc"]
    b = results["configs"]["mixed_dann"]["test_auc"]
    c = results["configs"]["source_only"]["test_auc"]
    results["comparison"] = {
        "source_only_auc": c,
        "mixed_auc": a,
        "mixed_dann_auc": b,
        "dann_gain_vs_mixed": round((b - a) if (b is not None and a is not None) else 0.0, 4),
        "mixed_gain_vs_source_only": round((a - c) if (a is not None and c is not None) else 0.0, 4),
    }
    save_metrics(results, f"transfer_{source}2{target}", target)
    print(f"\n[汇总] 源 {source.upper()} → 目标 {target.upper()}："
          f"source_only={c}  mixed={a}  mixed+DANN={b}")
    return results
