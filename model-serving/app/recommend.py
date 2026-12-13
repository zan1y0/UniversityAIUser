# -*- coding: utf-8 -*-
"""推荐与解释文案（阶段 7 的四档文案，前端直接展示）。"""
from __future__ import annotations

import numpy as np

from .bandit import expected_gain, zpd_fit
from .config import HIGH_MASTERY, LOW_MASTERY, ZPD_CENTER

CN_NAMES = {
    "practice": "练习", "exam": "模考", "review": "复习",
}


def build_ctx(mastery: float, n: int, recent3: float, global_acc: float,
              gap: float, difficulty: float) -> np.ndarray:
    """7 维上下文，顺序必须与阶段 7 训练 LinUCB 时一致。"""
    return np.array([
        mastery,
        float(np.log1p(max(n, 0))),
        recent3,
        global_acc,
        float(np.log1p(max(gap, 0.0))),
        difficulty,
        zpd_fit(mastery),
    ], dtype="float64")


def reason_text(mastery: float, gap: float, n: int, exploring: bool) -> str:
    """四档文案，优先级：探索 > 遗忘 > 薄弱 > 难度匹配。"""
    if exploring and n < 3:
        return "该知识点样本较少，系统正在补充数据"
    if gap > 14:
        return "已超过两周未练习，存在遗忘风险"
    if mastery < LOW_MASTERY:
        return "该知识点薄弱，建议优先巩固"
    if mastery <= HIGH_MASTERY:
        return "难度与你当前水平匹配，学习效率最高"
    return "该知识点已较熟练，可作为巩固练习"


def rank_candidates(candidates: list[str], mastery_map: dict, bandit,
                    per_know: dict, k: int, mode: str) -> list[dict]:
    """给候选知识点打分排序，返回带解释的推荐列表。

    没有 bandit 历史时（n_pulls 全 0），UCB 退化为纯探索项，
    此时按 ZPD 契合度排序更稳，因此用「ZPD 优先」兜底。
    """
    if not candidates:
        return []

    cand = [c for c in dict.fromkeys(candidates) if c in mastery_map]
    if not cand:
        return []

    rows = []
    for kb in cand:
        rec = mastery_map[kb]
        m = rec["mastery"]
        if m is None:
            continue
        stat = per_know.get(kb, {})
        ctx = build_ctx(m, rec["sampleCount"], stat.get("recent3", 0.0),
                        stat.get("global_acc", 0.0), stat.get("gap", 0.0),
                        stat.get("difficulty", 0.5))
        rows.append((kb, ctx, m, rec))

    if not rows:
        return []

    # 走与 feedback 相同的映射：外部 UUID 会稳定散列到某个臂，
    # 否则候选全是后端 UUID 时 arms 全为 None，永远停在冷启动分支。
    arms = [bandit.bandit.arm_index.get(bandit.arm_of(r[0])) for r in rows]
    usable = [i for i, a in enumerate(arms) if a is not None]
    if usable and int(bandit.bandit.n_pulls.sum()) > 0:
        score = np.zeros(len(rows))
        # 每个候选用自己的上下文算分：scores() 只接受单个 x，
        # 早前把它当成批量接口、拿第一行的上下文给所有臂打分，导致排序恒定。
        for i in usable:
            score[i] = float(bandit.bandit.scores(rows[i][1], [arms[i]])[0])
        exploring = False
    else:
        # 冷启动：按期望增益 g(m) 排序（等价于 ZPD 优先），不做 UCB
        score = np.array([expected_gain(r[2]) for r in rows])
        exploring = True

    order = np.argsort(-score)[:k]
    out = []
    for rank, i in enumerate(order, start=1):
        kb, ctx, m, rec = rows[i]
        stat = per_know.get(kb, {})
        conf = float(min(1.0, rec["sampleCount"] / 10.0))
        out.append({
            "questionId": stat.get("questionId") or kb,
            "knowledgeId": kb,
            "rank": rank,
            "ucbScore": round(float(score[i]), 4),
            "confidence": round(conf, 4),
            "reason": reason_text(m, stat.get("gap", 0.0), rec["sampleCount"], exploring),
        })
    return out
