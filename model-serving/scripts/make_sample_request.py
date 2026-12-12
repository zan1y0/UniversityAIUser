# -*- coding: utf-8 -*-
"""从轨 B 的真实日志生成一份合法样例请求，供答辩演示与联调自测。

为什么需要它：接口严格要求 knowledgeId，而后端目前还传不出来，
所以真实后端联调要等字段补齐；答辩演示与单测只能靠本地构造的合法请求。

用法:
    python scripts/make_sample_request.py --uid <某真实学生> --n 30 --out ../samples/
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "model-training" / "src"))

import pandas as pd  # noqa: E402

from kt.features import load_events  # noqa: E402


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--track", choices=["a", "b"], default="b")
    ap.add_argument("--uid", default=None)
    ap.add_argument("--n", type=int, default=30)
    ap.add_argument("--topk", type=int, default=5)
    ap.add_argument("--out", default=None)
    args = ap.parse_args()

    df = load_events(args.track)
    if args.uid:
        sub = df[df["uid"] == args.uid]
    else:
        # 选一个作答记录足够长的学生
        counts = df.groupby("uid").size()
        uid = counts[counts >= max(args.n, 20)].index[0]
        sub = df[df["uid"] == uid]
        args.uid = uid

    sub = sub.sort_values("seq").tail(args.n)
    history = []
    for _, r in sub.iterrows():
        history.append({
            "knowledgeId": str(r["knowledge_id"]),
            "questionId": str(r["question_id"]),
            "correct": int(r["correct"]),
        })

    seen = list(dict.fromkeys(h["knowledgeId"] for h in history))
    candidates = seen[: min(len(seen), 12)]

    payload = {
        "userId": f"u_{args.uid}",
        "subjectId": "math",
        "mode": "practice",
        "history": history,
        "candidates": candidates,
        "topK": args.topk,
    }

    root = Path(__file__).resolve().parents[1]
    out = Path(args.out) if args.out else root / "samples"
    out.mkdir(parents=True, exist_ok=True)
    f = out / f"sample_request_{args.track}_{args.uid}.json"
    f.write_text(json.dumps(payload, ensure_ascii=False, indent=1), encoding="utf-8")

    print(f"[样例] {f}")
    print(f"  学生 {args.uid}  历史 {len(history)} 步  知识点 {len(seen)} 个")
    print(f"  候选 {len(candidates)} 个: {candidates[:6]}...")
    print(f"  答对率 {sum(h['correct'] for h in history) / len(history):.3f}")
    print("\n用 curl 自测:")
    print(f'  curl -X POST http://127.0.0.1:8000/v1/mastery '
          f'-H "Content-Type: application/json" --data-binary "@{f}"')


if __name__ == "__main__":
    main()
