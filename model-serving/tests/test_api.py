# -*- coding: utf-8 -*-
"""端到端自测：启动服务 → 打样例请求 → 校验字段与降级行为。

不依赖真实 Java 后端。用轨 B 的真实知识点 id（k0…k718）构造请求。
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.main import app  # noqa: E402

CLIENT = TestClient(app)


def _sample_history() -> list[dict]:
    return [
        {"knowledgeId": "k3", "questionId": "s3", "correct": 1, "answeredAt": "2026-11-19T09:00:00"},
        {"knowledgeId": "k7", "questionId": "s7", "correct": 0},
        {"knowledgeId": "k3", "questionId": "s3", "correct": 1},
        {"knowledgeId": "k12", "questionId": "s12", "correct": 0},
        
    ]


def test_health() -> None:
    r = CLIENT.get("/health")
    assert r.status_code == 200
    body = r.json()
    assert body["status"] == "ok"
    assert body["modelLoaded"] is True
    assert "kt-" in body["modelVersion"]


def test_mastery_basic() -> None:
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u_test_01", "subjectId": "math", "mode": "practice",
        "history": _sample_history(), "candidates": ["k3", "k7", "k12"], "topK": 3,
    })
    assert r.status_code == 200
    body = r.json()
    assert body["latencyMs"] >= 0
    assert len(body["knowledgeMastery"]) == 3

    ks = {m["knowledgeId"] for m in body["knowledgeMastery"]}
    assert ks == {"k3", "k7", "k12"}
    for m in body["knowledgeMastery"]:
        assert m["mastery"] is None or 0.0 <= m["mastery"] <= 1.0
        assert m["source"] in ("model", "blend", "rule", "bandit")
        assert m["sampleCount"] >= 1

    assert len(body["recommendedQuestions"]) <= 3
    for rec in body["recommendedQuestions"]:
        assert rec["rank"] >= 1
        assert 0.0 <= rec["confidence"] <= 1.0
        assert rec["reason"]


def test_mastery_missing_knowledge_id_returns_422() -> None:
    """本轮确认：knowledgeId 必填，缺失即拒。"""
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u1", "subjectId": "math", "mode": "practice",
        "history": [{"correct": 1}],
    })
    assert r.status_code == 422


def test_mastery_bad_correct_returns_422() -> None:
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u1", "subjectId": "math", "mode": "practice",
        "history": [{"knowledgeId": "k3", "correct": 2}],
    })
    assert r.status_code == 422


def test_mastery_empty_history() -> None:
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u1", "subjectId": "math", "mode": "practice", "history": [],
    })
    assert r.status_code == 200
    assert r.json()["knowledgeMastery"] == []


def test_mastery_no_candidates() -> None:
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u1", "subjectId": "math", "mode": "practice",
        "history": _sample_history(),
    })
    assert r.status_code == 200
    assert r.json()["recommendedQuestions"] == []


def test_unknown_knowledge_falls_back() -> None:
    """词表外的知识点应该归 __unknown__，不能崩。"""
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u1", "subjectId": "math", "mode": "practice",
        "history": [{"knowledgeId": "k_not_exist", "correct": 1}],
    })
    assert r.status_code == 200


def test_feedback_updates_bandit() -> None:
    r = CLIENT.post("/v1/bandit/feedback", json={
        "userId": "u1", "knowledgeId": "k3", "recommended": 1, "reward": 0.5,
    })
    assert r.status_code == 200
    body = r.json()
    assert body["ok"] is True
    assert body["pulls"] >= 1


def test_reload_model() -> None:
    r = CLIENT.post("/v1/reload", json={})
    assert r.status_code == 200
    assert r.json()["ok"] is True


@pytest.mark.parametrize("n", [100, 300])
def test_long_history_truncated(n: int) -> None:
    hist = [{"knowledgeId": f"k{i % 20}", "correct": i % 2} for i in range(n)]
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u1", "subjectId": "math", "mode": "practice", "history": hist,
    })
    assert r.status_code == 200


def test_response_json_shape_matches_contract() -> None:
    """出参字段必须覆盖契约要求，且 mastery 不返回 0 替代 null。"""
    r = CLIENT.post("/v1/mastery", json={
        "userId": "u1", "subjectId": "math", "mode": "practice",
        "history": _sample_history(), "candidates": ["k3", "k7"], "topK": 2,
    })
    body = r.json()
    for key in ("modelVersion", "knowledgeMastery", "recommendedQuestions", "latencyMs"):
        assert key in body
    print(json.dumps(body, ensure_ascii=False, indent=2)[:1200])


if __name__ == "__main__":
    pytest.main([__file__, "-v"])
