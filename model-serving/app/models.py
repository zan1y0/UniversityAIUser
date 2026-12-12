# -*- coding: utf-8 -*-
"""从 training 侧复制的模型定义。

服务端必须自包含：不能 import model-training（训练代码不入库、两个工程独立）。
结构必须与训练时逐层一致，否则 load_state_dict 会报 key 不匹配。
"""
from __future__ import annotations

import torch
import torch.nn as nn


class DKT(nn.Module):
    """(知识点嵌入 ‖ 上一步作答嵌入 ‖ 8维特征 MLP) → LSTM → Dropout → 线性头。"""

    def __init__(self, n_items: int, n_feat: int = 8, emb_dim: int = 64,
                 hidden: int = 128, dropout: float = 0.3, feat_hidden: int = 32):
        super().__init__()
        self.n_items = n_items
        self.n_feat = n_feat
        self.hidden = hidden
        self.dropout = dropout

        self.item_emb = nn.Embedding(n_items + 1, emb_dim, padding_idx=n_items)
        self.resp_emb = nn.Embedding(3, emb_dim)
        self.feat_mlp = nn.Sequential(nn.Linear(n_feat, feat_hidden), nn.ReLU())

        in_dim = emb_dim + emb_dim + feat_hidden
        self.lstm = nn.LSTM(input_size=in_dim, hidden_size=hidden, batch_first=True)
        self.drop = nn.Dropout(dropout)
        self.head = nn.Sequential(
            nn.Linear(hidden, 64), nn.ReLU(), nn.Dropout(dropout), nn.Linear(64, 1),
        )

    def forward(self, ids: torch.Tensor, resp_in: torch.Tensor,
                feat: torch.Tensor) -> torch.Tensor:
        e = self.item_emb(ids)
        r = self.resp_emb((resp_in + 1).clamp(min=0, max=2))
        f = self.feat_mlp(feat)
        x = torch.cat([e, r, f], dim=-1)
        h, _ = self.lstm(x)
        h = self.drop(h)
        return self.head(h).squeeze(-1)
