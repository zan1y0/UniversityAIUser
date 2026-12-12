# -*- coding: utf-8 -*-
"""序列切分自检：形状、padding、mask、标签对齐（防「抄答案」泄漏）。

用法: python scripts/smoke_data.py --track a
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))

import numpy as np  # noqa: E402
import torch  # noqa: E402
from torch.utils.data import DataLoader  # noqa: E402

from kt.data import (  # noqa: E402
    FEATURE_COLS,
    KTDataset,
    build_sequences,
    collate_fn,
    compute_norm,
    load_vocab,
    num_items,
)
from kt.features import (  # noqa: E402
    build_difficulty_stats,
    build_features,
    load_events,
    make_split,
)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", choices=["a", "b"], default="a")
    ap.add_argument("--field", choices=["knowledge_id", "question_id"], default="knowledge_id")
    ap.add_argument("--max-len", type=int, default=100)
    args = ap.parse_args()

    print(f"[轨 {args.track.upper()}] 载入 ...")
    df = load_events(args.track)
    vocab = load_vocab(args.track)
    n_items = num_items(vocab, args.field)
    print(f"    id 基数 = {n_items}（PAD_ID = {n_items}），未知登录 → 0")

    tr_raw, va_raw, te_raw = make_split(df, args.track)
    train_uids = set(tr_raw["uid"].unique())
    prior = float(tr_raw["correct"].mean())
    diff_stats = build_difficulty_stats(tr_raw)
    feat = build_features(df, diff_stats, prior, train_uids)

    tr_df = feat[feat["uid"].isin(train_uids)]
    va_df = feat[feat["uid"].isin(set(va_raw["uid"].unique()))]
    te_df = feat[feat["uid"].isin(set(te_raw["uid"].unique()))]

    seq_tr = build_sequences(tr_df, vocab, args.field, args.max_len)
    seq_va = build_sequences(va_df, vocab, args.field, args.max_len)
    seq_te = build_sequences(te_df, vocab, args.field, args.max_len)
    print(f"    序列数 train/val/test = {len(seq_tr):,} / {len(seq_va):,} / {len(seq_te):,}")

    lengths = np.array([s["ids"].shape[0] for s in seq_tr])
    print(f"    训练序列长度 min/median/max = {lengths.min()} / "
          f"{int(np.median(lengths))} / {lengths.max()}")
    print(f"    总步数(train) = {int(lengths.sum()):,}  "
          f"（原始行数 {len(tr_df):,}；差额 = 被丢弃的孤立尾段）")
    all_lab = np.concatenate([s["label"] for s in seq_tr])
    print(f"    序列覆盖的标签均值 = {all_lab.mean():.4f}（应接近训练先验率）")

    mean, std = compute_norm(seq_tr)
    ds = KTDataset(seq_tr[:512], mean, std)
    loader = DataLoader(ds, batch_size=64, shuffle=False, collate_fn=collate_fn)
    batch = next(iter(loader))

    print("\n=== batch 形状 ===")
    for k, v in batch.items():
        print(f"    {k:8s} {tuple(v.shape)}  dtype={v.dtype}")

    ids, resp_in, label, mask = batch["ids"], batch["resp_in"], batch["label"], batch["mask"]
    n_real = int(mask.sum())
    print(f"\n    有效步数 = {n_real}，占比 = {n_real / mask.numel():.3f}")

    row = int(mask[0].sum().item())
    print(f"\n=== 首条序列前 8 步（有效长度 {row}）===")
    print("    pos :", list(range(min(8, row))))
    print("    ids :", ids[0, :min(8, row)].tolist())
    print("    rin :", resp_in[0, :min(8, row)].tolist())
    print("    lbl :", label[0, :min(8, row)].tolist())

    # 对齐断言：位置 t 的输入答案必须等于位置 t-1 的标签
    ok_shift = bool(torch.equal(resp_in[0, 1:row], label[0, :row - 1].long()))
    print(f"\n[1] resp_in[t] == label[t-1]  → {ok_shift}")
    if not ok_shift:
        print("    ✗ 标签对齐错误：模型会看到本步答案，造成泄漏")
        return 1

    ok_first = int(resp_in[0, 0]) == -1
    print(f"[2] 首步无上一步答案(-1)      → {ok_first}")

    pad_ok = bool((ids[mask == 0] == n_items).all()) if (mask == 0).any() else True
    print(f"[3] padding 位 id == PAD_ID    → {pad_ok}")

    # padding 不得影响标签统计
    lab_valid = label[mask == 1]
    print(f"[4] 本 batch 有效标签均值 = {lab_valid.mean():.4f}"
          f"（前 64 条按 uid 排序，样本有偏，仅作参考）")

    ok_all = ok_shift and ok_first and pad_ok
    print(f"\n结果: {'PASS' if ok_all else 'FAIL'}")
    return 0 if ok_all else 1


if __name__ == "__main__":
    sys.exit(main())
