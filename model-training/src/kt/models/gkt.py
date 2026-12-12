# -*- coding: utf-8 -*-
"""GKT（Graph Knowledge Tracing，Nakagawa et al. 2019）。

相对 DKT 的唯一改动：知识点嵌入不再直接查表，而是先经一层 GCN 在**先修图**上聚合:

    H = ReLU(Â · E · W)              Â = D^(-1/2)(A+I)D^(-1/2)
    x_t = [H[skill_t], response_emb_{t-1}, 8维特征]  → GRU(128) → 预测头

效果：学到「学会 A 会带动 B」——这是纯序列模型（DKT/SAKT）做不到的。
轨 A 无先修图时退化为全连接，聚合结果几乎是全局均值，预期与 DKT 持平。
"""
from __future__ import annotations

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F


class GKT(nn.Module):
    def __init__(self, n_items: int, adj: np.ndarray, n_feat: int = 8,
                 emb_dim: int = 64, hidden: int = 128, dropout: float = 0.3,
                 feat_hidden: int = 32, residual: bool = True):
        super().__init__()
        self.n_items = n_items
        self.residual = residual
        self.register_buffer("adj", torch.tensor(adj, dtype=torch.float32))

        self.item_emb = nn.Embedding(n_items + 1, emb_dim, padding_idx=n_items)
        self.gcn_w = nn.Linear(emb_dim, emb_dim, bias=False)
        self.resp_emb = nn.Embedding(3, emb_dim)
        self.feat_mlp = nn.Sequential(nn.Linear(n_feat, feat_hidden), nn.ReLU())

        in_dim = emb_dim + emb_dim + feat_hidden
        self.gru = nn.GRU(in_dim, hidden, batch_first=True)
        self.drop = nn.Dropout(dropout)
        self.head = nn.Sequential(
            nn.Linear(hidden, 64), nn.ReLU(), nn.Dropout(dropout), nn.Linear(64, 1),
        )

    def item_vectors(self) -> torch.Tensor:
        """GCN 聚合后的知识点向量，形状 [n_items+1, emb_dim]，末行为 PAD 零向量。

        Â 归一化会把自环权重压到约 1/(deg+1)，自身信息被稀释；残差把原始嵌入
        加回去，使 GCN 只提供「邻居增量」而不是覆盖原有表示。
        """
        e = self.item_emb.weight[: self.n_items]          # [N, d]
        h = F.relu(self.adj @ self.gcn_w(e))              # [N, d]
        if self.residual:
            h = h + e
        pad = torch.zeros(1, h.size(1), device=h.device, dtype=h.dtype)
        return torch.cat([h, pad], dim=0)                 # [N+1, d]

    def forward(self, ids: torch.Tensor, resp_in: torch.Tensor,
                feat: torch.Tensor) -> torch.Tensor:
        h_all = self.item_vectors()
        x = h_all[ids]                                    # [B, L, d]
        r = self.resp_emb((resp_in + 1).clamp(min=0, max=2))
        f = self.feat_mlp(feat)
        seq = torch.cat([x, r, f], dim=-1)
        out, _ = self.gru(seq)
        out = self.drop(out)
        return self.head(out).squeeze(-1)
