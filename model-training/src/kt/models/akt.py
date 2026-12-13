# -*- coding: utf-8 -*-
"""AKT（Attentive Knowledge Tracing，Ghosh et al. 2020）— 简化实现。

原版两项核心：Rasch 嵌入（题目难度 − 学生能力）+ 单调注意力。
本实现保留 Rasch 嵌入与因果注意力，**未实现学生能力隐变量**（离线训无学生侧参数），
用「题目难度嵌入可学习向量」代替 Rasch 中的 d_i，作为 DKT/SAKT 之间的对照模型。

    query_t = item_emb(id_t) − diff_emb(id_t)      （Rasch 距离形式）
    key_i   = item_emb(id_i) + diff_emb(id_i) + resp_emb(r_i)
    value_i = item_emb(id_i) + resp_emb(r_i)
"""
from __future__ import annotations

import torch
import torch.nn as nn


class AKT(nn.Module):
    def __init__(self, n_items: int, n_feat: int = 8, emb_dim: int = 64,
                 heads: int = 4, dropout: float = 0.3, feat_hidden: int = 32):
        super().__init__()
        self.n_items = n_items
        self.heads = heads

        self.item_emb = nn.Embedding(n_items + 1, emb_dim, padding_idx=n_items)
        self.diff_emb = nn.Embedding(n_items + 1, emb_dim, padding_idx=n_items)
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

        item = self.item_emb(ids)
        diff = self.diff_emb(ids)
        r = self.resp_emb((resp_in + 1).clamp(min=0, max=2))

        q = item - diff
        kv = self.kv_proj(torch.cat([item + diff, r], dim=-1))
        val = self.kv_proj(torch.cat([item, r], dim=-1))

        causal = torch.ones(L, L, dtype=torch.bool, device=device).triu(1)
        pad = ids.eq(self.n_items)
        mask = causal.unsqueeze(0) | pad.unsqueeze(1)
        mask = mask.repeat_interleave(self.heads, dim=0)  # [B*heads, L, L]

        out, _ = self.attn(q, kv, val, attn_mask=mask, need_weights=False)
        out = self.norm1(out + q)
        out = self.norm2(out + self.ff(out))
        out = self.drop(out)

        f = self.feat_mlp(feat)
        return self.head(torch.cat([out, f], dim=-1)).squeeze(-1)
