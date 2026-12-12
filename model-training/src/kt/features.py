# -*- coding: utf-8 -*-
"""ID-Free 8 维特征 + 按学生划分（防泄漏）。

特征只用「当前步之前」的信息；题目难度用训练集统计量，避免标签泄漏。

对外接口:
    load_events(track)                 -> DataFrame
    make_split(df, track, seed)        -> (train_df, val_df, test_df)
    build_features(df, difficulty_map) -> DataFrame（追加 8 列特征）
    build_difficulty_map(train_df)     -> dict[question_id -> (1 - 正确率)]
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import pandas as pd

ROOT = Path(__file__).resolve().parents[2]
PROC = ROOT / "data" / "processed"
SPLITS = ROOT / "outputs" / "splits"

FEATURE_COLS = [
    "skill_cnt",        # 1 该知识点已作答次数（不含当前）
    "skill_acc",        # 2 该知识点历史正确率
    "skill_recent3",    # 3 最近 3 次同知识点正确率
    "skill_gap_log",    # 4 距上次作答该知识点步数差（log1p）
    "retry_no",         # 5 同题/同技能尝试次数
    "global_acc",       # 6 该学生全局历史正确率
    "difficulty",       # 7 题目难度（1 - 训练集正确率）
    "position",         # 8 序列位置（截断归一化）
]

MAX_POSITION = 100


def load_events(track: str) -> pd.DataFrame:
    path = PROC / track / "events.csv.gz"
    if not path.exists():
        raise FileNotFoundError(f"未找到 {path}，请先运行 python scripts/prepare.py --track {track}")
    df = pd.read_csv(path)
    df["uid"] = df["uid"].astype(str)
    df["knowledge_id"] = df["knowledge_id"].astype(str)
    df["question_id"] = df["question_id"].astype(str)
    return df


def make_split(df: pd.DataFrame, track: str, seed: int = 42,
               ratios: tuple[float, float, float] = (0.7, 0.15, 0.15)):
    """按学生个体划分，同一学生不跨集合。首次生成后落盘复用，保证模型间可比。

    seed=42 为正式划分（文件名 `<track>_split.json`）；
    传其他 seed 时落盘为 `<track>_split_s<seed>.json`，用于「换划分复验」
    验证结论不依赖单次划分，不覆盖正式划分。
    """
    SPLITS.mkdir(parents=True, exist_ok=True)
    path = SPLITS / (f"{track}_split.json" if seed == 42
                     else f"{track}_split_s{seed}.json")
    if path.exists():
        spec = json.loads(path.read_text(encoding="utf-8"))
        uids = spec["uids"]
        # 与当前数据对齐：只保留实际存在的学生
        present = set(df["uid"].unique())
        sets = {k: set(v) & present for k, v in uids.items()}
    else:
        uniq = sorted(df["uid"].unique())
        rng = np.random.default_rng(seed)
        perm = rng.permutation(len(uniq))
        n_train = int(len(uniq) * ratios[0])
        n_val = int(len(uniq) * ratios[1])
        sets = {
            "train": [uniq[i] for i in perm[:n_train]],
            "val": [uniq[i] for i in perm[n_train:n_train + n_val]],
            "test": [uniq[i] for i in perm[n_train + n_val:]],
        }
        spec = {
            "track": track,
            "seed": seed,
            "ratios": ratios,
            "unit": "student",
            "uids": {k: sorted(v) for k, v in sets.items()},
            "counts": {k: len(v) for k, v in sets.items()},
        }
        path.write_text(json.dumps(spec, ensure_ascii=False, indent=2), encoding="utf-8")

    train_df = df[df["uid"].isin(sets["train"])]
    val_df = df[df["uid"].isin(sets["val"])]
    test_df = df[df["uid"].isin(sets["test"])]
    return train_df, val_df, test_df


def build_difficulty_stats(train_df: pd.DataFrame) -> pd.DataFrame:
    """题目难度统计（只在训练集上算），返回按 question_id 索引的 n/s。"""
    g = train_df.groupby("question_id")["correct"]
    return pd.DataFrame({"n_q": g.size().astype("float64"), "s_q": g.sum().astype("float64")})


def build_features(df: pd.DataFrame, diff_stats: pd.DataFrame,
                   prior_rate: float, train_uids: set[str]) -> pd.DataFrame:
    df = df.sort_values(["uid", "seq"], kind="mergesort").reset_index(drop=True)
    key = ["uid", "knowledge_id"]

    # 1) 该知识点已作答次数（不含当前）
    df["skill_cnt"] = df.groupby(key, sort=False).cumcount().astype("float32")

    # 2) 该知识点历史正确率（不含当前）
    df["_cs"] = df.groupby(key, sort=False)["correct"].cumsum().astype("float64")
    g2 = df.groupby(key, sort=False)
    prev_cs = g2["_cs"].shift(1)
    prev3_cs = g2["_cs"].shift(3)
    cnt_before = df["skill_cnt"]

    df["skill_acc"] = (prev_cs.fillna(0) / cnt_before.where(cnt_before > 0)).astype("float32")

    # 3) 最近 3 次同知识点正确率
    recent_cnt = np.minimum(cnt_before, 3)
    recent_sum = prev_cs.fillna(0) - prev3_cs.fillna(0)
    df["skill_recent3"] = (recent_sum / recent_cnt.where(recent_cnt > 0)).astype("float32")

    # 4) 距上次作答该知识点：无真实时间戳，用步数差替代
    prev_seq = g2["seq"].shift(1)
    gap = (df["seq"] - prev_seq).fillna(df["seq"]).clip(lower=0)
    df["skill_gap_log"] = np.log1p(gap).astype("float32")

    # 5) 同题重试次数：该学生在该题「此前」的作答次数（不含当前，避免泄漏）
    df["retry_no"] = df.groupby(["uid", "question_id"], sort=False).cumcount().astype("float32")

    # 6) 全局历史正确率（不含当前）
    df["_gcs"] = df.groupby("uid", sort=False)["correct"].cumsum().astype("float64")
    g3 = df.groupby("uid", sort=False)
    prev_g = g3["_gcs"].shift(1)
    gcnt = g3.cumcount().astype("float32")
    df["global_acc"] = (prev_g.fillna(0) / gcnt.where(gcnt > 0)).astype("float32")

    # 7) 题目难度 = 1 - 正确率
    #    训练集行用留一法（剔除本行标签），验证/测试行用完整训练集统计 → 无标签泄漏
    df = df.merge(diff_stats, left_on="question_id", right_index=True, how="left")
    df["n_q"] = df["n_q"].fillna(0.0)
    df["s_q"] = df["s_q"].fillna(0.0)
    is_tr = df["uid"].isin(train_uids)
    num = np.where(is_tr, df["s_q"] - df["correct"], df["s_q"])
    den = np.where(is_tr, df["n_q"] - 1.0, df["n_q"])
    rate = np.where(den > 0, num / np.where(den > 0, den, 1.0), prior_rate)
    df["difficulty"] = (1.0 - rate).astype("float32")

    # 8) 序列位置
    df["position"] = (np.minimum(df["seq"], MAX_POSITION) / MAX_POSITION).astype("float32")

    # 缺失填充：首次作答无历史 → 用全局先验率
    df["skill_acc"] = df["skill_acc"].fillna(prior_rate)
    df["skill_recent3"] = df["skill_recent3"].fillna(prior_rate)
    df["global_acc"] = df["global_acc"].fillna(prior_rate)

    df = df.drop(columns=["_cs", "_gcs", "n_q", "s_q"])
    return df


def feature_matrix(df: pd.DataFrame) -> tuple[np.ndarray, np.ndarray]:
    X = df[FEATURE_COLS].to_numpy(dtype="float32")
    y = df["correct"].to_numpy(dtype="float32")
    return X, y
