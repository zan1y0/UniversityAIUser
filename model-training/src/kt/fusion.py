# -*- coding: utf-8 -*-
"""阶段 6.3 / 6.4：收缩融合与选择性预测。

收缩融合解决的问题:
    模型对一个只做过 2 道题的知识点也会给出 0.95 的掌握度，这个数不可信。
    所以把「模型预测」与「规则基线（该知识点历史正确率）」按可信度加权混合：
        w       = min(n/10, 1) · max(0, 1 - p_std/σ0)      σ0 = 0.25
        mastery = w · p_model + (1 - w) · rule_rate
    - 样本多（n≥10）且抖动小（p_std≈0） → w→1，信模型
    - 样本少 或 抖动大                    → w→0，退回规则
    - 完全无记录（n=0）                   → 返回 null，不输出可疑数值

选择性预测解决的问题:
    模型承认自己不确定时，可以选择"不回答"。覆盖率从 100% 收缩到 50%，
    精度应当上升——这就是"低置信度不输出"的代价与收益。
"""
from __future__ import annotations

import numpy as np

SIGMA0 = 0.25      # 不确定性容忍度：p_std 达到 0.25 时权重归零
N_FULL = 10        # 样本数达到 10 视为"足够"


def shrinkage_fusion(p_model: np.ndarray, p_std: np.ndarray, n: np.ndarray,
                     rule_rate: np.ndarray, sigma0: float = SIGMA0,
                     n_full: int = N_FULL) -> dict:
    """按可信度把模型预测与规则基线做加权混合。

    返回 mastery / w / source（model / blend / rule / null）。
    """
    p_model = np.asarray(p_model, dtype="float64")
    p_std = np.asarray(p_std, dtype="float64")
    n = np.asarray(n, dtype="float64")
    rule = np.asarray(rule_rate, dtype="float64")

    w = np.minimum(n / float(n_full), 1.0) * np.maximum(0.0, 1.0 - p_std / sigma0)
    w = np.clip(w, 0.0, 1.0)

    mastery = w * p_model + (1.0 - w) * rule
    source = np.where(n <= 0, "null",
                      np.where(w >= 0.7, "model",
                               np.where(w <= 0.3, "rule", "blend")))
    mastery = np.where(n <= 0, np.nan, mastery)

    return {"mastery": mastery, "w": w, "source": source}


def fusion_summary(res: dict, y: np.ndarray) -> dict:
    """统计融合后的分布、来源占比，以及融合前后与真实标签的一致性。"""
    from sklearn.metrics import roc_auc_score

    y = np.asarray(y).astype(int)
    mastery, w, source = res["mastery"], res["w"], res["source"]
    valid = ~np.isnan(mastery)

    out: dict = {
        "w_mean": round(float(w[valid].mean()), 4),
        "w_median": round(float(np.median(w[valid])), 4),
        "sources": {s: int((source == s).sum()) for s in ("model", "blend", "rule", "null")},
        "mastery_mean": round(float(np.nanmean(mastery)), 4),
    }
    if 0 < y[valid].sum() < valid.sum():
        out["auc_fused"] = round(float(roc_auc_score(y[valid], mastery[valid])), 4)
    return out


def selective_prediction(y: np.ndarray, p: np.ndarray, p_std: np.ndarray,
                         coverages: tuple[float, ...] = (0.5, 0.8, 1.0)) -> dict:
    """按不确定性 p_std 升序保留最自信的样本，观察覆盖率-精度权衡。

    coverage=0.5 表示只对最自信的一半样本作答，其余拒答（返回 null）。
    """
    from sklearn.metrics import accuracy_score, roc_auc_score

    y = np.asarray(y).astype(int)
    p = np.asarray(p, dtype="float64")
    order = np.argsort(np.asarray(p_std))       # 最自信（p_std 最小）在前

    out = {}
    for c in coverages:
        k = max(int(len(y) * c), 1)
        sel = order[:k]
        pred = (p[sel] >= 0.5).astype(int)
        item = {
            "coverage": c,
            "n": int(k),
            "acc": round(float(accuracy_score(y[sel], pred)), 4),
        }
        if 0 < y[sel].sum() < len(sel):
            item["auc"] = round(float(roc_auc_score(y[sel], p[sel])), 4)
        out[f"{int(c * 100)}%"] = item
    return out


def plot_fusion_weight(w: np.ndarray, n: np.ndarray, path, title: str) -> None:
    """画 w 随样本数 n 的变化：说明从规则到模型的平滑过渡。"""
    from .plotting import cn_plt

    plt = cn_plt()

    path.parent.mkdir(parents=True, exist_ok=True)
    edges = [0, 1, 2, 3, 5, 8, 10, 15, 20, 30, 50, 100]
    labels, means, p10, p90 = [], [], [], []
    for lo, hi in zip(edges[:-1], edges[1:]):
        sel = (n >= lo) & (n < hi)
        if sel.sum() < 20:
            continue
        labels.append(f"{lo}-{hi}")
        means.append(float(w[sel].mean()))
        p10.append(float(np.percentile(w[sel], 10)))
        p90.append(float(np.percentile(w[sel], 90)))

    x = np.arange(len(labels))
    fig, ax = plt.subplots(figsize=(8, 4))
    ax.plot(x, means, "o-", color="#4C78A8", label="w 均值")
    ax.fill_between(x, p10, p90, color="#4C78A8", alpha=0.2, label="w 的 P10–P90")
    ax.set_xticks(x)
    ax.set_xticklabels(labels, rotation=30)
    ax.set_xlabel("该知识点累计作答次数 n")
    ax.set_ylabel("模型权重 w")
    ax.set_ylim(-0.05, 1.05)
    ax.set_title(title)
    ax.grid(alpha=0.25)
    ax.legend()
    fig.tight_layout()
    fig.savefig(path, dpi=140)
    plt.close(fig)


def plot_selective(sel: dict, path, title: str) -> None:
    """覆盖率-精度曲线。"""
    from .plotting import cn_plt

    plt = cn_plt()

    path.parent.mkdir(parents=True, exist_ok=True)
    xs = [v["coverage"] for v in sel.values()]
    acc = [v["acc"] for v in sel.values()]
    auc = [v.get("auc", np.nan) for v in sel.values()]

    fig, ax = plt.subplots(figsize=(6.5, 4))
    ax.plot(xs, acc, "o-", label="ACC", color="#4C78A8")
    ax.plot(xs, auc, "s--", label="AUC", color="#E45756")
    for x, a in zip(xs, acc):
        ax.text(x, a, f"{a:.4f}", ha="center", va="bottom", fontsize=8)
    ax.set_xlabel("覆盖率（只对最自信的这部分样本作答）")
    ax.set_ylabel("精度")
    ax.set_title(title)
    ax.grid(alpha=0.25)
    ax.legend()
    fig.tight_layout()
    fig.savefig(path, dpi=140)
    plt.close(fig)
