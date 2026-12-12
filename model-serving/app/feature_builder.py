# -*- coding: utf-8 -*-
"""把请求里的 history 还原成训练时的 8 维特征与序列张量。

这一段必须与 model-training/src/kt/features.py 的 build_features 逐条对齐，
否则特征分布偏移、模型输出的概率完全不可信。对应关系：

| 特征 | 训练侧算法 | 服务端复现 |
| --- | --- | --- |
| skill_cnt | 该知识点此前作答次数（cumcount） | 同 |
| skill_acc | 该知识点此前正确率 | 同 |
| skill_recent3 | 该知识点最近 3 次正确率 | 同 |
| skill_gap_log | log1p(距上次同知识点的步数差) | 同 |
| retry_no | 该学生该题此前作答次数 | 用 questionId，缺失时用 knowledgeId |
| global_acc | 该学生此前全局正确率 | 同 |
| difficulty | 1 − 训练集题目正确率 | 读 artifacts 里的知识点难度表 |
| position | min(seq, 100)/100 | 同 |

无历史时的填充值统一用训练集先验正确率（artifact.prior），与训练侧一致。
"""
from __future__ import annotations

import numpy as np

from .config import MAX_LEN

FEATURE_COLS = ["skill_cnt", "skill_acc", "skill_recent3", "skill_gap_log",
                "retry_no", "global_acc", "difficulty", "position"]


def build_features(items, art: dict) -> dict:
    """items: list[HistoryItem]（已裁剪到最近 100 步）→ 特征矩阵与统计。

    返回:
        feat_raw  [T, 8] 未标准化的特征
        ids       [T]    知识点索引（不在词表内则用 PAD_ID）
        resp_in   [T]    上一步作答，首步 -1
        label     [T]    当前步作答（仅用于离线核对，推理不用）
        per_know  dict   知识点 → 该知识点各步的下标列表与历史统计
    """
    prior = float(art["prior"])
    vocab = art["knowledge_vocab"]
    diff_table = art["difficulty"]
    pad_id = int(art["n_items"])
    unknown_id = int(vocab.get(art.get("unknown_knowledge") or "", 0))

    T = len(items)
    feat = np.zeros((T, len(FEATURE_COLS)), dtype="float32")
    ids = np.full(T, pad_id, dtype="int64")
    resp_in = np.full(T, -1, dtype="int64")
    labels = np.zeros(T, dtype="float32")

    # 逐知识点累计状态
    k_cnt: dict[str, int] = {}
    k_cs: dict[str, int] = {}
    k_recent: dict[str, list[int]] = {}
    k_last_seq: dict[str, int] = {}
    k_prev_cs: dict[str, int] = {}
    # 逐题重试次数
    q_cnt: dict[str, int] = {}
    # 全局累计
    g_cnt, g_cs = 0, 0

    for t, it in enumerate(items):
        k = it.knowledgeId
        q = it.questionId or k
        correct = int(it.correct)

        cnt = k_cnt.get(k, 0)
        cs = k_cs.get(k, 0)
        recent = k_recent.get(k, [])
        last_seq = k_last_seq.get(k, t)

        skill_cnt = float(cnt)
        skill_acc = (cs / cnt) if cnt > 0 else prior
        skill_recent3 = (sum(recent[-3:]) / min(len(recent), 3)) if recent else prior
        gap = t - last_seq
        skill_gap_log = float(np.log1p(max(gap, 0)))
        retry_no = float(q_cnt.get(q, 0))
        global_acc = (g_cs / g_cnt) if g_cnt > 0 else prior
        difficulty = float(diff_table.get(k, 1.0 - prior))
        position = min(t + 1, art.get("max_position", 100)) / float(art.get("max_position", 100))

        feat[t] = [skill_cnt, skill_acc, skill_recent3, skill_gap_log,
                   retry_no, global_acc, difficulty, position]

        idx = int(vocab.get(k, unknown_id))
        ids[t] = idx if k in vocab else unknown_id
        resp_in[t] = -1 if t == 0 else int(items[t - 1].correct)
        labels[t] = correct

        # 更新状态（与训练侧的 cumcount / shift 语义一致：先算后用）
        k_cnt[k] = cnt + 1
        k_cs[k] = cs + correct
        k_recent.setdefault(k, []).append(correct)
        k_last_seq[k] = t
        q_cnt[q] = q_cnt.get(q, 0) + 1
        g_cnt += 1
        g_cs += correct

    return {"feat_raw": feat, "ids": ids, "resp_in": resp_in,
            "label": labels, "T": T, "pad_id": pad_id,
            "k_cnt": k_cnt, "k_cs": k_cs}


def normalize(feat_raw: np.ndarray, art: dict) -> np.ndarray:
    mean = np.asarray(art["mean"], dtype="float32")
    std = np.asarray(art["std"], dtype="float32")
    std = np.where(std < 1e-6, 1.0, std)
    return ((feat_raw - mean) / std).astype("float32")


def mastery_aggregation(items, probs: np.ndarray, art: dict,
                        decay_step: float = 20.0) -> dict:
    """把逐步预测聚合成「每个知识点的掌握度」。

    与文档 §7.4 一致：mastery_k = Σ w_i p_i / Σ w_i，w_i = exp(−Δt_i / 14 天)。
    轨 B 无真实时间戳，改为按步数衰减：每 decay_step 步衰减到 1/e，
    相当于"每天约 20 次作答"的假设下 14 天的量级。
    """
    out: dict[str, dict] = {}
    T = len(items)
    for t, it in enumerate(items):
        k = it.knowledgeId
        rec = out.setdefault(k, {"sum_wp": 0.0, "sum_w": 0.0, "n": 0,
                                 "correct": 0, "last_t": t})
        w = float(np.exp(-(T - 1 - t) / decay_step))
        rec["sum_wp"] += w * float(probs[t])
        rec["sum_w"] += w
        rec["n"] += 1
        rec["correct"] += int(it.correct)
        rec["last_t"] = t

    for k, rec in out.items():
        rec["p_model"] = rec["sum_wp"] / rec["sum_w"] if rec["sum_w"] > 0 else None
        rec["rule_rate"] = rec["correct"] / rec["n"] if rec["n"] > 0 else None
    return out
