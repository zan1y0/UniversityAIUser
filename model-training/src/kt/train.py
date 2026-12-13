# -*- coding: utf-8 -*-
"""知识追踪统一训练流程：数据装配 → 训练 → 早停 → 多种子 → 指标落盘。

支持模型: dkt / sakt / akt / gkt（gkt 需先建图）

对外接口:
    build_all(track, ...)  -> dict（datasets / loaders / meta）
    run_track(track, model, ...)  -> dict（汇总结果）
"""
from __future__ import annotations

import json
import shutil
import time
from pathlib import Path

import numpy as np
import pandas as pd
import torch
import torch.nn.functional as F
from sklearn.metrics import roc_auc_score
from torch.utils.data import DataLoader

from .data import (
    KTDataset,
    build_sequences,
    collate_fn,
    compute_norm,
    load_vocab,
    num_items,
)
from .evaluate import evaluate_frame, save_metrics
from .features import build_difficulty_stats, build_features, load_events, make_split
from .graph import build_adj, graph_stats
from .models import AKT, DKT, GKT, SAKT

ROOT = Path(__file__).resolve().parents[2]
CKPT = ROOT / "outputs" / "checkpoints"
FIGS = ROOT / "outputs" / "figs"

MODEL_NAMES = ("dkt", "sakt", "akt", "gkt")


def set_seed(seed: int) -> None:
    np.random.seed(seed)
    torch.manual_seed(seed)
    torch.cuda.manual_seed_all(seed)


def build_model(name: str, n_items: int, adj=None, hidden: int = 128,
                dropout: float = 0.3) -> torch.nn.Module:
    name = name.lower()
    if name == "dkt":
        return DKT(n_items, n_feat=8, hidden=hidden, dropout=dropout)
    if name == "sakt":
        return SAKT(n_items, n_feat=8, emb_dim=hidden // 2, heads=4, dropout=dropout)
    if name == "akt":
        return AKT(n_items, n_feat=8, emb_dim=hidden // 2, heads=4, dropout=dropout)
    if name == "gkt":
        if adj is None:
            raise ValueError("GKT 需要先构建邻接矩阵（adj 不能为 None）")
        return GKT(n_items, adj, n_feat=8, hidden=hidden, dropout=dropout)
    raise ValueError(f"未知模型 {name}，可选 {MODEL_NAMES}")


def build_all(track: str, field: str = "knowledge_id", max_len: int = 100,
              batch_size: int = 256, split_seed: int = 42,
              id_free: bool = False) -> dict:
    t0 = time.time()
    df = load_events(track)
    vocab = load_vocab(track)
    n_items = num_items(vocab, field)

    tr_raw, va_raw, te_raw = make_split(df, track, split_seed)
    train_uids = set(tr_raw["uid"].unique())
    prior = float(tr_raw["correct"].mean())
    diff_stats = build_difficulty_stats(tr_raw)
    feat_df = build_features(df, diff_stats, prior, train_uids)

    tr_df = feat_df[feat_df["uid"].isin(train_uids)]
    va_df = feat_df[feat_df["uid"].isin(set(va_raw["uid"].unique()))]
    te_df = feat_df[feat_df["uid"].isin(set(te_raw["uid"].unique()))]

    seq_tr = build_sequences(tr_df, vocab, field, max_len)
    seq_va = build_sequences(va_df, vocab, field, max_len)
    seq_te = build_sequences(te_df, vocab, field, max_len)
    mean, std = compute_norm(seq_tr)

    ds_tr = KTDataset(seq_tr, mean, std, id_free=id_free)
    ds_va = KTDataset(seq_va, mean, std, id_free=id_free)
    ds_te = KTDataset(seq_te, mean, std, id_free=id_free)
    ld_tr = DataLoader(ds_tr, batch_size=batch_size, shuffle=True,
                       collate_fn=collate_fn, num_workers=0, drop_last=False)
    ld_va = DataLoader(ds_va, batch_size=batch_size, shuffle=False,
                       collate_fn=collate_fn, num_workers=0)
    ld_te = DataLoader(ds_te, batch_size=batch_size, shuffle=False,
                       collate_fn=collate_fn, num_workers=0)

    meta = {
        "track": track,
        "field": field,
        "n_items": n_items,
        "prior": prior,
        "n_seq": {"train": len(seq_tr), "val": len(seq_va), "test": len(seq_te)},
        "n_step": {"train": int(sum(s["ids"].shape[0] for s in seq_tr)),
                   "val": int(sum(s["ids"].shape[0] for s in seq_va)),
                   "test": int(sum(s["ids"].shape[0] for s in seq_te))},
        "mean": mean.tolist(),
        "std": std.tolist(),
    }
    print(f"[装配] 序列数 {meta['n_seq']}  步数 {meta['n_step']}  "
          f"id基数 {n_items}  耗时 {time.time() - t0:.1f}s")
    return {"ld_tr": ld_tr, "ld_va": ld_va, "ld_te": ld_te, "meta": meta}


def _forward_loss(model, batch, device, drop_id_p: float = 0.0, training: bool = True):
    """drop_id_p > 0 时按概率把知识点 id 替换为 PAD_ID（丢 ID 消融）。

    训练：每 batch 随机丢弃 p 比例的 id，迫使模型学会不看编号也能预测；
    评估：**全部**置 PAD，模拟部署条件（只有特征路可用）。
    """
    ids = batch["ids"].to(device, non_blocking=True)
    resp_in = batch["resp_in"].to(device, non_blocking=True)
    feat = batch["feat"].to(device, non_blocking=True)
    label = batch["label"].to(device, non_blocking=True)
    mask = batch["mask"].to(device, non_blocking=True)

    if drop_id_p > 0:
        pad = int(getattr(model, "n_items", int(ids.max().item())))
        if training:
            keep = torch.rand(ids.shape, device=ids.device) >= drop_id_p
            ids = torch.where(keep, ids, torch.full_like(ids, pad))
        else:
            ids = torch.full_like(ids, pad)

    logit = model(ids, resp_in, feat)
    loss_vec = F.binary_cross_entropy_with_logits(logit, label, reduction="none")
    loss = (loss_vec * mask).sum() / mask.sum().clamp(min=1.0)
    return loss, logit, mask


@torch.no_grad()
def predict(model, loader, device, drop_id_p: float = 0.0) -> dict:
    model.eval()
    ps, ys, cnts = [], [], []
    for batch in loader:
        _, logit, mask = _forward_loss(model, batch, device, drop_id_p, training=False)
        m = mask > 0
        ps.append(torch.sigmoid(logit)[m].cpu().numpy())
        ys.append(batch["label"].to(device)[m].cpu().numpy())
        cnts.append(batch["skill_cnt_raw"].to(device)[m].cpu().numpy())
    return {
        "p": np.concatenate(ps),
        "y": np.concatenate(ys),
        "cnt": np.concatenate(cnts),
    }


def _train_epoch(model, loader, opt, device, clip: float = 1.0,
                 drop_id_p: float = 0.0) -> float:
    model.train()
    total, n = 0.0, 0
    for batch in loader:
        opt.zero_grad(set_to_none=True)
        loss, _, _ = _forward_loss(model, batch, device, drop_id_p, training=True)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(model.parameters(), clip)
        opt.step()
        total += float(loss.item())
        n += 1
    return total / max(n, 1)


def run_track(track: str, model: str = "dkt", seeds: list[int] = (42,),
              epochs: int = 30, hidden: int = 128, dropout: float = 0.3,
              lr: float = 1e-3, weight_decay: float = 1e-5, patience: int = 10,
              batch_size: int = 256, field: str = "knowledge_id",
              max_len: int = 100, device: str | None = None,
              graph_mode: str = "auto", split_seed: int = 42,
              drop_id_p: float = 0.0) -> dict:
    name = model.lower()
    if name not in MODEL_NAMES:
        raise ValueError(f"未知模型 {model}，可选 {MODEL_NAMES}")
    dev = device or ("cuda" if torch.cuda.is_available() else "cpu")
    data = build_all(track, field, max_len, batch_size, split_seed)
    meta = data["meta"]
    n_items = meta["n_items"]
    ld_tr, ld_va, ld_te = data["ld_tr"], data["ld_va"], data["ld_te"]

    if drop_id_p > 0 and name in ("sakt", "akt"):
        raise ValueError(
            f"{name.upper()} 用 ids 做 attention 的 padding mask，全置 PAD 会让 mask 全屏蔽；"
            "丢 ID 消融请用 --model dkt 或 gkt"
        )

    adj = None
    if name == "gkt":
        adj = build_adj(track, n_items, graph_mode)
        meta["graph"] = {**graph_stats(adj), "mode": graph_mode}

    CKPT.mkdir(parents=True, exist_ok=True)
    FIGS.mkdir(parents=True, exist_ok=True)

    seed_results: list[dict] = []
    best_overall = {"val_auc": -1.0, "path": None, "seed": None}
    first_hist: list[dict] = []
    # 换划分复验 / 丢 ID 消融时加后缀，避免覆盖正式划分下的权重与指标
    tag = ""
    if split_seed != 42:
        tag += f"_sp{split_seed}"
    if drop_id_p > 0:
        tag += f"_noid{int(round(drop_id_p * 100))}"

    for seed in seeds:
        print(f"\n=== 轨 {track.upper()} | {name.upper()} | seed={seed} | device={dev}"
              f"{' | drop_id_p=' + str(drop_id_p) if drop_id_p else ''} ===")
        set_seed(seed)
        model_obj = build_model(name, n_items, adj, hidden, dropout).to(dev)
        opt = torch.optim.Adam(model_obj.parameters(), lr=lr, weight_decay=weight_decay)

        hist, best_auc, best_state, bad = [], -1.0, None, 0
        for ep in range(1, epochs + 1):
            t0 = time.time()
            tr_loss = _train_epoch(model_obj, ld_tr, opt, dev, drop_id_p=drop_id_p)
            va = predict(model_obj, ld_va, dev, drop_id_p=drop_id_p)
            va_auc = float(roc_auc_score(va["y"], va["p"]))
            hist.append({"epoch": ep, "train_loss": round(tr_loss, 4),
                         "val_auc": round(va_auc, 4)})
            mark = ""
            if va_auc > best_auc:
                best_auc = va_auc
                best_state = {k: v.detach().clone()
                              for k, v in model_obj.state_dict().items()}
                bad = 0
                mark = " *"
            else:
                bad += 1
            print(f"  epoch {ep:3d}  loss={tr_loss:.4f}  val_auc={va_auc:.4f}"
                  f"  ({time.time() - t0:.1f}s){mark}")
            if bad >= patience:
                print(f"  早停：验证 AUC 连续 {patience} 轮未提升")
                break

        if seed == seeds[0]:
            first_hist = hist

        model_obj.load_state_dict(best_state)
        te = predict(model_obj, ld_te, dev, drop_id_p=drop_id_p)
        frame = pd.DataFrame({"correct": te["y"].astype(int), "skill_cnt": te["cnt"]})
        res = evaluate_frame(frame, te["p"], name.upper(), track, "test")
        res["seed"] = seed
        res["best_val_auc"] = round(best_auc, 4)
        res["stopped_epoch"] = len(hist)
        seed_results.append(res)
        print(f"  [test] AUC={res['overall']['auc']}  ACC={res['overall']['acc']}  "
              f"F1={res['overall']['f1']}  best_val_auc={best_auc:.4f}")

        ckpt_path = CKPT / f"{name}_{track}{tag}_s{seed}.pt"
        torch.save({
            "state_dict": best_state,
            "meta": {**meta, "model": name, "hidden": hidden, "dropout": dropout,
                     "field": field, "max_len": max_len, "seed": seed,
                     "split_seed": split_seed, "drop_id_p": drop_id_p},
        }, ckpt_path)

        if best_auc > best_overall["val_auc"]:
            best_overall = {"val_auc": best_auc, "path": str(ckpt_path), "seed": seed}

    # 选验证集最优的那个种子作为对外主权重
    shutil.copyfile(best_overall["path"], CKPT / f"{name}_{track}{tag}.pt")

    aucs = [r["overall"]["auc"] for r in seed_results]
    summary = {
        "model": name.upper(),
        "track": track,
        "field": field,
        "split_seed": split_seed,
        "drop_id_p": drop_id_p,
        "hidden": hidden,
        "dropout": dropout,
        "lr": lr,
        "weight_decay": weight_decay,
        "batch_size": batch_size,
        "max_len": max_len,
        "patience": patience,
        "seeds": seeds,
        "epochs_planned": epochs,
        "n_items": meta["n_items"],
        "n_seq": meta["n_seq"],
        "n_step": meta["n_step"],
        "mean_auc": round(float(np.mean(aucs)), 4),
        "std_auc": round(float(np.std(aucs)), 4),
        "best_seed": best_overall["seed"],
        "best_val_auc": round(float(best_overall["val_auc"]), 4),
        "seed_results": seed_results,
        "history_seed_first": first_hist,
    }
    if "graph" in meta:
        summary["graph"] = meta["graph"]
    save_metrics(summary, f"{name}{tag}", track)

    if first_hist:
        _plot_curve(first_hist, FIGS / f"curve_{name}_{track}{tag}.png", name, track)

    print(f"\n[汇总] 轨 {track.upper()}  {name.upper()} test AUC = {summary['mean_auc']} ± "
          f"{summary['std_auc']}（{len(seeds)} 种子，split_seed={split_seed}）")
    print(f"        主权重 = outputs/checkpoints/{name}_{track}{tag}.pt"
          f"（seed={best_overall['seed']}）")
    return summary


def _plot_curve(hist: list[dict], path: Path, model: str, track: str) -> None:
    import matplotlib

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    path.parent.mkdir(parents=True, exist_ok=True)
    ep = [h["epoch"] for h in hist]
    loss = [h["train_loss"] for h in hist]
    auc = [h["val_auc"] for h in hist]
    fig, ax1 = plt.subplots(figsize=(7, 4.5))
    ax1.set_xlabel("epoch")
    ax1.set_ylabel("train loss", color="tab:blue")
    ax1.plot(ep, loss, color="tab:blue", label="train loss")
    ax1.tick_params(axis="y", labelcolor="tab:blue")
    ax2 = ax1.twinx()
    ax2.set_ylabel("val AUC", color="tab:orange")
    ax2.plot(ep, auc, color="tab:orange", label="val AUC")
    ax2.tick_params(axis="y", labelcolor="tab:orange")
    ax1.set_title(f"{model.upper()} on track {track.upper()}")
    fig.tight_layout()
    fig.savefig(path, dpi=130)
    plt.close(fig)
