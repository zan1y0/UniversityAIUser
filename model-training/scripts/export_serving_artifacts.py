# -*- coding: utf-8 -*-
"""把训练侧的推理所需资料导出成一份 JSON，供 model-serving 独立加载。

服务端不能 import model-training（两个工程独立、且训练代码不入库），
所以必须把「词表 + 特征标准化参数 + 知识点难度」原样导出，
否则服务端算出的 8 维特征与训练时不一致，AUC 会直接崩掉。

产物:
    model-serving/artifacts/serving_artifacts.json

用法:
    python scripts/export_serving_artifacts.py --track b --ckpt outputs/checkpoints/dkt_b_noid100.pt
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

import torch  # noqa: E402

from kt.data import load_vocab  # noqa: E402
from kt.features import FEATURE_COLS, load_events, make_split  # noqa: E402


def infer_drop_id_p(stem: str) -> float:
    """从权重文件名推断丢 ID 比例：`dkt_b_noid100` → 1.0，`dkt_b_noid30` → 0.3。

    为什么需要推断而不是只读 meta：
        阶段 5 产出的 `dkt_b_noid100.pt` 里 meta 的 keys 只有
        dropout/field/hidden/max_len/mean/model/n_items/n_seq/n_step/prior/seed/split_seed/std/track，
        **没有 drop_id_p**（那批权重是在 train.py 把该字段写进 meta 之前保存的）。
        若直接 `meta.get("drop_id_p", 0.0)`，服务端就得到 0.0 而不会屏蔽知识点 ID；
        但模型训练时 ID 是全程置 PAD 的，推理时突然喂真实 ID 会造成分布偏移、预测严重失真。
    """
    found = re.search(r"_noid(\d+)$", stem)
    return int(found.group(1)) / 100.0 if found else 0.0


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", choices=["a", "b"], default="b")
    ap.add_argument("--ckpt", default="outputs/checkpoints/dkt_b_noid100.pt")
    ap.add_argument("--out", default=None)
    ap.add_argument("--model-version", default="kt-dkt-noid-v1")
    ap.add_argument("--drop-id-p", type=float, default=None,
                    help="丢 ID 比例，覆盖自动推断（noid100→1.0、noid30→0.3；无该后缀→0.0）")
    args = ap.parse_args()

    root = Path(__file__).resolve().parents[1]
    ckpt_path = root / args.ckpt if not Path(args.ckpt).is_absolute() else Path(args.ckpt)
    ckpt = torch.load(ckpt_path, map_location="cpu", weights_only=False)
    meta = ckpt["meta"]

    if args.drop_id_p is not None:
        drop_id_p = float(args.drop_id_p)
        drop_source = "命令行 --drop-id-p"
    elif "drop_id_p" in meta:
        drop_id_p = float(meta["drop_id_p"])
        drop_source = "权重 meta"
    else:
        drop_id_p = infer_drop_id_p(ckpt_path.stem)
        drop_source = "文件名推断（meta 缺该字段）"
    if drop_id_p < 0 or drop_id_p > 1:
        raise SystemExit(f"drop_id_p 必须在 0–1，当前 {drop_id_p}")

    vocab = load_vocab(args.track)
    df = load_events(args.track)
    tr_raw, _, _ = make_split(df, args.track)
    tr_df = df[df["uid"].isin(set(tr_raw["uid"].unique()))]

    prior = float(tr_df["correct"].mean())
    acc = tr_df.groupby("knowledge_id")["correct"].mean()
    difficulty = {str(k): round(float(1.0 - v), 4) for k, v in acc.items()}

    artifacts = {
        "modelVersion": args.model_version,
        "track": args.track,
        "n_items": int(meta["n_items"]),
        "max_len": int(meta.get("max_len", 100)),
        "max_position": 100,
        "field": meta.get("field", "knowledge_id"),
        "hidden": int(meta.get("hidden", 64)),
        "dropout": float(meta.get("dropout", 0.3)),
        "drop_id_p": drop_id_p,
        "drop_id_p_source": drop_source,
        "prior": prior,
        "mean": [float(x) for x in meta["mean"]],
        "std": [float(x) for x in meta["std"]],
        "feature_cols": list(FEATURE_COLS),
        "knowledge_vocab": vocab["knowledge"],          # "k12" -> idx
        "question_vocab": vocab.get("question", {}),    # "s12" -> idx
        "unknown_knowledge": vocab.get("unknown_knowledge"),
        "difficulty": difficulty,                       # knowledge -> 1-训练集正确率
        "n_knowledge_with_difficulty": len(difficulty),
        "n_knowledge_in_vocab": len(vocab["knowledge"]),
    }

    out = Path(args.out) if args.out else root.parent / "model-serving" / "artifacts" / "serving_artifacts.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(artifacts, ensure_ascii=False, indent=1), encoding="utf-8")

    print(f"[导出] {out}")
    print(f"  modelVersion={artifacts['modelVersion']}  n_items={artifacts['n_items']}  "
          f"hidden={artifacts['hidden']}  drop_id_p={artifacts['drop_id_p']}"
          f"（来源：{artifacts['drop_id_p_source']}）")
    if artifacts["drop_id_p"] <= 0:
        print("  [注意] drop_id_p=0 表示服务端会喂真实知识点 ID；"
              "若权重是用丢 ID 方式训练的，这会导致预测失真。")
    print(f"  知识点 {artifacts['n_knowledge_in_vocab']} 个，其中 {len(difficulty)} 个有训练难度")
    print(f"  先验正确率 {prior:.4f}  特征维数 {len(FEATURE_COLS)}")
    print(f"  mean={[round(x, 3) for x in artifacts['mean']]}")
    print(f"  std ={[round(x, 3) for x in artifacts['std']]}")
    missing = set(vocab["knowledge"]) - set(difficulty)
    if missing:
        print(f"  [提示] {len(missing)} 个知识点在训练集未出现，难度回退到先验（如 {sorted(missing)[:3]}）")


if __name__ == "__main__":
    main()
