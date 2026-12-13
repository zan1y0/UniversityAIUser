# -*- coding: utf-8 -*-
"""收缩融合：把模型概率与规则正确率按可信度加权。

    w       = min(n/10, 1) · max(0, 1 − stddev/0.25)
    mastery = w · p_model + (1 − w) · rule_rate

判读门槛:
    n = 0          → mastery = null（不输出可疑的 0 或 1）
    w ≥ 0.7        → source = model
    w ≤ 0.3        → source = rule
    其余           → source = blend
"""
from __future__ import annotations

from .config import N_FULL, SIGMA0


def fuse(p_model: float | None, stddev: float, n: int,
         rule_rate: float | None) -> dict:
    if p_model is None or n <= 0:
        return {"mastery": None, "weight": 0.0, "source": "rule"}

    rule = rule_rate if rule_rate is not None else p_model
    w = min(n / float(N_FULL), 1.0) * max(0.0, 1.0 - stddev / SIGMA0)
    w = float(max(0.0, min(1.0, w)))
    mastery = w * p_model + (1.0 - w) * rule

    if w >= 0.7:
        source = "model"
    elif w <= 0.3:
        source = "rule"
    else:
        source = "blend"

    return {"mastery": round(float(mastery), 4), "weight": round(w, 4), "source": source}
