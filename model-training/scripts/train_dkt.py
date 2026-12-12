# -*- coding: utf-8 -*-
"""DKT 训练入口。

用法:
    python scripts/train_dkt.py --track a
    python scripts/train_dkt.py --track a --seeds 42 43 44 45 46 --epochs 30
    python scripts/train_dkt.py --track b --seeds 42 --epochs 20

产物:
    outputs/checkpoints/dkt_<track>.pt         主权重（验证集最优种子）
    outputs/checkpoints/dkt_<track>_s<seed>.pt 各种子权重
    outputs/metrics/dkt_<track>.json           指标（含 5 种子均值±标准差 + 三档分层）
    outputs/figs/curve_dkt_<track>.png         loss / val AUC 曲线
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))

from kt.train import run_track  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", choices=["a", "b"], required=True)
    ap.add_argument("--seeds", type=int, nargs="+", default=[42])
    ap.add_argument("--epochs", type=int, default=30)
    ap.add_argument("--hidden", type=int, default=128)
    ap.add_argument("--dropout", type=float, default=0.3)
    ap.add_argument("--lr", type=float, default=1e-3)
    ap.add_argument("--weight-decay", type=float, default=1e-5)
    ap.add_argument("--patience", type=int, default=10)
    ap.add_argument("--batch-size", type=int, default=256)
    ap.add_argument("--field", choices=["knowledge_id", "question_id"],
                    default="knowledge_id")
    ap.add_argument("--max-len", type=int, default=100)
    ap.add_argument("--device", default=None)
    args = ap.parse_args()

    run_track(
        track=args.track,
        seeds=args.seeds,
        epochs=args.epochs,
        hidden=args.hidden,
        dropout=args.dropout,
        lr=args.lr,
        weight_decay=args.weight_decay,
        patience=args.patience,
        batch_size=args.batch_size,
        field=args.field,
        max_len=args.max_len,
        device=args.device,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
