# -*- coding: utf-8 -*-
"""贪心推荐基线与排序指标。

贪心策略（baseline）:
    按掌握度升序取前 K 个——"哪个最不熟就练哪个"。
    这是最符合直觉的做法，也是所有推荐算法必须超过的下限。

指标（离线排序评估）:
    HR@K       前 K 个推荐里，命中「需要练习」知识点的比例（逐学生平均）
    Recall@K   命中数 / 该学生需要练习的总数
    NDCG@K     考虑位置权重的排序质量（越靠前命中越值钱）
"""
from __future__ import annotations

import numpy as np


def greedy_recommend(mastery_row: np.ndarray, candidates: np.ndarray, k: int = 10) -> np.ndarray:
    """按掌握度升序取前 k 个候选知识点。"""
    if len(candidates) == 0:
        return np.array([], dtype=int)
    vals = mastery_row[candidates]
    order = np.argsort(vals)
    return candidates[order[:k]]


def hr_at_k(rec: np.ndarray, truth: set, k: int) -> float:
    """命中率：前 k 个推荐里有多少比例属于「需要练习」。"""
    if len(rec) == 0:
        return 0.0
    top = rec[:k]
    return float(sum(1 for a in top if a in truth) / len(top))


def recall_at_k(rec: np.ndarray, truth: set, k: int) -> float:
    """召回率：前 k 个覆盖了需要练习集合的多少比例。"""
    if not truth or len(rec) == 0:
        return 0.0
    top = rec[:k]
    return float(sum(1 for a in top if a in truth) / len(truth))


def ndcg_at_k(rec: np.ndarray, truth: set, k: int) -> float:
    """NDCG@k：位置越靠前的命中权重越大。"""
    if len(rec) == 0:
        return 0.0
    dcg = 0.0
    for i, a in enumerate(rec[:k]):
        if a in truth:
            dcg += 1.0 / np.log2(i + 2)
    # 理想情况：前 min(|truth|, k) 个全部命中
    ideal_n = min(len(truth), k)
    idcg = sum(1.0 / np.log2(i + 2) for i in range(ideal_n))
    return float(dcg / idcg) if idcg > 0 else 0.0


def evaluate_recommender(state: dict, k: int = 10, threshold: float = 0.6,
                         truth_size: int = 50, max_students: int = 2000) -> dict:
    """在模拟状态上评估贪心策略的 HR / Recall / NDCG，并给出推荐项的平均期望增益。

    两套指标各说一件事:
        ① HR / Recall / NDCG —— 真值取"掌握度最低的 top-50"，衡量"覆盖短板"
        ② mean_expected_gain —— 推荐项的平均期望增益 g(m)=0.03·m·(1−m)，
           衡量"学习效率"。贪心在这一项上必然很低（它专挑最难、几乎学不会的）。

    为什么两者要分开: 命中短板 ≠ 学得进去。贪心 HR=1.0 但增益极低，
    正是"补最短板不是最优"的实验证据。
    """
    from .bandit import expected_gain

    mastery = state["mastery"]
    n_attempt = state["n_attempt"]
    needs = mastery < threshold

    hrs, recs, ndcgs, gains = [], [], [], []
    for i in range(min(len(mastery), max_students)):
        cand = np.where(n_attempt[i] > 0)[0]
        if len(cand) == 0:
            continue
        rec = greedy_recommend(mastery[i], cand, k)
        tsize = min(truth_size, len(cand))
        truth = set(cand[np.argsort(mastery[i, cand])[:tsize]].tolist())
        hrs.append(hr_at_k(rec, truth, k))
        recs.append(recall_at_k(rec, truth, k))
        ndcgs.append(ndcg_at_k(rec, truth, k))
        gains.append(float(np.mean([expected_gain(float(mastery[i, a])) for a in rec])))

    if not hrs:
        return {"n_students": 0, "note": "无可用学生"}

    return {
        "n_students": len(hrs),
        "k": k,
        "threshold": threshold,
        "truth_size": truth_size,
        "hr": round(float(np.mean(hrs)), 4),
        "recall": round(float(np.mean(recs)), 4),
        "ndcg": round(float(np.mean(ndcgs)), 4),
        "mean_expected_gain": round(float(np.mean(gains)), 5),
        "need_rate": round(float(needs.sum() / max(len(mastery) * mastery.shape[1], 1)), 4),
    }


def random_recommend(candidates: np.ndarray, k: int, rng: np.random.Generator) -> np.ndarray:
    """随机策略，作为对照下限。"""
    if len(candidates) == 0:
        return np.array([], dtype=int)
    k = min(k, len(candidates))
    return rng.choice(candidates, size=k, replace=False)
