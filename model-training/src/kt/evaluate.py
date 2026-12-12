# -*- coding: utf-8 -*-
"""统一评估：AUC / ACC / F1 / LogLoss + 按样本数三档分层。

对外接口:
    binary_metrics(y, p)               -> dict
    evaluate_frame(df, p, ...)         -> dict（整体 + 三档）
    save_metrics(result, name, track)  -> 落盘 outputs/metrics/<name>_<track>.json
    plot_roc(curves, path)             -> 落盘 ROC 曲线
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
from sklearn.metrics import (
    accuracy_score,
    f1_score,
    log_loss,
    roc_auc_score,
    roc_curve,
)

ROOT = Path(__file__).resolve().parents[2]
METRICS = ROOT / "outputs" / "metrics"
FIGS = ROOT / "outputs" / "figs"

BUCKETS = [
    ("n<5", 0, 5),
    ("5<=n<20", 5, 20),
    ("n>=20", 20, None),
]


def binary_metrics(y: np.ndarray, p: np.ndarray) -> dict:
    y = np.asarray(y).astype(int)
    p = np.clip(np.asarray(p, dtype="float64"), 1e-6, 1 - 1e-6)
    out: dict[str, float | int] = {"n": int(len(y)), "positive_rate": round(float(y.mean()), 4)}
    try:
        out["auc"] = round(float(roc_auc_score(y, p)), 4)
    except ValueError:
        out["auc"] = None
    out["acc"] = round(float(accuracy_score(y, (p >= 0.5).astype(int))), 4)
    out["f1"] = round(float(f1_score(y, (p >= 0.5).astype(int), zero_division=0)), 4)
    try:
        out["logloss"] = round(float(log_loss(y, p, labels=[0, 1])), 4)
    except ValueError:
        out["logloss"] = None
    return out


def evaluate_frame(df, p, model: str, track: str, split: str) -> dict:
    y = df["correct"].to_numpy()
    result = {
        "model": model,
        "track": track,
        "split": split,
        "overall": binary_metrics(y, p),
        "by_sample_count": {},
    }
    cnt = df["skill_cnt"].to_numpy()
    for name, lo, hi in BUCKETS:
        mask = (cnt >= lo) & ((cnt < hi) if hi is not None else np.ones_like(cnt, dtype=bool))
        if mask.sum() < 50:
            result["by_sample_count"][name] = {"n": int(mask.sum()), "note": "样本不足，跳过"}
            continue
        result["by_sample_count"][name] = binary_metrics(y[mask], np.asarray(p)[mask])
    return result


def save_metrics(result: dict, model: str, track: str) -> Path:
    METRICS.mkdir(parents=True, exist_ok=True)
    path = METRICS / f"{model}_{track}.json"
    path.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    return path


def plot_roc(curves: dict[str, tuple[np.ndarray, np.ndarray]], path: Path, title: str) -> None:
    import matplotlib

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    path.parent.mkdir(parents=True, exist_ok=True)
    plt.figure(figsize=(6, 5))
    for label, (y, p) in curves.items():
        fpr, tpr, _ = roc_curve(y, p)
        auc = roc_auc_score(y, p)
        plt.plot(fpr, tpr, label=f"{label} (AUC={auc:.4f})")
    plt.plot([0, 1], [0, 1], "k--", linewidth=0.8)
    plt.xlabel("False Positive Rate")
    plt.ylabel("True Positive Rate")
    plt.title(title)
    plt.legend(loc="lower right")
    plt.tight_layout()
    plt.savefig(path, dpi=130)
    plt.close()
