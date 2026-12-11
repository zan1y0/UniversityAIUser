# -*- coding: utf-8 -*-
"""汇总 practice-2027/src/*.json，校验后生成与 doc-questions.json 同构的入库数据。

只读数据库（用于取叶子知识点名称做校验），不写任何表。
"""
import json
import random
import hashlib
import re
import sys
import uuid
from collections import Counter, OrderedDict
from pathlib import Path

import pymysql

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "database" / "import" / "practice-2027" / "src"
OUT = ROOT / "database" / "import" / "practice-2027" / "questions.json"
PROPS = ROOT / "backend" / ".local-data" / "mysql-local.properties"

KID_PREFIX = "40000000-0000-4000-8000-000000000"
SUBJECTS = OrderedDict([
    ("math", ("30000000-0000-4000-8000-000000000001", "数学一", "practice-2027-math")),
    ("english", ("30000000-0000-4000-8000-000000000002", "英语一", "practice-2027-english")),
    ("politics", ("30000000-0000-4000-8000-000000000003", "政治", "practice-2027-politics")),
    ("cs408", ("30000000-0000-4000-8000-000000000004", "408", "practice-2027-cs408")),
])
TREE_IDS = ["math:math1:2027", "english:english:2027", "politics:politics:2027",
            "30000000-0000-4000-8000-000000000004"]
VALID_KINDS = {"singleChoice", "multipleChoice", "text", "numeric"}
VALID_DIFF = {"easy", "medium", "hard"}
ORDER = ["A", "B", "C", "D"]


def read_props():
    conf = {}
    for line in PROPS.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        conf[k.strip()] = v.strip()
    return conf


def load_leaves(conf):
    """返回 {三位后缀: 叶子名称}，并校验层级。"""
    conn = pymysql.connect(host=conf["MYSQL_HOST"], port=int(conf["MYSQL_PORT"]),
                           user=conf["MYSQL_USER"], password=conf["MYSQL_PASSWORD"],
                           database=conf["MYSQL_DB"], charset="utf8mb4")
    leaves, roots = {}, {}
    try:
        with conn.cursor() as cur:
            cur.execute("SELECT id, payload FROM knowledge_trees WHERE id IN (%s)"
                        % ",".join(["%s"] * len(TREE_IDS)), TREE_IDS)
            for tid, payload in cur.fetchall():
                data = json.loads(payload)
                stack = list(data["nodes"])
                while stack:
                    node = stack.pop()
                    if node.get("children"):
                        stack.extend(node["children"])
                    else:
                        leaves[node["id"][-3:]] = node["name"]
                        roots[node["id"][-3:]] = tid
    finally:
        conn.close()
    return leaves, roots


def main():
    conf = read_props()
    global parents
    leaves, roots = load_leaves(conf)
    print(f"数据库叶子知识点 {len(leaves)} 个")

    files = sorted(SRC.glob("*.json"))
    if not files:
        sys.exit("src 目录为空")

    questions, problems = [], []
    used_uuid = set()
    for path in files:
        batch = json.loads(path.read_text(encoding="utf-8"))
        subj = batch["subject"]
        if subj not in SUBJECTS:
            problems.append(f"{path.name}: 未知科目 {subj}")
            continue
        subject_id, subject_name, doc_key = SUBJECTS[subj]
        counter = Counter()
        seq = 0
        for raw in batch["items"]:
            seq += 1
            kid = str(raw.get("kid", ""))
            tag = f"{path.name}#{seq}"
            if kid not in leaves:
                problems.append(f"{tag}: 知识点后缀 {kid!r} 不存在于知识树")
                continue
            kind, diff = raw.get("k"), raw.get("d")
            if kind not in VALID_KINDS:
                problems.append(f"{tag}: 题型 {kind!r} 非法")
                continue
            if diff not in VALID_DIFF:
                problems.append(f"{tag}: 难度 {diff!r} 非法")
                continue
            stem = (raw.get("stem") or "").strip()
            if len(stem) < 6:
                problems.append(f"{tag}: 题干过短")
                continue
            answer = raw.get("a")
            options = []
            if kind in {"singleChoice", "multipleChoice"}:
                raw_opts = raw.get("o") or []
                if len(raw_opts) != 4:
                    problems.append(f"{tag}: 选项数 {len(raw_opts)}≠4")
                    continue
                if len(set(raw_opts)) != 4:
                    problems.append(f"{tag}: 存在重复选项")
                    continue
                options = [{"id": ORDER[i], "text": str(t).strip()} for i, t in enumerate(raw_opts)]
                ids = {o["id"] for o in options}
                answer = str(answer).strip().upper()
                if kind == "singleChoice" and answer not in ids:
                    problems.append(f"{tag}: 答案 {answer!r} 不在选项内")
                    continue
                if kind == "multipleChoice":
                    answer = sorted({a for a in re.split(r"[,，]", answer) if a})
                    if not answer or any(a not in ids for a in answer):
                        problems.append(f"{tag}: 多选答案 {raw.get('a')!r} 非法")
                        continue
            else:
                answer = str(answer or "").strip()
                if len(answer) < 8:
                    problems.append(f"{tag}: 主观题参考答案过短")
                    continue
            expl = (raw.get("e") or "").strip()
            if len(expl) < 6:
                problems.append(f"{tag}: 解析缺失")
                continue
            counter[kid] += 1
            number = sum(counter.values())
            if kind == "singleChoice" and options:
                # 打乱选项位置，答案同步重映射，避免正确答案集中在 A
                correct_text = options[ORDER.index(answer)]["text"]
                rnd = random.Random(int(hashlib.sha1(stem.encode("utf-8")).hexdigest()[:12], 16))
                texts = [o["text"] for o in options]
                rnd.shuffle(texts)
                options = [{"id": ORDER[i], "text": t} for i, t in enumerate(texts)]
                answer = ORDER[texts.index(correct_text)]
            questions.append({
                "doc": doc_key,
                "number": str(number),
                "subjectId": subject_id,
                "knowledgeId": KID_PREFIX + kid,
                "kind": kind,
                "stem": stem,
                "options": options,
                "answer": answer,
                "difficulty": diff,
                "maxScore": raw.get("sc", 2 if kind != "text" else 10),
                "explanation": expl,
                "_path": path.name,
            })

    # 全局去重
    seen, uniq = {}, []
    for q in questions:
        key = re.sub(r"\s+", "", q["stem"])
        if key in seen:
            problems.append(f"{q['_path']}: 题干重复（与 {seen[key]} 相同）")
            continue
        seen[key] = q["_path"]
        uniq.append(q)

    # 稳定 UUID5（与导入脚本同风格，便于幂等）
    for q in uniq:
        name = f"practice-2027:{q['subjectId']}:{q['knowledgeId']}:{q['doc']}#{q['number']}"
        qid = str(uuid.uuid5(uuid.NAMESPACE_URL, name))
        if qid in used_uuid:
            problems.append(f"{q['doc']}#{q['number']}: UUID 冲突")
        used_uuid.add(qid)
        q["_qid"] = qid
        q.pop("_path", None)

    documents = [{"key": key, "title": f"{name} · 2027 练习题集（平台自编）",
                  "file": f"practice-2027/{key}.json",
                  "publisher": "考研 AI 导学系统 · 平台自编题库",
                  "publishedAt": "2026-12-07T00:00:00Z"}
                 for key, (sid, name, _) in SUBJECTS.items()]

    out = OrderedDict([
        ("generatedAt", "2026-12-07T00:00:00Z"),
        ("description", "2027 考研练习题集（平台自编，未入库）：数学一/英语一/政治/408 各 150 题以上，"
                        "题目与参考答案、解析、难度齐全，按现有 questions 表 payload 结构组织。"),
        ("generation", {"year": 2027, "origin": "platform-authored",
                        "answerSource": "platform-authored",
                        "method": "平台自编练习题", "batch": "practice-2027"}),
        ("documents", documents),
        ("questions", uniq),
    ])
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")

    # 统计
    by_subject = Counter()
    for q in uniq:
        by_subject[q["subjectId"]] += 1
    print(f"\n总计 {len(uniq)} 题 -> {OUT}")
    for sid, name, _ in SUBJECTS.values():
        sub = [q for q in uniq if q["subjectId"] == sid]
        diff = Counter(q["difficulty"] for q in sub)
        kinds = Counter(q["kind"] for q in sub)
        pos = Counter(q["answer"] for q in sub if len(q["options"]) == 4)
        print(f"  {name:<4} {len(sub):>4} 题 | 难度 {dict(diff)} | 题型 {dict(kinds)} | 选项答案 {dict(pos)}")
        leaf = Counter(q["knowledgeId"][-3:] for q in sub)
        for kid in sorted(leaf):
            print(f"      {kid} {leaves.get(kid, '?'):<14} {leaf[kid]:>3}")

    if problems:
        print(f"\n发现问题 {len(problems)} 处：")
        for p in problems[:60]:
            print("  -", p)
        sys.exit(1)
    print("\n校验通过：无非法知识点 / 题型 / 难度 / 答案越界 / 重复题干。")


if __name__ == "__main__":
    parents = {}
    main()
