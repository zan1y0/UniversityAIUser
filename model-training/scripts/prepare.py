# -*- coding: utf-8 -*-
"""把三轨原始日志清洗成统一事件表（五元组 + 时长/尝试次占位）。

统一 schema:
    uid, seq, ts, question_id, knowledge_id, correct, duration_ms, attempt_no

用法:
    python scripts/prepare.py --track a
    python scripts/prepare.py --track b
    python scripts/prepare.py --track all

输出:
    data/processed/<track>/events.csv.gz
    data/processed/<track>/vocab.json
    data/processed/<track>/stats.json
    data/processed/b/edges.json      (仅轨 B，先修边表)
"""
from __future__ import annotations

import argparse
import collections
import csv
import gzip
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd

ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / "data" / "raw"
PROC = ROOT / "data" / "processed"
UNKNOWN = "__unknown__"

HEADER = ["uid", "seq", "ts", "question_id", "knowledge_id", "correct", "duration_ms", "attempt_no"]


def _fmt_knowledge(skill_id, skill_name) -> str:
    if pd.notna(skill_id):
        return f"k{int(skill_id)}"
    if isinstance(skill_name, str) and skill_name.strip():
        return "k:" + skill_name.strip().replace(" ", "_")
    return UNKNOWN


def _summarize(uid_count: int, rows: int, kids: set, positives: int, lens: list[int]) -> dict:
    lens_sorted = sorted(lens)
    n = len(lens_sorted)
    return {
        "rows": rows,
        "students": uid_count,
        "knowledge_count": len(kids),
        "positive_rate": round(positives / rows, 4) if rows else 0.0,
        "seq_len_min": lens_sorted[0] if n else 0,
        "seq_len_median": lens_sorted[n // 2] if n else 0,
        "seq_len_max": lens_sorted[-1] if n else 0,
        "unknown_knowledge_rate": None,
    }


def prepare_a(out_dir: Path) -> dict:
    path = RAW / "skill_builder_data_corrected.csv"
    if not path.exists():
        raise FileNotFoundError(path)

    cols = ["order_id", "user_id", "problem_id", "skill_id", "skill_name",
            "correct", "attempt_count", "ms_first_response"]
    df = pd.read_csv(path, encoding="latin-1", low_memory=False, usecols=cols)
    raw_rows = len(df)

    df = df.dropna(subset=["correct", "user_id", "problem_id"]).copy()
    df["correct"] = df["correct"].astype(int)

    # ASSIST09 同一作答（user_id + order_id）可能因题目挂多个知识点被记成多行，
    # 会导致同一题连续重复、指标虚高。去重保留「带知识点」的首条。
    pre_dedup = len(df)
    df["_has_skill"] = df["skill_id"].notna().astype(int)
    df = (
        df.sort_values(
            ["user_id", "order_id", "_has_skill", "skill_id"],
            ascending=[True, True, False, True],
            kind="mergesort",
        )
        .drop_duplicates(subset=["user_id", "order_id"], keep="first")
        .drop(columns=["_has_skill"])
        .reset_index(drop=True)
    )
    dedup_dropped = pre_dedup - len(df)

    df = df.sort_values(["user_id", "order_id"], kind="mergesort").reset_index(drop=True)

    df["uid"] = df["user_id"].astype("int64").astype(str)
    df["question_id"] = "q" + df["problem_id"].astype("int64").astype(str)
    df["knowledge_id"] = [_fmt_knowledge(s, n) for s, n in zip(df["skill_id"], df["skill_name"])]
    df["ts"] = df["order_id"].astype("int64")
    df["seq"] = df.groupby("user_id", sort=False).cumcount()
    df["duration_ms"] = df["ms_first_response"].fillna(0).astype("int64")
    df["attempt_no"] = df["attempt_count"].fillna(1).astype("int64")

    out_dir.mkdir(parents=True, exist_ok=True)
    events_path = out_dir / "events.csv.gz"
    with gzip.open(events_path, "wt", encoding="utf-8", newline="") as fh:
        writer = csv.writer(fh)
        writer.writerow(HEADER)
        writer.writerows(df[HEADER].itertuples(index=False, name=None))

    kids = set(df["knowledge_id"].unique())
    questions = sorted(df["question_id"].unique())
    vocab = {
        "knowledge": {k: i for i, k in enumerate(sorted(kids))},
        "question": {q: i for i, q in enumerate(questions)},
        "unknown_knowledge": UNKNOWN,
    }
    json.dump(vocab, open(out_dir / "vocab.json", "w", encoding="utf-8"), ensure_ascii=False)

    lens = df.groupby("uid", sort=False).size().tolist()
    stats = _summarize(
        uid_count=df["uid"].nunique(),
        rows=len(df),
        kids=kids,
        positives=int(df["correct"].sum()),
        lens=lens,
    )
    stats.update({
        "track": "a",
        "source": path.name,
        "raw_rows": raw_rows,
        "dropped_rows": raw_rows - len(df) - dedup_dropped,
        "dedup_dropped_rows": dedup_dropped,
        "dedup_note": "同一 (user_id, order_id) 因多知识点挂载重复记录，已去重保留带知识点的首条",
        "unknown_knowledge_rate": round(float((df["knowledge_id"] == UNKNOWN).mean()), 4),
        "has_real_timestamp": False,
        "timestamp_field": "order_id（学生内作答顺序号，非真实时间）",
        "has_question_id": True,
        "has_duration": True,
        "has_attempt_no": True,
    })
    json.dump(stats, open(out_dir / "stats.json", "w", encoding="utf-8"), ensure_ascii=False, indent=2)
    return stats


def prepare_b(out_dir: Path) -> dict:
    out_dir.mkdir(parents=True, exist_ok=True)
    events_path = out_dir / "events.csv.gz"

    kids: set[str] = set()
    questions: set[str] = set()
    positives = 0
    rows = 0
    uid_count = 0
    lens: list[int] = []

    with gzip.open(events_path, "wt", encoding="utf-8", newline="") as fh:
        writer = csv.writer(fh)
        writer.writerow(HEADER)
        for split in ["train.json", "test.json"]:
            src = RAW / split
            if not src.exists():
                raise FileNotFoundError(src)
            split_tag = "tr" if split.startswith("train") else "te"
            with open(src, encoding="utf-8") as fin:
                for line_no, line in enumerate(fin):
                    seq = json.loads(line)
                    uid = f"{split_tag}{line_no}"
                    uid_count += 1
                    lens.append(len(seq))
                    attempt = collections.Counter()
                    for step, item in enumerate(seq):
                        skill, correct = item[0], item[1]
                        attempt[skill] += 1
                        qid = f"s{skill}"
                        kid = f"k{skill}"
                        kids.add(kid)
                        questions.add(qid)
                        positives += int(correct)
                        rows += 1
                        writer.writerow([uid, step, step, qid, kid, int(correct), 0, attempt[skill]])

    vocab = {
        "knowledge": {k: i for i, k in enumerate(sorted(kids, key=lambda s: int(s[1:])) )},
        "question": {q: i for i, q in enumerate(sorted(questions, key=lambda s: int(s[1:])) )},
        "unknown_knowledge": UNKNOWN,
    }
    json.dump(vocab, open(out_dir / "vocab.json", "w", encoding="utf-8"), ensure_ascii=False)

    edges_src = RAW / "prerequisite.json"
    edge_count = 0
    if edges_src.exists():
        raw_edges = json.load(open(edges_src, encoding="utf-8"))
        edges = [{"child": f"k{e[0]}", "parent": f"k{e[1]}"} for e in raw_edges]
        json.dump(edges, open(out_dir / "edges.json", "w", encoding="utf-8"), ensure_ascii=False, indent=2)
        edge_count = len(edges)

    stats = _summarize(uid_count=uid_count, rows=rows, kids=kids, positives=positives, lens=lens)
    stats.update({
        "track": "b",
        "source": "train.json + test.json",
        "edge_count": edge_count,
        "has_real_timestamp": False,
        "timestamp_field": "序列内步序（数据集已按时间排好）",
        "has_question_id": False,
        "question_id_note": "原始数据无题目 id，以技能 id 占位（s<skill>），题目级特征不可用",
        "has_duration": False,
        "has_attempt_no": True,
    })
    json.dump(stats, open(out_dir / "stats.json", "w", encoding="utf-8"), ensure_ascii=False, indent=2)
    return stats


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--track", choices=["a", "b", "c", "all"], default="all")
    args = parser.parse_args()

    targets = ["a", "b"] if args.track == "all" else [args.track]
    for t in targets:
        if t == "c":
            print("轨 C 由 scripts/simulate.py 生成，不需要 prepare。")
            continue
        out_dir = PROC / t
        stats = prepare_a(out_dir) if t == "a" else prepare_b(out_dir)
        print(f"[轨 {t.upper()}] {json.dumps(stats, ensure_ascii=False, indent=2)}")
        print(f"     → {out_dir / 'events.csv.gz'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
