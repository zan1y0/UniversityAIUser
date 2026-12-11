# -*- coding: utf-8 -*-
"""修复 src 中 k/d 字段错位的条目：把误写在 k 里的难度值移回 d。"""
import json
import sys
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "database/import/practice-2027/src"
DIFF = {"easy", "medium", "hard"}
fixed_total = 0
for path in sorted(SRC.glob("*.json")):
    data = json.loads(path.read_text(encoding="utf-8"))
    fixed = 0
    for it in data["items"]:
        k, d = it.get("k"), it.get("d")
        if k in DIFF and d is None:
            it["k"] = "singleChoice"
            it["d"] = k
            fixed += 1
        elif k in DIFF and d not in DIFF:
            it["d"] = k
            it["k"] = "singleChoice"
            fixed += 1
    if fixed:
        path.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    fixed_total += fixed
    print(f"{path.name}: 修复 {fixed} 条，共 {len(data['items'])} 条")
print("合计修复", fixed_total)
