# -*- coding: utf-8 -*-
"""轨 C 模拟器：造带倾向分（propensity）的推荐日志。

为什么需要模拟:
    本项目没有真实的"系统推荐 → 学生作答"记录（后端还没上线），
    但离线策略评估（OPE）必须有日志，否则无法估计新策略的效果。
    所以用「真实学生 + 模拟交互」：学生与知识点来自轨 B 真实数据，
    交互过程由模拟器按掌握度概率生成。

模拟三要素:
    记录策略（behavior policy）  greedy-softmax：从掌握度最低的 top-10 里随机抽 1 个
                                 → 该动作的 propensity = 1/10
    学生反应                     correct ~ Bernoulli(掌握度)
    学习效应                     答对 → 掌握度上升；答错 → 掌握度小幅下降

日志字段:
    round, student, action, ctx(6维), action, propensity, reward, correct, mastery_after

    reward  = 掌握度增益（本次作答带来的 mastery 变化），**不是答对与否**。
              期望增益 g(m) = 0.03·m·(1−m)，在 m=0.5 处最大——
              即"最近发展区（ZPD）"：太难学不会，太易没收益，跳一跳够得着最有效。
    correct = 是否答对（0/1），仅作诊断统计，不参与策略优化。

上下文 6 维（与文档一致）:
    [掌握度, 样本数(log), 最近 3 次正确率, 全局正确率, 距上次作答轮次(log), 难度]
"""
from __future__ import annotations

import numpy as np
import pandas as pd

from .features import load_events

CTX_DIM = 7         # 6 维方案 + 1 维「ZPD 契合度」，让线性模型能表达 m(1−m) 这种二次收益
TOP_K = 10          # 记录策略的候选池大小，propensity = 1/TOP_K
UNSEEN_MASTERY = 0.5

_CACHE: dict = {}


def _load_base(track: str, n_students: int, seed: int) -> dict:
    """读一次原始数据并缓存：模拟与三条策略共用同一份初始状态。"""
    key = (track, n_students)
    if key in _CACHE:
        return _CACHE[key]
    base = _build_base(track, n_students, seed)
    _CACHE[key] = base
    return base


def _build_base(track: str, n_students: int, seed: int) -> dict:
    df = load_events(track)
    # 选事件数最多的前 n_students 个学生，保证历史足够
    cnt = df.groupby("uid").size().sort_values(ascending=False)
    uids = cnt.head(n_students).index.tolist()

    from .data import load_vocab
    vocab = load_vocab(track)
    knows = vocab["knowledge"]
    K = len(knows)

    sub = df[df["uid"].isin(uids)].copy()
    agg = sub.groupby(["uid", "knowledge_id"])["correct"].agg(["mean", "count"])

    uid_set = sorted(set(sub["uid"]))
    uid_idx = {u: i for i, u in enumerate(uid_set)}
    know_idx = {k: i for i, k in enumerate(knows)}

    mastery = np.full((len(uid_set), K), UNSEEN_MASTERY, dtype="float32")
    n_attempt = np.zeros((len(uid_set), K), dtype="float32")
    for (u, k), row in agg.iterrows():
        if u in uid_idx and k in know_idx:
            mastery[uid_idx[u], know_idx[k]] = float(row["mean"])
            n_attempt[uid_idx[u], know_idx[k]] = float(row["count"])

    return {
        "mastery": mastery,
        "n_attempt": n_attempt,
        "uids": uid_set,
        "knows": knows,
        "global_acc": float(sub["correct"].mean()),
        "difficulty": 1.0 - sub.groupby("knowledge_id")["correct"].mean()
        .reindex(knows).fillna(0.5).to_numpy().astype("float32"),
    }


def build_mastery_matrix(track: str = "b", n_students: int = 3000,
                         seed: int = 42) -> dict:
    """返回该学生池的**独立副本**的初始状态（三条策略互不干扰）。

    未作答过的知识点填 0.5（中性先验），代表"完全不知道水平"。
    """
    base = _load_base(track, n_students, 42)
    return {
        "mastery": base["mastery"].copy(),
        "n_attempt": base["n_attempt"].copy(),
        "uids": base["uids"],
        "knows": base["knows"],
        "global_acc": base["global_acc"],
        "difficulty": base["difficulty"],
        "rng": np.random.default_rng(seed),
    }


def _build_ctx(student_i: int, arm: int, state: dict, last_round: np.ndarray,
               round_now: int, recent: np.ndarray) -> np.ndarray:
    """组装 7 维上下文。

    前 6 维是文档定义的标准上下文；第 7 维 `zpd`（ZPD 契合度）= 1−|2m−1|，
    m=0.5 时为 1，两端为 0。为什么加这一维:
        期望增益 g(m)=0.03·m·(1−m) 是二次函数，LinUCB 的线性打分 θᵀx
        表达不了"两头低、中间高"。直接把 ZPD 契合度作为特征，模型才学得会
        "中等难度最有效"这条教育学规律，而不是靠拟合能力硬猜。
    """
    m = float(state["mastery"][student_i, arm])
    n = float(state["n_attempt"][student_i, arm])
    r3 = float(recent[student_i, arm]) if recent[student_i, arm] >= 0 else m
    g = float(state["global_acc"])
    d = float(round_now - last_round[student_i, arm]) if last_round[student_i, arm] >= 0 else 1.0
    diff = float(state["difficulty"][arm])
    zpd = 1.0 - abs(2.0 * m - 1.0)
    return np.array([m, np.log1p(n), r3, g, np.log1p(d), diff, zpd], dtype="float32")


def simulate_logs(n_students: int = 3000, rounds: int = 20, top_k: int = TOP_K,
                  seed: int = 42, track: str = "b") -> pd.DataFrame:
    """用 greedy-softmax 记录策略生成日志。

    每轮：取该学生掌握度最低的 top_k 个知识点 → 随机抽 1 个 → 按掌握度判定对错 → 更新掌握度。
    """
    state = build_mastery_matrix(track, n_students, seed)
    rng = state["rng"]
    mastery, n_attempt = state["mastery"], state["n_attempt"]
    S, K = mastery.shape
    difficulty = state["difficulty"]

    last_round = np.full((S, K), -1.0, dtype="float32")
    recent = np.full((S, K), -1.0, dtype="float32")     # 最近一次作答结果（0/1），-1 表示没有

    rows = []
    cand_ctx_list, cand_act_list = [], []
    for r in range(rounds):
        for i in range(S):
            # 记录策略：掌握度最低的 top_k（只在有真实历史的知识点里选，避免推荐完全无数据的）
            valid = np.where(n_attempt[i] > 0)[0]
            if len(valid) == 0:
                continue
            order = valid[np.argsort(mastery[i, valid])]
            pool = order[:top_k]

            # 逐臂上下文矩阵：IPE/IPIS 需要它才能正确计算新策略的倾向分
            X_pool = np.stack([_build_ctx(i, int(a), state, last_round, r, recent)
                               for a in pool])

            arm = int(rng.choice(pool))
            ctx = _build_ctx(i, arm, state, last_round, r, recent)

            m_before = float(mastery[i, arm])
            correct = int(rng.random() < m_before)

            # 学习效应：答对提升、答错轻微下降（防止掌握度一路上升到饱和）
            if correct:
                mastery[i, arm] += 0.06 * (1.0 - mastery[i, arm])
            else:
                mastery[i, arm] -= 0.03 * mastery[i, arm]
            mastery[i, arm] = float(np.clip(mastery[i, arm], 0.01, 0.99))
            gain = float(mastery[i, arm] - m_before)
            n_attempt[i, arm] += 1
            last_round[i, arm] = r
            recent[i, arm] = correct

            rows.append({
                "round": r,
                "student": i,
                "action": arm,
                "propensity": 1.0 / len(pool),
                "reward": gain,               # 掌握度增益，策略优化的目标
                "correct": correct,           # 仅诊断用
                "mastery_after": float(mastery[i, arm]),
                **{f"ctx{j}": float(ctx[j]) for j in range(CTX_DIM)},
            })
            cand_ctx_list.append(X_pool)
            cand_act_list.append(pool.astype("int32"))

    df = pd.DataFrame(rows)
    # 候选池的逐臂上下文单独存 object 列（IPS 评估时重建目标策略的倾向分要用）
    df["cand_ctx"] = pd.Series(cand_ctx_list, dtype=object)
    df["cand_actions"] = pd.Series(cand_act_list, dtype=object)
    print(f"[模拟] 学生 {S} × 轮次 {rounds} → 日志 {len(df)} 条  "
          f"平均增益 {df['reward'].mean():.4f}  答对率 {df['correct'].mean():.4f}  "
          f"倾向分 {df['propensity'].mean():.4f}  候选池 {top_k}")
    return df


def needs_set(state: dict, threshold: float = 0.6) -> np.ndarray:
    """学生的「需要练习」知识点集合：掌握度低于阈值即为需要。"""
    return state["mastery"] < threshold
