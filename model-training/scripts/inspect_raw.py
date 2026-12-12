# -*- coding: utf-8 -*-
"""原始数据画像：打印三轨规模、字段、标签分布，供写映射前核对。

用法:
    python scripts/inspect_raw.py
"""
from __future__ import annotations

import collections
import json
import os
import sys
from pathlib import Path

RAW = Path(__file__).resolve().parents[1] / "data" / "raw"


def inspect_assist09() -> None:
    import pandas as pd

    path = RAW / "skill_builder_data_corrected.csv"
    if not path.exists():
        print(f"[缺失] {path}")
        return
    df = pd.read_csv(path, encoding="latin-1", low_memory=False)
    print("=" * 60)
    print("轨 A: ASSIST09")
    print("=" * 60)
    print(f"文件     : {path.name} ({path.stat().st_size / 1024 / 1024:.1f} MB)")
    print(f"行数     : {len(df):,}")
    print(f"学生数   : {df['user_id'].nunique():,}")
    print(f"知识点数 : {df['skill_id'].nunique()} (skill_name {df['skill_name'].nunique()})")
    print(f"题目数   : {df['problem_id'].nunique():,}")
    print("\ncorrect 分布:")
    print(df["correct"].value_counts(dropna=False).to_string())
    print("\n关键字段缺失率:")
    for col in ["correct", "skill_id", "problem_id", "attempt_count", "ms_first_response"]:
        if col in df.columns:
            miss = df[col].isna().mean()
            print(f"  {col:<16} {miss:6.2%}")
    cnt = df.groupby("user_id").size()
    print(f"\n每学生作答数  min/中位/max: {cnt.min()} / {int(cnt.median())} / {cnt.max()}")
    print(f"order_id 全局单调: {df['order_id'].is_monotonic_increasing}  "
          f"(需按 user_id 内 order_id 排序)")


def inspect_junyi() -> None:
    for split in ["train.json", "test.json"]:
        path = RAW / split
        if not path.exists():
            print(f"[缺失] {path}")
            continue
        students = 0
        steps = 0
        skills = set()
        lengths: list[int] = []
        with open(path, encoding="utf-8") as fh:
            for line in fh:
                seq = json.loads(line)
                students += 1
                steps += len(seq)
                lengths.append(len(seq))
                for item in seq:
                    skills.add(item[0])
        lengths.sort()
        print("=" * 60)
        print(f"轨 B: Junyi {split}")
        print("=" * 60)
        print(f"学生数   : {students:,}")
        print(f"总步数   : {steps:,}")
        print(f"技能数   : {len(skills)}")
        print(f"序列长度 min/中位/max: {lengths[0]} / {lengths[len(lengths) // 2]} / {lengths[-1]}")
        print("单条格式 : [skill_id, correct]，无题目 id、无时间戳")

    path = RAW / "prerequisite.json"
    if path.exists():
        edges = json.load(open(path, encoding="utf-8"))
        children = collections.Counter(e[0] for e in edges)
        parents = collections.Counter(e[1] for e in edges)
        print("=" * 60)
        print("轨 B: prerequisite.json（先修边表）")
        print("=" * 60)
        print(f"边数     : {len(edges):,}")
        print(f"子技能数 : {len(children)} （每个技能平均 {len(edges) / len(children):.1f} 个先修）")
        print(f"父技能数 : {len(parents)}")
        print(f"样例     : {edges[:5]}  → [子技能, 前置技能]")


def main() -> int:
    if not RAW.exists():
        print(f"数据目录不存在: {RAW}")
        return 1
    inspect_assist09()
    print()
    inspect_junyi()
    return 0


if __name__ == "__main__":
    sys.exit(main())
