# -*- coding: utf-8 -*-
"""统一训练入口：dkt / sakt / akt / gkt。

用法:
    python scripts/train_model.py --track a --model dkt
    python scripts/train_model.py --track b --model gkt --seeds 42 43 44 45 46
    python scripts/train_model.py --track b --model gkt --graph-mode identity   # 消融

产物（<model> = dkt/sakt/akt/gkt）:
    outputs/checkpoints/<model>_<track>.pt         主权重（验证集最优种子）
    outputs/checkpoints/<model>_<track>_s<seed>.pt 各种子权重
    outputs/metrics/<model>_<track>.json           指标（含种子均值±std + 三档分层）
    outputs/figs/curve_<model>_<track>.png         loss / val AUC 曲线
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))

from kt.train import MODEL_NAMES, run_track  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", choices=["a", "b"], required=True)
    ap.add_argument("--model", choices=list(MODEL_NAMES), default="dkt")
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
    ap.add_argument("--graph-mode", choices=["auto", "prereq", "full", "identity"],
                    default="auto")
    ap.add_argument("--split-seed", type=int, default=42,
                    help="学生划分种子；42 为正式划分，其他值用于换划分复验（落盘不覆盖正式划分）")
    ap.add_argument("--drop-id-p", type=float, default=0.0,
                    help="丢 ID 消融：训练时随机丢弃知识点 id 的比例；>0 时评估全程无 id（仅 dkt/gkt）")
    ap.add_argument("--device", default=None)
    args = ap.parse_args()

    run_track(
        track=args.track,
        model=args.model,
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
        graph_mode=args.graph_mode,
        split_seed=args.split_seed,
        drop_id_p=args.drop_id_p,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
