# -*- coding: utf-8 -*-
"""绘图公共设置：让 matplotlib 能显示中文。"""
from __future__ import annotations


def cn_plt():
    """返回已配好中文字体的 pyplot。Windows 优先用微软雅黑。"""
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    plt.rcParams["font.sans-serif"] = [
        "Microsoft YaHei", "SimHei", "Noto Sans CJK SC", "DejaVu Sans",
    ]
    plt.rcParams["axes.unicode_minus"] = False
    return plt
