# -*- coding: utf-8 -*-
"""序列化 Dataset：把事件表切成 (id, response, 8维特征) 序列，供 DKT / GKT 使用。

核心防泄漏规则
---------------
位置 t 的输入 = (id_t, response_{t-1})，标签 = response_t
即「上一步的答案」才会喂进模型，本步自己的答案不提前暴露。
（若直接用 responses[0:t] 预测 responses[0:t]，模型只会学会抄答案。）

对外接口
--------
load_vocab(track)                          -> dict（knowledge / question 两张表）
build_sequences(df, vocab, field, max_len)  -> list[dict]
compute_norm(seqs)                          -> (mean, std)  8 维标准化参数
KTDataset(seqs, mean, std)                  -> torch Dataset
collate_fn(batch)                           -> dict[str, Tensor]
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import pandas as pd
import torch
from torch.utils.data import Dataset

ROOT = Path(__file__).resolve().parents[2]
PROC = ROOT / "data" / "processed"

FEATURE_COLS = [
    "skill_cnt", "skill_acc", "skill_recent3", "skill_gap_log",
    "retry_no", "global_acc", "difficulty", "position",
]
MAX_LEN = 100


def load_vocab(track: str) -> dict:
    path = PROC / track / "vocab.json"
    if not path.exists():
        raise FileNotFoundError(f"未找到 {path}，请先运行 scripts/prepare.py --track {track}")
    return json.loads(path.read_text(encoding="utf-8"))


def num_items(vocab: dict, field: str) -> int:
    """id 取值范围 0..N-1，因此 PAD_ID = N。"""
    key = "knowledge" if field == "knowledge_id" else "question"
    return len(vocab[key])


def build_sequences(df: pd.DataFrame, vocab: dict, field: str = "knowledge_id",
                    max_len: int = MAX_LEN, min_len: int = 2) -> list[dict]:
    """把事件表按学生切成序列。

    - 每个学生按 seq 升序；
    - 长度 > max_len 时按 max_len 不重叠切窗（末端不足的补一个尾窗，保证最后一步被覆盖）；
    - 长度 < min_len 的学生丢弃（无法形成一次「已知上一步 → 预测本步」）。
    """
    table = vocab["knowledge"] if field == "knowledge_id" else vocab["question"]
    n_items = len(table)
    pad_id = n_items  # 特殊位：大于所有真实 id

    missing = [c for c in FEATURE_COLS if c not in df.columns]
    if missing:
        raise ValueError(
            f"事件表缺少特征列 {missing}。请先调用 kt.features.build_features() "
            "生成 8 维特征后再切序列。"
        )

    df = df.sort_values(["uid", "seq"], kind="mergesort")
    feats = df[FEATURE_COLS].to_numpy(dtype="float32")
    resp = df["correct"].to_numpy(dtype="int64")
    ids = df[field].map(table).fillna(0).to_numpy(dtype="int64")  # 未登录 → __unknown__
    uids = df["uid"].to_numpy()

    # 学生边界（order 已按 uid,seq 排好）
    change = np.flatnonzero(uids[1:] != uids[:-1]) + 1
    bounds = np.concatenate([[0], change, [len(uids)]])

    out: list[dict] = []
    for b in range(len(bounds) - 1):
        s, e = bounds[b], bounds[b + 1]
        n = e - s
        if n < min_len:
            continue
        for ws, we in _windows(n, max_len):
            L = we - ws
            if L < min_len:
                # 长序列切分后可能剩 1 步的孤立尾段，无法构成「上一步→本步」
                continue
            g = slice(s + ws, s + we)
            r = resp[g]
            resp_in = np.full(L, -1, dtype="int64")  # -1 表示「无上一步」
            if L > 1:
                resp_in[1:] = r[:-1]
            out.append({
                "ids": ids[g],
                "resp_in": resp_in,
                "feat": feats[g],
                "label": r.astype("float32"),
                "mask": np.ones(L, dtype="float32"),
                "pad_id": pad_id,
                "n_items": n_items,
            })
    return out


def _windows(n: int, max_len: int) -> list[tuple[int, int]]:
    """不重叠切窗：覆盖全部步，同一步只出现一次（评估指标不含重复样本）。

    n=150, max_len=100 → [(0,100), (100,150)]
    """
    if n <= max_len:
        return [(0, n)]
    return [(s, min(s + max_len, n)) for s in range(0, n, max_len)]


def compute_norm(seqs: list[dict]) -> tuple[np.ndarray, np.ndarray]:
    """8 维特征的 mean/std（只在训练集上算，验证/测试复用）。"""
    arr = np.concatenate([s["feat"] for s in seqs], axis=0)
    mean = arr.mean(axis=0).astype("float32")
    std = arr.std(axis=0).astype("float32")
    std[std < 1e-6] = 1.0
    return mean, std


class KTDataset(Dataset):
    """id_free=True 时把知识点 id 全部替换为 PAD_ID，模拟"部署时只走特征路"。"""

    def __init__(self, seqs: list[dict], mean: np.ndarray, std: np.ndarray,
                 id_free: bool = False):
        self.seqs = seqs
        self.mean = mean
        self.std = std
        self.id_free = id_free

    def __len__(self) -> int:
        return len(self.seqs)

    def __getitem__(self, i: int) -> dict:
        s = self.seqs[i]
        feat = (s["feat"] - self.mean) / self.std
        ids = s["ids"]
        if self.id_free:
            ids = np.full_like(ids, s["pad_id"])
        return {
            "ids": torch.from_numpy(ids),
            "resp_in": torch.from_numpy(s["resp_in"]),
            "feat": torch.from_numpy(feat.astype("float32")),
            "label": torch.from_numpy(s["label"]),
            "mask": torch.from_numpy(s["mask"]),
            "skill_cnt_raw": torch.from_numpy(s["feat"][:, 0].astype("float32").copy()),
            "skill_acc_raw": torch.from_numpy(s["feat"][:, 1].astype("float32").copy()),
            "len": int(s["ids"].shape[0]),
            "pad_id": int(s["pad_id"]),
        }

    @property
    def n_items(self) -> int:
        return self.seqs[0]["n_items"]


def collate_fn(batch: list[dict]) -> dict:
    """按 batch 内最长序列右 padding：ids 填 PAD_ID，mask=0，标签与 loss 由 mask 屏蔽。"""
    B = len(batch)
    L = max(b["len"] for b in batch)
    pad_id = int(batch[0]["pad_id"])
    ids = torch.full((B, L), pad_id, dtype=torch.long)
    resp_in = torch.full((B, L), -1, dtype=torch.long)
    feat = torch.zeros((B, L, len(FEATURE_COLS)), dtype=torch.float32)
    label = torch.zeros((B, L), dtype=torch.float32)
    mask = torch.zeros((B, L), dtype=torch.float32)
    skill_cnt_raw = torch.zeros((B, L), dtype=torch.float32)
    skill_acc_raw = torch.zeros((B, L), dtype=torch.float32)
    for i, b in enumerate(batch):
        n = b["len"]
        ids[i, :n] = b["ids"]
        resp_in[i, :n] = b["resp_in"]
        feat[i, :n] = b["feat"]
        label[i, :n] = b["label"]
        mask[i, :n] = b["mask"]
        skill_cnt_raw[i, :n] = b["skill_cnt_raw"]
        skill_acc_raw[i, :n] = b["skill_acc_raw"]
    out = {"ids": ids, "resp_in": resp_in, "feat": feat,
           "label": label, "mask": mask, "skill_cnt_raw": skill_cnt_raw,
           "skill_acc_raw": skill_acc_raw}
    if "domain" in batch[0]:
        out["domain"] = torch.tensor([int(b["domain"]) for b in batch], dtype=torch.long)
    return out
