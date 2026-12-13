# -*- coding: utf-8 -*-
"""离线策略评估：IPS（Inverse Propensity Scoring，逆概率加权）。

问题:
    想评估新策略 π_new 的好坏，但只有旧策略 π_old 产生的日志。
    直接把日志里的奖励平均，得到的是**旧策略**的成绩，不是新策略的。

IPS 的做法:
    给每条日志加权 w = π_new(a|x) / π_old(a|x)
    —— 旧策略很少推荐的动作、新策略却偏爱的，权重就大，
       这样加权后的样本才代表新策略的分布。

    IPS = (1/n) Σ w_i · r_i

为什么日志里要存「候选池的逐臂上下文」:
    π_new(a|x) 要算准确，必须知道新策略对**每个候选**的评分。
    而日志通常只记录被选中动作的上下文。本项目模拟器额外存了候选池
    每个臂的 6 维上下文（cand_ctx），因此倾向分可以精确重建，
    不是用单点上下文近似的"伪 IPS"。

三个必须说明的工程点:
    1. 裁剪（clipping）：w 可能极大（π_old 很小）→ 方差爆炸，设上限
    2. ESS（有效样本量）：(Σw)²/Σw²，衡量加权后还剩多少有效样本
    3. 置信区间：bootstrap 重采样，给 95% 区间
"""
from __future__ import annotations

import numpy as np


def target_propensity(logs, policy, temperature: float = 1.0) -> np.ndarray:
    """逐条重建新策略对「日志中被选中动作」的倾向分 π_new(a|x)。

    用日志里的候选池逐臂上下文（cand_ctx）与候选动作（cand_actions），
    对整池打分后 softmax，取出被选中动作的概率。
    """
    acts = logs["action"].to_numpy()
    out = np.zeros(len(logs), dtype="float64")
    ctxs = logs["cand_ctx"].to_numpy()
    cands = logs["cand_actions"].to_numpy()

    for i in range(len(logs)):
        X = np.asarray(ctxs[i], dtype="float64")     # [n_cand, 6]
        arms = np.asarray(cands[i], dtype=int)       # [n_cand]
        s = policy.scores(X, arms) / float(temperature)
        s = s - s.max()
        p = np.exp(s)
        p = p / p.sum()
        j = np.where(arms == acts[i])[0]
        out[i] = p[j[0]] if len(j) else 1e-6
    return np.clip(out, 1e-6, 1.0)


def ips_estimate(logged_p: np.ndarray, target_p: np.ndarray, reward: np.ndarray,
                 clip: float = 10.0) -> dict:
    """IPS 点估计 + 有效样本量 + 权重统计。"""
    w_raw = target_p / np.maximum(logged_p, 1e-8)
    w = np.minimum(w_raw, clip)
    est = float(np.mean(w * reward))
    ess = float((w.sum() ** 2) / max((w ** 2).sum(), 1e-12))
    return {
        "ips": round(est, 4),
        "n": int(len(reward)),
        "weight_mean": round(float(w.mean()), 4),
        "weight_max": round(float(w.max()), 4),
        "clip": clip,
        "clip_rate": round(float((w_raw > clip).mean()), 4),
        "ess": round(ess, 1),
        "ess_ratio": round(ess / max(len(reward), 1), 4),
        "raw_mean_reward": round(float(np.mean(reward)), 4),
    }


def bootstrap_ci(logged_p: np.ndarray, target_p: np.ndarray, reward: np.ndarray,
                 clip: float = 10.0, n_boot: int = 200, seed: int = 42,
                 alpha: float = 0.05) -> dict:
    """对 IPS 做 bootstrap 重采样，给出 95% 置信区间。"""
    rng = np.random.default_rng(seed)
    w = np.minimum(target_p / np.maximum(logged_p, 1e-8), clip)
    vals = []
    n = len(reward)
    for _ in range(n_boot):
        idx = rng.integers(0, n, n)
        vals.append(float(np.mean(w[idx] * reward[idx])))
    lo, hi = np.percentile(vals, [100 * alpha / 2, 100 * (1 - alpha / 2)])
    return {
        "ips_mean": round(float(np.mean(vals)), 4),
        "ci_low": round(float(lo), 4),
        "ci_high": round(float(hi), 4),
        "n_boot": n_boot,
        "width": round(float(hi - lo), 4),
    }


def snips_estimate(logged_p: np.ndarray, target_p: np.ndarray, reward: np.ndarray,
                   clip: float = 10.0) -> float:
    """SNIPS（自归一化 IPS）：Σwr / Σw。偏差换方差，作为参考不作主指标。"""
    w = np.minimum(target_p / np.maximum(logged_p, 1e-8), clip)
    denom = w.sum()
    return round(float((w * reward).sum() / denom) if denom > 0 else 0.0, 4)


def overlap_ratio(target_p: np.ndarray, logged_p: np.ndarray, thr: float = 0.05) -> float:
    """策略重叠度：新策略与旧策略在多大比例的样本上都有不可忽略的概率。

    重叠度低 → IPS 方差大、结论不可靠；重叠度接近 1.0 → 新旧策略几乎一样，
    IPS 退化为"评估原策略"，同样说明结论没有区分力。两端都要报告。
    """
    return round(float(((target_p > thr) & (logged_p > thr)).mean()), 4)
