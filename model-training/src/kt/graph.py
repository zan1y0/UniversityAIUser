# -*- coding: utf-8 -*-
"""知识点先修图：建边 → 对称化 → 归一化邻接。

GKT 需要 Â = D^(-1/2) (A + I) D^(-1/2)

三种建图模式:
    prereq    用 data/processed/<track>/edges.json 的先修边（轨 B 独有）
    full      全连接（轨 A 无先修图时的退化方案：任意两个知识点都相连）
    identity  仅自环（等价于不用图，作为消融对照）

对外接口:
    load_edges(track)                    -> list[dict]
    build_adj(track, n_items, mode)      -> np.ndarray [N, N]（已归一化）
    graph_stats(adj)                     -> dict
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
PROC = ROOT / "data" / "processed"


def load_edges(track: str) -> list[dict]:
    path = PROC / track / "edges.json"
    if not path.exists():
        return []
    return json.loads(path.read_text(encoding="utf-8"))


def build_adj(track: str, n_items: int, mode: str = "auto",
              symmetric: bool = True) -> np.ndarray:
    """构造并归一化邻接矩阵。

    mode="auto"：有 edges.json 用 prereq，否则退化 full。
    """
    edges = load_edges(track)
    if mode == "auto":
        mode = "prereq" if edges else "full"

    A = np.zeros((n_items, n_items), dtype=np.float64)
    if mode == "prereq":
        vocab = json.loads((PROC / track / "vocab.json").read_text(encoding="utf-8"))
        table = vocab["knowledge"]
        kept = 0
        for e in edges:
            i = table.get(e.get("child"))
            j = table.get(e.get("parent"))
            if i is None or j is None:
                continue
            A[i, j] = 1.0
            if symmetric:
                A[j, i] = 1.0
            kept += 1
        print(f"[图] mode=prereq  原始边 {len(edges)}  可用边 {kept}  "
              f"知识点 {n_items}")
    elif mode == "full":
        A = np.ones((n_items, n_items), dtype=np.float64) - np.eye(n_items)
        print(f"[图] mode=full（无先修图，退化为全连接）  知识点 {n_items}")
    elif mode == "identity":
        print(f"[图] mode=identity（仅自环，消融对照）  知识点 {n_items}")
    else:
        raise ValueError(f"未知 graph mode: {mode}")

    A += np.eye(n_items)  # 自环
    return _normalize(A).astype("float32")


def _normalize(A: np.ndarray) -> np.ndarray:
    """Â = D^(-1/2) A D^(-1/2)。"""
    deg = A.sum(axis=1)
    d_inv_sqrt = np.zeros_like(deg)
    nz = deg > 0
    d_inv_sqrt[nz] = 1.0 / np.sqrt(deg[nz])
    return d_inv_sqrt[:, None] * A * d_inv_sqrt[None, :]


def graph_stats(adj: np.ndarray) -> dict:
    off = adj - np.diag(np.diag(adj))
    return {
        "n_nodes": int(adj.shape[0]),
        "n_edges": int((off > 0).sum() // 2),
        "density": round(float((off > 0).sum() / (adj.shape[0] ** 2)), 6),
        "mean_degree": round(float((off > 0).sum(axis=1).mean()), 2),
    }
