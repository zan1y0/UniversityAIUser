# -*- coding: utf-8 -*-
"""入参 / 出参的 Pydantic 模型，字段与 docs/模型服务接口契约与后端实现清单.md §1.3 对齐。

校验策略（按本轮确认的决策）：
    history[].knowledgeId 缺失 → 返回 400，不做静默降级。
    因为静默用 __unknown__ 顶替会让掌握度全部失去意义，而后端会把 200 当作成功。
"""
from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field, field_validator


class HistoryItem(BaseModel):
    knowledgeId: str = Field(..., min_length=1, description="知识点 id，必填")
    correct: int = Field(..., ge=0, le=1, description="1 答对 / 0 答错")
    questionId: str | None = Field(None, description="题目 id，缺失时用 knowledgeId 代替")
    durationMs: int | None = Field(0, ge=0)
    attemptNo: int | None = Field(1, ge=0)
    answeredAt: str | None = None

    @field_validator("knowledgeId")
    @classmethod
    def not_blank(cls, v: str) -> str:
        if not v.strip():
            raise ValueError("knowledgeId 不能为空字符串")
        return v.strip()


class MasteryRequest(BaseModel):
    userId: str = Field(..., min_length=1, max_length=128)
    subjectId: str = Field(..., min_length=1, max_length=64)
    mode: Literal["practice", "exam", "review"] = "practice"
    history: list[HistoryItem] = Field(default_factory=list)
    candidates: list[str] = Field(default_factory=list, description="候选知识点 id")
    topK: int = Field(5, ge=1, le=20)

    @field_validator("history")
    @classmethod
    def limit_history(cls, v: list[HistoryItem]) -> list[HistoryItem]:
        # 只取最近 100 步（与训练口径一致），超出部分丢弃而不是报错
        return v[-100:] if len(v) > 100 else v


class MasteryItem(BaseModel):
    knowledgeId: str
    mastery: float | None = Field(None, description="0–1；无历史时返回 null，不返回 0")
    sampleCount: int = 0
    stddev: float = 0.0
    weight: float = 0.0
    source: Literal["model", "blend", "rule", "bandit"] = "rule"


class RecommendItem(BaseModel):
    questionId: str
    knowledgeId: str
    rank: int
    ucbScore: float
    confidence: float
    reason: str


class MasteryResponse(BaseModel):
    modelVersion: str
    knowledgeMastery: list[MasteryItem]
    recommendedQuestions: list[RecommendItem] = Field(default_factory=list)
    latencyMs: float
    degraded: bool = False
    degradeReason: str | None = None


class HealthResponse(BaseModel):
    status: str
    modelLoaded: bool
    modelVersion: str
    device: str
    banditLoaded: bool
    banditPulls: int
    uptimeSec: float


class FeedbackRequest(BaseModel):
    userId: str = Field(..., min_length=1)
    knowledgeId: str = Field(..., min_length=1)
    recommended: int = Field(1, ge=0, le=1, description="1 表示该知识点确实被推荐了")
    reward: float = Field(..., ge=0.0, le=1.0, description="掌握度增益，0–1")


class FeedbackResponse(BaseModel):
    ok: bool
    pulls: int
    persisted: bool


class ReloadRequest(BaseModel):
    ckptPath: str | None = None


class ReloadResponse(BaseModel):
    ok: bool
    modelVersion: str
    ckpt: str
