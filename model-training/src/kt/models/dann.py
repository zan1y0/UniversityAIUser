# -*- coding: utf-8 -*-
"""DANN（Domain-Adversarial Neural Network，域对抗神经网络）的 GRL 与 ID-Free 主干。

用途：让模型学到的表示**无法区分来自哪个域（轨 A / 轨 B）**，从而跨域泛化。

原理：
    主任务头      最大化「预测对错」的准确率
    域分类头      最大化「分辨来自哪个数据集」的准确率
    GRL           在前向不变、反向取负并乘 λ，把域分类器的梯度**反向**灌给主干
    → 主干被迫学出「域不可分」的表示，即域不变特征

λ 调度（原论文做法）：p 从 0 线性升到 1，λ = 2/(1+e^(-10p)) - 1，从 0 平滑升到 1。
前期主任务主导（λ≈0），后期对抗加强（λ→1）。
"""
from __future__ import annotations

import torch
import torch.nn as nn
import torch.nn.functional as F


class GradientReversal(torch.autograd.Function):
    """前向恒等，反向取负并乘以 λ。"""

    @staticmethod
    def forward(ctx, x: torch.Tensor, lam: float) -> torch.Tensor:
        ctx.lam = lam
        return x.view_as(x)

    @staticmethod
    def backward(ctx, grad_output: torch.Tensor):
        return -ctx.lam * grad_output, None


def grl(x: torch.Tensor, lam: float) -> torch.Tensor:
    return GradientReversal.apply(x, lam)


def schedule_lambda(p: float) -> float:
    """p∈[0,1] → λ∈[0,1]，前期接近 0、后期接近 1。"""
    return 2.0 / (1.0 + pow(2.718281828, -10.0 * p)) - 1.0


class IDSFreeDANN(nn.Module):
    """ID-Free（不依赖知识点编号）的域对抗主干。

    输入只用「上一步作答 + 8 维特征」序列，不含知识点 id —— 因为轨 A 与轨 B 的
    知识点编号体系完全不同，共享 id 嵌入没有意义。跨域迁移只能发生在行为特征空间。

    forward 返回 (主任务 logit, 域分类 logit)。
    """

    def __init__(self, n_feat: int = 8, resp_dim: int = 16, hidden: int = 64,
                 n_domains: int = 2, dropout: float = 0.3):
        super().__init__()
        self.resp_emb = nn.Embedding(3, resp_dim)
        self.feat_mlp = nn.Sequential(nn.Linear(n_feat, 32), nn.ReLU())
        self.gru = nn.GRU(resp_dim + 32, hidden, batch_first=True)
        self.drop = nn.Dropout(dropout)
        self.head_main = nn.Sequential(
            nn.Linear(hidden, 64), nn.ReLU(), nn.Dropout(dropout), nn.Linear(64, 1),
        )
        self.head_domain = nn.Sequential(
            nn.Linear(hidden, 32), nn.ReLU(), nn.Linear(32, n_domains),
        )

    def encode(self, resp_in: torch.Tensor, feat: torch.Tensor) -> torch.Tensor:
        r = self.resp_emb((resp_in + 1).clamp(min=0, max=2))
        f = self.feat_mlp(feat)
        h, _ = self.gru(torch.cat([r, f], dim=-1))
        return self.drop(h)

    def forward(self, ids: torch.Tensor, resp_in: torch.Tensor, feat: torch.Tensor,
                lam: float = 0.0):
        # ids 参数保留只为与其它模型签名一致，本模型不使用
        h = self.encode(resp_in, feat)
        logit_main = self.head_main(h).squeeze(-1)
        logit_domain = self.head_domain(grl(h, lam))
        return logit_main, logit_domain
