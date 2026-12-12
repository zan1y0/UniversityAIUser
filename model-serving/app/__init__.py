# -*- coding: utf-8 -*-
"""知识追踪推理服务包。

模块划分：
    config          路径与超参
    schemas         入参/出参的 Pydantic 模型
    models          DKT 网络结构（与训练侧逐层一致）
    feature_builder 8 维特征复现 + 掌握度聚合
    fusion          收缩融合
    predictor       权重加载 + MC-Dropout 推理
    bandit          LinUCB 与状态持久化
    recommend       推荐排序与中文理由
    main            FastAPI 五个端点
"""

import os

# 必须在 numpy 被 import 之前设置。
# Windows 上 MKL 会在非主线程里反复调 LAPACK —— FastAPI 的同步路由跑在 anyio
# 工作线程池，而 LinUCB 的 scores() 每次要做一批 7×7 求逆/solve。多线程 BLAS
# 线程池在这种调用模式下会累积到进程级 abort（Fatal Python error: Aborted，
# pytest 里表现为整进程被杀、抓不到异常）。
# 锁成单线程后这类小矩阵走串行 LAPACK，既稳定也更快（7×7 本来吃不到并行收益）。
# 用 setdefault 是为了不覆盖用户显式指定的值。
os.environ.setdefault("MKL_NUM_THREADS", "1")
os.environ.setdefault("OMP_NUM_THREADS", "1")
os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
