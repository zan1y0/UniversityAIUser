# -*- coding: utf-8 -*-
"""延迟压测：验证验收阈值 p95 < 150ms（GPU）/ < 400ms（CPU）。

用法:
    python scripts/bench_latency.py --n 200 --warmup 20 --sample samples/sample_request_b_xxx.json
"""
from __future__ import annotations

import argparse
import json
import statistics
import time
from pathlib import Path

from fastapi.testclient import TestClient

import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.main import app  # noqa: E402
from app.predictor import get_predictor  # noqa: E402


def pct(vals: list[float], p: float) -> float:
    if not vals:
        return 0.0
    s = sorted(vals)
    i = min(len(s) - 1, max(0, int(round(p * (len(s) - 1)))))
    return s[i]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--n", type=int, default=200)
    ap.add_argument("--warmup", type=int, default=20)
    ap.add_argument("--sample", default=None)
    args = ap.parse_args()

    root = Path(__file__).resolve().parents[1]
    if args.sample:
        payload = json.loads(Path(args.sample).read_text(encoding="utf-8"))
    else:
        cands = [f"s{i}" for i in range(12)]
        payload = {
            "userId": "bench", "subjectId": "math", "mode": "practice",
            "history": [{"knowledgeId": f"k{i % 30}", "questionId": f"s{i % 30}",
                         "correct": i % 2} for i in range(60)],
            "candidates": [f"k{i}" for i in range(12)],
            "topK": 5,
        }

    client = TestClient(app)
    info = get_predictor().info()
    print(f"[环境] device={info['device']}  modelVersion={info['modelVersion']}")
    print(f"[请求] history={len(payload['history'])} 步  candidates={len(payload['candidates'])} 个")

    for _ in range(args.warmup):
        client.post("/v1/mastery", json=payload)

    lat = []
    for _ in range(args.n):
        t0 = time.perf_counter()
        r = client.post("/v1/mastery", json=payload)
        assert r.status_code == 200, r.text
        lat.append((time.perf_counter() - t0) * 1000)

    lat_sorted = sorted(lat)
    st = {
        "n": len(lat),
        "mean": round(statistics.mean(lat), 2),
        "p50": round(pct(lat_sorted, 0.50), 2),
        "p95": round(pct(lat_sorted, 0.95), 2),
        "p99": round(pct(lat_sorted, 0.99), 2),
        "max": round(max(lat), 2),
        "min": round(min(lat), 2),
    }
    print(f"[延迟] {st}")

    threshold = 150.0 if info["device"] == "cuda" else 400.0
    ok = st["p95"] < threshold
    print(f"[结论] p95={st['p95']}ms  阈值={threshold}ms  → {'PASS' if ok else 'FAIL'}")
    print(f"  注: 服务内部 latencyMs 不含 HTTP 开销，此处包含客户端与序列化开销")

    out = root / "outputs" / "bench_latency.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps({"device": info["device"], **st,
                               "threshold": threshold, "pass": ok}, indent=1), encoding="utf-8")
    print(f"[产物] {out}")


if __name__ == "__main__":
    main()
