# -*- coding: utf-8 -*-
"""服务端配置。所有路径都基于 model-serving 根目录，避免依赖训练工程。"""
from __future__ import annotations

import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ARTIFACTS = ROOT / "artifacts" / "serving_artifacts.json"
CKPT = Path(os.getenv("KT_CKPT", str(ROOT.parent / "model-training" / "outputs"
                                      / "checkpoints" / "dkt_b_noid100.pt")))
BANDIT_STATE = ROOT / "outputs" / "bandit_state.npz"

# 推理超参（必须与训练一致）
MAX_LEN = 100             # 只用最近 100 步
MC_SAMPLES = 5            # 单请求内 MC-Dropout 采样次数（比离线评估的 10 次省一半延迟）
# MC-Dropout 的 mask 每次请求重新采样，同一份历史两次请求的掌握度会差零点几个百分点。
# 演示需要「同一输入给出同一个数」，所以每次推理前重置随机源；设 KT_SEED=-1 可恢复纯随机采样。
INFER_SEED = int(os.getenv("KT_SEED", "0"))
SIGMA0 = 0.25             # 收缩融合的不确定性容忍度
N_FULL = 10               # 样本数达到 10 视为"足够"
DECAY_STEP = 20.0         # 掌握度时间衰减：每 20 步衰减到 1/e（无时间戳时的替代口径）
LOW_MASTERY = 0.4
HIGH_MASTERY = 0.7
ZPD_CENTER = 0.5

# LinUCB
BANDIT_ALPHA = 0.3
BANDIT_DIM = 7
REWARD_SCALE = 1000.0
PERSIST_EVERY = 200       # 每 200 次 feedback 落盘一次
