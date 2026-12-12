# -*- coding: utf-8 -*-
"""SAKT（Self-Attentive Knowledge Tracing，Pandey & Karypis 2019）。

用 Transformer 自注意力替代 RNN：当前位置直接对「历史上所有相关步骤」加权，
不必像 LSTM 那样逐步传递状态。

    query_t = item_emb(id_t)
    key_i   = Linear([item_emb(id_i), resp_emb(r_i)])
    value_i = 同 key
    因果 mask：位置 t 只能看到 <= t 的历史

本实现为简化版：单层 4 头，未加位置相对编码（该数据集无真实时间戳）。
"""
from __future__ import annotations

import torch
import torch.nn as nn


class SAKT(nn.Module):
    def __init__(self, n_items: int, n_feat: int = 8, emb_dim: int = 64,
                 heads: int = 4, dropout: float = 0.3, feat_hidden: int = 32):
        super().__init__()
        self.n_items = n_items
        self.emb_dim = emb_dim
        self.heads = heads

        self.item_emb = nn.Embedding(n_items + 1, emb_dim, padding_idx=n_items)
        self.resp_emb = nn.Embedding(3, emb_dim // 2)
        self.feat_mlp = nn.Sequential(nn.Linear(n_feat, feat_hidden), nn.ReLU())
        self.kv_proj = nn.Linear(emb_dim + emb_dim // 2, emb_dim)
        self.attn = nn.MultiheadAttention(emb_dim, heads, batch_first=True,
                                          dropout=dropout)
        self.norm1 = nn.LayerNorm(emb_dim)
        self.ff = nn.Sequential(
            nn.Linear(emb_dim, emb_dim * 2), nn.ReLU(),
            nn.Dropout(dropout), nn.Linear(emb_dim * 2, emb_dim),
        )
        self.norm2 = nn.LayerNorm(emb_dim)
        self.drop = nn.Dropout(dropout)
        self.head = nn.Sequential(
            nn.Linear(emb_dim + feat_hidden, 64), nn.ReLU(),
            nn.Dropout(dropout), nn.Linear(64, 1),
        )

    def forward(self, ids: torch.Tensor, resp_in: torch.Tensor,
                feat: torch.Tensor) -> torch.Tensor:
        B, L = ids.shape
        device = ids.device

        q = self.item_emb(ids)
        r = self.resp_emb((resp_in + 1).clamp(min=0, max=2))
        kv = self.kv_proj(torch.cat([self.item_emb(ids), r], dim=-1))

        # 因果 mask（True 表示屏蔽）+ 屏蔽 padding 作为 key
        # 新版 MHA 要求 3D bool mask 形状为 (B*heads, L, S)
        causal = torch.ones(L, L, dtype=torch.bool, device=device).triu(1)
        pad = ids.eq(self.n_items)                       # [B, L]
        mask = causal.unsqueeze(0) | pad.unsqueeze(1)     # [B, L, L]
        mask = mask.repeat_interleave(self.heads, dim=0)  # [B*heads, L, L]

        out, _ = self.attn(q, kv, kv, attn_mask=mask, need_weights=False)
        out = self.norm1(out + q)
        out = self.norm2(out + self.ff(out))
        out = self.drop(out)

        f = self.feat_mlp(feat)
        return self.head(torch.cat([out, f], dim=-1)).squeeze(-1)
