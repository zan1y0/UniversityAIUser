# -*- coding: utf-8 -*-
"""基线模型入口：B0 规则基线 + B1 逻辑回归（8 维特征）。

用法:
    python scripts/train_baseline.py --track a
    python scripts/train_baseline.py --track b --model b0

产物:
    outputs/metrics/b0_<track>.json
    outputs/metrics/b1_<track>.json
    outputs/figs/roc_baseline_<track>.png
    outputs/splits/<track>_split.json     (首次生成)
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))

import numpy as np  # noqa: E402

from kt.evaluate import evaluate_frame, plot_roc, save_metrics  # noqa: E402
from kt.features import (  # noqa: E402
    FEATURE_COLS,
    build_difficulty_stats,
    build_features,
    load_events,
    make_split,
)


def _subset(feat, ids):
    return feat[feat["uid"].isin(ids)].reset_index(drop=True)


def run_track(track: str, which: str) -> dict:
    print(f"[轨 {track.upper()}] 载入事件表 ...")
    df = load_events(track)
    tr_raw, va_raw, te_raw = make_split(df, track)
    print(f"    学生数 train/val/test = {tr_raw['uid'].nunique()} / "
          f"{va_raw['uid'].nunique()} / {te_raw['uid'].nunique()}")

    prior = float(tr_raw["correct"].mean())
    diff_stats = build_difficulty_stats(tr_raw)
    print(f"    先验正例率 = {prior:.4f}，题目数 = {len(diff_stats)}")

    train_uids = set(tr_raw["uid"].unique())
    feat = build_features(df, diff_stats, prior, train_uids)
    tr = _subset(feat, train_uids)
    va = _subset(feat, set(va_raw["uid"].unique()))
    te = _subset(feat, set(te_raw["uid"].unique()))
    print(f"    样本数 train/val/test = {len(tr):,} / {len(va):,} / {len(te):,}")

    y_val = va["correct"].to_numpy()
    y_test = te["correct"].to_numpy()
    report: dict = {"model": {}, "track": track}

    if which in ("b0", "both"):
        pv = va["skill_acc"].to_numpy()
        pt = te["skill_acc"].to_numpy()
        res_b0 = {
            "model": "B0-rule",
            "track": track,
            "note": "该知识点历史正确率，首次作答用全局先验率",
            "val": evaluate_frame(va, pv, "B0-rule", track, "val"),
            "test": evaluate_frame(te, pt, "B0-rule", track, "test"),
        }
        save_metrics(res_b0, "b0", track)
        report["model"]["b0"] = res_b0["test"]["overall"]
        print(f"[B0] test AUC={res_b0['test']['overall']['auc']} "
              f"ACC={res_b0['test']['overall']['acc']}")

    if which in ("b1", "both"):
        from sklearn.linear_model import LogisticRegression
        from sklearn.pipeline import make_pipeline
        from sklearn.preprocessing import StandardScaler

        clf = make_pipeline(
            StandardScaler(),
            LogisticRegression(max_iter=300, solver="lbfgs", n_jobs=-1),
        )
        print("    B1 逻辑回归训练中 ...")
        clf.fit(tr[FEATURE_COLS].to_numpy(dtype="float32"), tr["correct"].to_numpy())
        pv = clf.predict_proba(va[FEATURE_COLS].to_numpy(dtype="float32"))[:, 1]
        pt = clf.predict_proba(te[FEATURE_COLS].to_numpy(dtype="float32"))[:, 1]
        res_b1 = {
            "model": "B1-logreg",
            "track": track,
            "features": FEATURE_COLS,
            "val": evaluate_frame(va, pv, "B1-logreg", track, "val"),
            "test": evaluate_frame(te, pt, "B1-logreg", track, "test"),
        }
        save_metrics(res_b1, "b1", track)
        report["model"]["b1"] = res_b1["test"]["overall"]
        print(f"[B1] test AUC={res_b1['test']['overall']['auc']} "
              f"ACC={res_b1['test']['overall']['acc']}")

        curves = {}
        if which == "both":
            curves["B0-rule"] = (y_test, te["skill_acc"].to_numpy())
        curves["B1-logreg"] = (y_test, pt)
        plot_roc(curves, ROOT / "outputs" / "figs" / f"roc_baseline_{track}.png",
                 f"Baseline on track {track.upper()} (test)")

    print(json.dumps(report, ensure_ascii=False, indent=2))
    return report


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--track", choices=["a", "b"], required=True)
    parser.add_argument("--model", choices=["b0", "b1", "both"], default="both")
    args = parser.parse_args()
    run_track(args.track, args.model)
    return 0


if __name__ == "__main__":
    sys.exit(main())
