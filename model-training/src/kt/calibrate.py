# -*- coding: utf-8 -*-
"""阶段 6 可信层：MC-Dropout 不确定性 + ECE 校准 + 温度标定。

三个能力:
    mc_dropout()           推理时保持 dropout 激活，前向 N 次，得到 p_mean / p_std
    expected_calibration_error()   ECE 与分箱统计（判断"说 60% 答对，实际是不是 60%"）
    fit_temperature()      在验证集上拟合温度 T，把过度自信的概率压平

为什么需要:
    后端拿到的掌握度如果只有一个数字（如 0.62），无法判断该信几分；
    有了 p_std，前端可以显示"62% ±8%"；有了 ECE，可以说明这个数字是校准过的。

关键点:
    MC-Dropout 不是"训练时 dropout、推理时关闭"，而是推理时**故意保持** dropout 开启，
    用 N 次不同的随机 mask 制造 N 个略有差异的预测，其波动即为模型的不确定性。
"""
from __future__ import annotations

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F


# ---------------------------------------------------------------- MC-Dropout

def enable_mc_dropout(model: nn.Module) -> None:
    """eval 之后，把 Dropout 层单独切回 train 模式（其余层保持 eval）。"""
    model.eval()
    for m in model.modules():
        if isinstance(m, nn.Dropout):
            m.train()


@torch.no_grad()
def mc_dropout(model: nn.Module, loader, device: str, n_samples: int = 10,
               drop_id_p: float = 0.0) -> dict:
    """跑 N 次前向，返回每次的 logit 及其聚合统计。

    返回:
        logits  [N, M]   N 次采样 × M 个有效步
        p_mean  [M]      概率均值（最终预测值）
        p_std   [M]      概率标准差（不确定性）
        y       [M]      真实标签
        cnt     [M]      该知识点已作答次数（分档用）
    """
    enable_mc_dropout(model)
    logits_all = []
    y_ref, cnt_ref, rule_ref = None, None, None
    for s in range(n_samples):
        ps, ys, cnts, rules = [], [], [], []
        for batch in loader:
            ids = batch["ids"].to(device)
            resp_in = batch["resp_in"].to(device)
            feat = batch["feat"].to(device)
            mask = batch["mask"].to(device)
            if drop_id_p > 0:
                pad = int(getattr(model, "n_items", int(ids.max().item())))
                ids = torch.full_like(ids, pad)
            out = model(ids, resp_in, feat)
            logit = out[0] if isinstance(out, tuple) else out
            m = mask > 0
            ps.append(logit[m].cpu().numpy())
            if s == 0:
                ys.append(batch["label"].to(device)[m].cpu().numpy())
                cnts.append(batch["skill_cnt_raw"].to(device)[m].cpu().numpy())
                rules.append(batch["skill_acc_raw"].to(device)[m].cpu().numpy())
        logits_all.append(np.concatenate(ps))
        if s == 0:
            y_ref = np.concatenate(ys)
            cnt_ref = np.concatenate(cnts)
            rule_ref = np.concatenate(rules)

    logits = np.stack(logits_all, axis=0)          # [N, M]
    probs = 1.0 / (1.0 + np.exp(-logits))
    return {
        "logits": logits,
        "p_mean": probs.mean(axis=0),
        "p_std": probs.std(axis=0),
        "y": y_ref,
        "cnt": cnt_ref,
        "rule_rate": rule_ref,
        "n_samples": n_samples,
    }


def mean_logit(logits: np.ndarray) -> np.ndarray:
    """把 N 次采样的 logit 取均值，供温度标定使用。"""
    return logits.mean(axis=0)


# ---------------------------------------------------------------- ECE

def expected_calibration_error(y: np.ndarray, p: np.ndarray, n_bins: int = 10) -> dict:
    """ECE = Σ (n_b/N) · |acc_b - conf_b|

    分箱按预测概率 p；acc_b 是该箱内真实答对比例，conf_b 是该箱内平均预测概率。
    ECE 越小说明"说的"和"做的"越一致；目标 < 0.05。
    """
    y = np.asarray(y).astype(float)
    p = np.clip(np.asarray(p, dtype="float64"), 0.0, 1.0)
    edges = np.linspace(0.0, 1.0, n_bins + 1)
    idx = np.clip(np.digitize(p, edges[1:-1]), 0, n_bins - 1)

    ece = 0.0
    bins = []
    for b in range(n_bins):
        sel = idx == b
        n_b = int(sel.sum())
        if n_b == 0:
            bins.append({"bin": b, "n": 0, "conf": None, "acc": None, "gap": None})
            continue
        conf = float(p[sel].mean())
        acc = float(y[sel].mean())
        gap = abs(acc - conf)
        ece += (n_b / len(p)) * gap
        bins.append({"bin": b, "range": [round(float(edges[b]), 2), round(float(edges[b + 1]), 2)],
                     "n": n_b, "conf": round(conf, 4), "acc": round(acc, 4),
                     "gap": round(gap, 4)})
    return {"ece": round(float(ece), 4), "n_bins": n_bins, "bins": bins}


def brier_score(y: np.ndarray, p: np.ndarray) -> float:
    """Brier 分数：均方误差，越低越好。"""
    return round(float(np.mean((np.asarray(p) - np.asarray(y)) ** 2)), 4)


# ---------------------------------------------------------------- 温度标定

def fit_temperature(logits: np.ndarray, y: np.ndarray,
                    grid: np.ndarray | None = None) -> dict:
    """在验证集上网格搜索温度 T，最小化 NLL（对数损失）。

    p_cal = sigmoid(logit / T)。T > 1 会把概率向 0.5 压平，缓解过度自信；
    T < 1 会加剧自信，用于欠自信的情况。
    """
    logits = torch.tensor(np.asarray(logits, dtype="float32"))
    y_t = torch.tensor(np.asarray(y, dtype="float32"))
    if grid is None:
        grid = np.exp(np.linspace(np.log(0.5), np.log(5.0), 60))

    best_T, best_nll = 1.0, float("inf")
    trace = []
    for T in grid:
        nll = float(F.binary_cross_entropy_with_logits(logits / float(T), y_t).item())
        trace.append((round(float(T), 4), round(nll, 5)))
        if nll < best_nll:
            best_nll, best_T = nll, float(T)
    return {"temperature": round(best_T, 4), "best_nll": round(best_nll, 5),
            "trace": trace}


def apply_temperature(logits: np.ndarray, T: float) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-(np.asarray(logits, dtype="float64") / T)))


# ---------------------------------------------------------------- 可视化

def plot_reliability(y: np.ndarray, p_before: np.ndarray, p_after: np.ndarray,
                     path, title: str, ece_before: float, ece_after: float) -> None:
    """可靠性图：柱子为该分箱的实际答对率，对角虚线是完美校准。"""
    from .plotting import cn_plt

    plt = cn_plt()

    path.parent.mkdir(parents=True, exist_ok=True)
    fig, axes = plt.subplots(1, 2, figsize=(11, 4.5))
    for ax, p, ece, tag in (
        (axes[0], p_before, ece_before, "校准前"),
        (axes[1], p_after, ece_after, "温度标定后"),
    ):
        stat = expected_calibration_error(y, p)
        confs, accs = [], []
        for b in stat["bins"]:
            if b["n"] == 0:
                continue
            confs.append(b["conf"])
            accs.append(b["acc"])
        ax.bar(confs, accs, width=0.085, alpha=0.75, edgecolor="black", linewidth=0.6)
        ax.plot([0, 1], [0, 1], "k--", lw=1)
        ax.set_xlim(0, 1)
        ax.set_ylim(0, 1)
        ax.set_xlabel("预测概率")
        ax.set_ylabel("实际答对率")
        ax.set_title(f"{tag}  ECE={ece:.4f}")
        ax.grid(alpha=0.25)
    fig.suptitle(title)
    fig.tight_layout()
    fig.savefig(path, dpi=140)
    plt.close(fig)


def plot_uncertainty_bins(p_std: np.ndarray, cnt: np.ndarray, path, title: str) -> None:
    """不确定性随"该知识点作答次数"的变化：次数越多，模型越自信（p_std 越小）。"""
    from .plotting import cn_plt

    plt = cn_plt()

    path.parent.mkdir(parents=True, exist_ok=True)
    edges = [0, 5, 10, 20, 50, 100, 10_000]
    labels, means, ns = [], [], []
    for lo, hi in zip(edges[:-1], edges[1:]):
        sel = (cnt >= lo) & (cnt < hi)
        if sel.sum() < 30:
            continue
        labels.append(f"{lo}-{hi}" if hi < 10_000 else f"{lo}+")
        means.append(float(p_std[sel].mean()))
        ns.append(int(sel.sum()))

    fig, ax = plt.subplots(figsize=(7, 4))
    ax.bar(labels, means, color="#4C78A8", edgecolor="black", linewidth=0.6)
    for i, (v, n) in enumerate(zip(means, ns)):
        ax.text(i, v, f"{v:.3f}\nn={n}", ha="center", va="bottom", fontsize=8)
    ax.set_xlabel("该知识点累计作答次数")
    ax.set_ylabel("预测不确定性 p_std")
    ax.set_title(title)
    ax.grid(axis="y", alpha=0.25)
    fig.tight_layout()
    fig.savefig(path, dpi=140)
    plt.close(fig)
