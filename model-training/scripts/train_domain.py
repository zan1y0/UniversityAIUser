# -*- coding: utf-8 -*-
"""阶段 5 迁移层入口：两个实验。

用法:
    # ① 丢 ID 消融（M5-a）：训练时随机丢弃知识点 id，评估全程无 id
    python scripts/train_domain.py --exp drop-id --track b --model dkt --drop-id-p 0.3
    python scripts/train_domain.py --exp drop-id --track b --model dkt --drop-id-p 1.0

    # ② 域对抗（DANN）：源域 A → 目标域 B，三个对照一次跑完
    python scripts/train_domain.py --exp dann --source a --target b --epochs 15
    python scripts/train_domain.py --exp dann --source a --target b --target-ratio 0.2

说明:
    --drop-id-p 0.3  训练时 30% 的 id 被抹掉，评估时 100% 抹掉（模拟部署）
    --drop-id-p 1.0  训练评估全程无 id，即"纯特征路"的下限
    两个值都要跑：0.3 是推荐配置，1.0 是下限对照
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from kt.train import run_track  # noqa: E402
from kt.transfer import run_transfer  # noqa: E402


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--exp", choices=["drop-id", "dann"], required=True)
    ap.add_argument("--track", choices=["a", "b"], default="b",
                    help="drop-id 实验用哪条轨")
    ap.add_argument("--model", choices=["dkt", "gkt"], default="dkt",
                    help="drop-id 实验的模型（sakt/akt 不能全丢 id）")
    ap.add_argument("--drop-id-p", type=float, default=0.3,
                    help="训练时丢弃知识点 id 的比例；评估始终全丢")
    ap.add_argument("--source", choices=["a", "b"], default="a")
    ap.add_argument("--target", choices=["a", "b"], default="b")
    ap.add_argument("--target-ratio", type=float, default=1.0,
                    help="目标域参与训练的样本比例（<1 模拟标注很少的半监督）")
    ap.add_argument("--seeds", type=int, nargs="+", default=[42])
    ap.add_argument("--epochs", type=int, default=15)
    ap.add_argument("--hidden", type=int, default=64)
    ap.add_argument("--lr", type=float, default=1e-3)
    ap.add_argument("--batch-size", type=int, default=256)
    ap.add_argument("--device", default=None)
    args = ap.parse_args()

    if args.exp == "drop-id":
        if args.drop_id_p <= 0:
            ap.error("--drop-id-p 必须 > 0")
        print(f"[丢 ID 消融] 轨 {args.track.upper()} | {args.model.upper()} | "
              f"训练丢弃 p={args.drop_id_p}，评估全丢")
        run_track(
            track=args.track, model=args.model, seeds=args.seeds,
            epochs=args.epochs, hidden=args.hidden, lr=args.lr,
            batch_size=args.batch_size, device=args.device,
            drop_id_p=args.drop_id_p,
        )
    else:
        run_transfer(
            source=args.source, target=args.target,
            epochs=args.epochs, hidden=args.hidden, lr=args.lr,
            batch_size=args.batch_size, device=args.device,
            seed=args.seeds[0], target_ratio=args.target_ratio,
        )


if __name__ == "__main__":
    main()
