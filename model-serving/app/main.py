# -*- coding: utf-8 -*-
"""FastAPI 应用：五个端点，与 docs/模型服务接口契约与后端实现清单.md §1 对齐。

    GET  /health                    健康检查
    GET  /v1/model/info             模型元信息
    POST /v1/mastery                主接口：掌握度 + 推荐
    POST /v1/bandit/feedback        在线反馈（更新 LinUCB）
    POST /v1/reload                 热加载权重

降级原则：内部异常不向上抛 500，而是返回 200 + degraded=true + 规则口径结果，
只有「入参不合法」才返回 400/422。这样后端 800ms 超时后仍有兜底。
"""
from __future__ import annotations

import os
import time

from fastapi import Body, FastAPI, Request
from fastapi.responses import JSONResponse

from .bandit import BanditService
from .config import BANDIT_STATE, DECAY_STEP
from .feature_builder import mastery_aggregation
from .fusion import fuse
from .predictor import get_predictor
from .recommend import build_ctx, rank_candidates
from .schemas import (FeedbackRequest, FeedbackResponse, HealthResponse, HistoryItem,
                      MasteryItem, MasteryRequest, MasteryResponse, RecommendItem,
                      ReloadRequest, ReloadResponse)

app = FastAPI(title="KT Model Serving", version="1.0.0")
START_TS = time.time()
_BANDIT: BanditService | None = None


def bandit_service() -> BanditService:
    global _BANDIT
    if _BANDIT is None:
        art = get_predictor().art
        _BANDIT = BanditService(list(art["knowledge_vocab"].keys()), BANDIT_STATE)
    return _BANDIT


@app.get("/health", response_model=HealthResponse)
def health() -> dict:
    p = get_predictor()
    b = bandit_service()
    return {
        "status": "ok",
        "modelLoaded": p.model is not None,
        "modelVersion": p.model_version,
        "device": p.device,
        "banditLoaded": bool(b.loaded),
        "banditPulls": int(b.bandit.n_pulls.sum()),
        "uptimeSec": round(time.time() - START_TS, 1),
    }


@app.get("/v1/model/info")
def model_info() -> dict:
    info = get_predictor().info()
    info["bandit"] = bandit_service().info()
    return info


@app.post("/v1/mastery", response_model=MasteryResponse)
def mastery(req: MasteryRequest) -> MasteryResponse:
    t0 = time.perf_counter()
    p = get_predictor()
    art = p.art

    # 入参已由 Pydantic 校验；缺 knowledgeId 会在 422 之前就被拦下（见 schemas 注释）
    if not req.history:
        return MasteryResponse(
            modelVersion=p.model_version, knowledgeMastery=[],
            recommendedQuestions=[], latencyMs=0.0,
            degraded=False, degradeReason="history 为空，无历史可推断",
        )

    try:
        res = p.predict_one(req.history)
        p_mean, p_std = res["p_mean"], res["p_std"]
    except Exception as e:  # 模型异常 → 降级到规则口径
        return _degrade(req, str(e), t0)

    agg = mastery_aggregation(req.history, p_mean, art, decay_step=DECAY_STEP)
    per_know = _collect_stats(req.history)
    # 掌握度口径：对每个知识点追加一条占位作答，取模型对「下一步」的预测。
    # 历史各步预测的加权平均对刚发生的一次作答几乎不敏感，答错也可能因为末项预测偏高而上升；
    # 占位步反映的是「答完这一题之后，再答一题能对的概率」，方向与对错一致。
    probed = _probe_next(p, req.history, list(agg.keys()))
    if os.getenv("KT_DEBUG"):
        print(f"[KT] history={len(req.history)} 前三条kid={[h.knowledgeId for h in req.history[:3]]} "
              f"candidates={req.candidates} agg_keys={list(agg.keys())} "
              f"probed={ {k: round(v[0], 4) for k, v in probed.items()} }", flush=True)

    items: list[MasteryItem] = []
    mastery_map: dict[str, dict] = {}
    for k, rec in agg.items():
        mean, probed_std = probed.get(k, (rec["p_model"], 0.25))
        # 单请求的 MC 采样标准差量级很小，沿用原来的 0.5 缩放，避免融合权重被顶到 1。
        std = probed_std * 0.5
        fu = fuse(mean, std, rec["n"], rec["rule_rate"])
        item = MasteryItem(
            knowledgeId=k,
            mastery=fu["mastery"],
            sampleCount=int(rec["n"]),
            stddev=round(float(std), 4),
            weight=fu["weight"],
            source=fu["source"],
        )
        items.append(item)
        mastery_map[k] = {"mastery": fu["mastery"], "sampleCount": rec["n"]}

    recs: list[RecommendItem] = []
    if req.candidates:
        raw = rank_candidates(req.candidates, mastery_map, bandit_service(),
                              per_know, req.topK, req.mode)
        recs = [RecommendItem(**r) for r in raw]

    return MasteryResponse(
        modelVersion=p.model_version,
        knowledgeMastery=items,
        recommendedQuestions=recs,
        latencyMs=round((time.perf_counter() - t0) * 1000, 2),
    )


def _degrade(req: MasteryRequest, reason: str, t0: float) -> MasteryResponse:
    """模型不可用时，用纯规则口径（历史正确率 + 时间衰减）返回，不返回 500。"""
    agg = {}
    T = len(req.history)
    for t, it in enumerate(req.history):
        rec = agg.setdefault(it.knowledgeId, {"c": 0, "n": 0})
        rec["c"] += int(it.correct)
        rec["n"] += 1
    items = [
        MasteryItem(knowledgeId=k, mastery=round(v["c"] / v["n"], 4),
                    sampleCount=v["n"], stddev=0.25, weight=0.0, source="rule")
        for k, v in agg.items()
    ]
    return MasteryResponse(
        modelVersion="kt-rule-v1", knowledgeMastery=items, recommendedQuestions=[],
        latencyMs=round((time.perf_counter() - t0) * 1000, 2),
        degraded=True, degradeReason=reason[:200],
    )


def _probe_next(p, items, knowledge_ids) -> dict:
    """对每个知识点追加一条占位作答，返回该步预测的（均值, 标准差）。

    占位步的 correct 只影响它之后的序列状态，而它在末尾，所以取值不影响对它的预测；
    这样同一个知识点只需要多跑一次前向，代价是「知识点数 × 单次推理」。
    """
    out: dict[str, tuple[float, float]] = {}
    for k in knowledge_ids:
        ext = list(items) + [HistoryItem(knowledgeId=k, correct=0, questionId=k,
                                         durationMs=0, attemptNo=1)]
        probs = p.predict_probs(ext)
        last = probs[:, -1]
        out[k] = (float(last.mean()), float(last.std()))
    return out


def _std_for_k(items, p_std, k: str) -> float:
    vals = [float(p_std[t]) for t, it in enumerate(items) if it.knowledgeId == k]
    return float(sum(vals) / len(vals)) if vals else 0.25


def _collect_stats(items) -> dict:
    """汇总每个知识点的 recent3 / gap / difficulty / questionId，供推荐打分用。"""
    out: dict[str, dict] = {}
    k_hist: dict[str, list[int]] = {}
    k_last: dict[str, int] = {}
    k_q: dict[str, str] = {}
    g_cnt, g_cs = 0, 0
    for t, it in enumerate(items):
        k = it.knowledgeId
        hist = k_hist.setdefault(k, [])
        out.setdefault(k, {})
        out[k]["recent3"] = (sum(hist[-3:]) / min(len(hist), 3)) if hist else 0.5
        out[k]["gap"] = float(t - k_last.get(k, 0)) if k_last.get(k) is not None else 0.0
        out[k]["global_acc"] = (g_cs / g_cnt) if g_cnt > 0 else 0.5
        out[k]["questionId"] = k_q.setdefault(k, it.questionId or k)
        hist.append(int(it.correct))
        k_last[k] = t
        g_cnt += 1
        g_cs += int(it.correct)
    return out


@app.post("/v1/bandit/feedback", response_model=FeedbackResponse)
def feedback(req: FeedbackRequest) -> FeedbackResponse:
    b = bandit_service()
    art = get_predictor().art
    m = float(req.reward)
    ctx = build_ctx(m, 1, m, m, 0.0, float(art["difficulty"].get(req.knowledgeId, 0.5)))
    r = b.feedback(req.knowledgeId, ctx, m)
    return FeedbackResponse(ok=True, pulls=int(r["pulls"]), persisted=bool(r["persisted"]))


@app.post("/v1/reload", response_model=ReloadResponse)
def reload(req: ReloadRequest | None = Body(None)) -> ReloadResponse:
    p = get_predictor()
    path = (req.ckptPath if req else None) or None
    p.load(path)
    return ReloadResponse(ok=True, modelVersion=p.model_version, ckpt=str(p.ckpt_path))


@app.exception_handler(Exception)
async def on_error(request: Request, exc: Exception) -> JSONResponse:
    return JSONResponse(
        status_code=500,
        content={"detail": "internal error", "error": str(exc)[:300]},
    )
