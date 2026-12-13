# -*- coding: utf-8 -*-
"""模型加载与单请求推理。

一次请求只做 **一次前向 + MC-Dropout 多次采样**，不做逐知识点循环，
所以延迟与 history 长度线性相关（上限 100 步），不受知识点总数影响。

MC-Dropout 的做法：eval 之后单独把 Dropout 层切回 train，
用不同的随机 mask 采样 N 次，得到 p_mean 与 p_std（不确定性）。
"""
from __future__ import annotations

import json
import threading
import time
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn

from .config import ARTIFACTS, CKPT, INFER_SEED, MAX_LEN, MC_SAMPLES
from .feature_builder import build_features, normalize
from .models import DKT


class Predictor:
    def __init__(self, art_path: Path | None = None, ckpt_path: Path | None = None,
                 device: str | None = None):
        self.art = json.loads(Path(art_path or ARTIFACTS).read_text(encoding="utf-8"))
        self.model_version = self.art["modelVersion"]
        self.device = device or ("cuda" if torch.cuda.is_available() else "cpu")
        self.ckpt_path = Path(ckpt_path or CKPT)
        self.model: DKT | None = None
        self.loaded_at = 0.0
        self.infer_seed = INFER_SEED
        # MC-Dropout 靠改共享模型的 Dropout 状态实现；并发请求会互相把 eval/train 切换掉，
        # 导致同一份历史算出不同的掌握度（甚至 stddev=0、权重跳成 1）。用锁把推理段串起来。
        self._lock = threading.Lock()
        self.load()

    # ---------------------------------------------------------------- 加载
    def load(self, ckpt_path: Path | None = None) -> None:
        path = Path(ckpt_path) if ckpt_path else self.ckpt_path
        if not path.exists():
            raise FileNotFoundError(f"未找到权重 {path}（先跑 export_serving_artifacts.py）")
        ckpt = torch.load(path, map_location=self.device, weights_only=False)
        meta = ckpt["meta"]
        model = DKT(
            n_items=int(meta["n_items"]),
            n_feat=8,
            hidden=int(meta.get("hidden", 64)),
            dropout=float(meta.get("dropout", 0.3)),
        ).to(self.device)
        model.load_state_dict(ckpt["state_dict"])
        model.eval()
        self.model = model
        self.ckpt_path = path
        self.loaded_at = time.time()

    # ---------------------------------------------------------------- 推理
    def _enable_mc_dropout(self) -> None:
        assert self.model is not None
        self.model.eval()
        for m in self.model.modules():
            if isinstance(m, nn.Dropout):
                m.train()

    @torch.no_grad()
    def predict_probs(self, items, n_samples: int = MC_SAMPLES) -> np.ndarray:
        """返回 [n_samples, T] 的概率矩阵。

        按本轮确认的决策，服务默认加载 **无 ID 权重**（drop_id_p=1.0），
        所以推理时把知识点 id 全部置为 PAD_ID——与训练时的评估口径一致。
        """
        assert self.model is not None
        feats = build_features(items, self.art)
        T = feats["T"]
        if T == 0:
            return np.zeros((n_samples, 0), dtype="float32")

        feat = normalize(feats["feat_raw"], self.art)
        ids = feats["ids"].copy()
        if float(self.art.get("drop_id_p", 0.0)) > 0:
            ids = np.full_like(ids, feats["pad_id"])

        ids_t = torch.from_numpy(ids).unsqueeze(0).to(self.device)
        resp_t = torch.from_numpy(feats["resp_in"]).unsqueeze(0).to(self.device)
        feat_t = torch.from_numpy(feat).unsqueeze(0).to(self.device)

        with self._lock:
            self._enable_mc_dropout()
            # 固定随机源：同一份历史重复请求给出同一个掌握度，演示时不会出现「刷新两次数字变了」。
            if self.infer_seed >= 0:
                torch.manual_seed(self.infer_seed)
                if self.device == "cuda":
                    torch.cuda.manual_seed_all(self.infer_seed)
            out = []
            for _ in range(n_samples):
                logit = self.model(ids_t, resp_t, feat_t).squeeze(0)
                out.append(torch.sigmoid(logit).cpu().numpy())
            self.model.eval()
        probs = np.stack(out, axis=0).astype("float32")
        return probs

    def predict_one(self, items) -> dict:
        """返回 p_mean / p_std（长度 T）以及特征中间结果。"""
        probs = self.predict_probs(items)
        if probs.shape[1] == 0:
            return {"p_mean": np.zeros(0), "p_std": np.zeros(0), "features": None}
        return {"p_mean": probs.mean(axis=0), "p_std": probs.std(axis=0),
                "features": build_features(items, self.art)}

    # ---------------------------------------------------------------- 元信息
    def info(self) -> dict:
        return {
            "modelVersion": self.model_version,
            "device": self.device,
            "ckpt": str(self.ckpt_path),
            "n_items": self.art["n_items"],
            "drop_id_p": self.art.get("drop_id_p", 0.0),
            "inferSeed": self.infer_seed,
            "loaded": self.model is not None,
        }


_PREDICTOR: Predictor | None = None


def get_predictor() -> Predictor:
    global _PREDICTOR
    if _PREDICTOR is None:
        _PREDICTOR = Predictor()
    return _PREDICTOR
