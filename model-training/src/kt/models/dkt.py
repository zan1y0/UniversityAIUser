# -*- coding: utf-8 -*-
"""DKT（Deep Knowledge Tracing，Piech et al. 2015）。

结构:  (知识点嵌入 ‖ 上一步作答嵌入 ‖ 8维特征经 MLP) → LSTM(128) → Dropout → 线性头 → 答对概率

输入约定:
    ids       [B, L]  知识点 id（PAD_ID = n_items）
    resp_in   [B, L]  上一步答案：-1 无上一步 / 0 错 / 1 对
    feat      [B, L, 8]  已标准化特征

输出:
    logit     [B, L]  未过 sigmoid 的答对对数几率

注意:
    LSTM 单向 + 右 padding，前面的输出不受尾部 padding 影响，无需 pack_padded_sequence。
"""
from __future__ import annotations

import torch
import torch.nn as nn


class DKT(nn.Module):
    def __init__(self, n_items: int, n_feat: int = 8, emb_dim: int = 64,
                 hidden: int = 128, dropout: float = 0.3, feat_hidden: int = 32):
        super().__init__()
        self.n_items = n_items
        self.n_feat = n_feat
        self.hidden = hidden
        self.dropout = dropout

        # PAD_ID = n_items，嵌入表要多一行；padding_idx 让该行不参与梯度更新
        self.item_emb = nn.Embedding(n_items + 1, emb_dim, padding_idx=n_items)
        # -1/0/1 映射到 0/1/2
        self.resp_emb = nn.Embedding(3, emb_dim)
        self.feat_mlp = nn.Sequential(
            nn.Linear(n_feat, feat_hidden),
            nn.ReLU(),
        )

        in_dim = emb_dim + emb_dim + feat_hidden
        self.lstm = nn.LSTM(input_size=in_dim, hidden_size=hidden, batch_first=True)
        self.drop = nn.Dropout(dropout)
        self.head = nn.Sequential(
            nn.Linear(hidden, 64),
            nn.ReLU(),
            nn.Dropout(dropout),
            nn.Linear(64, 1),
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
