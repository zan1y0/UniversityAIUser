# -*- coding: utf-8 -*-
"""生成幂函数知识点的题目 INSERT 语句，写入 .local-data/seed_power_questions.sql。

只做本地演示数据补齐：知识点 40000000-...-000005（幂函数）原本没有任何题目，
导致练习会话 422、掌握度只能覆盖单个知识点。这里补三道单选题。
"""
import json
import pathlib

KID = "40000000-0000-4000-8000-000000000005"
SUBJECT = "30000000-0000-4000-8000-000000000001"

QUESTIONS = [
    {
        "qid": "50000000-0000-4000-8000-000000000051",
        "vid": "51000000-0000-4000-8000-000000000051",
        "stem": "【本地练习样例】幂函数 f(x)=x³ 的导数是？",
        "options": [("A", "3x²"), ("B", "x³"), ("C", "3x"), ("D", "2x³")],
        "answer": "A",
        "title": "幂函数求导：样例讲解",
        "summary": "幂函数求导法则：f(x)=xⁿ 时 f'(x)=n·xⁿ⁻¹，n=3 得 f'(x)=3x²。",
        "steps": ["确认函数是幂函数形式 xⁿ，本题 n=3。", "套用法则，指数前置、指数减一，得 3x²。"],
        "hints": ["把指数 3 提到前面，指数本身减 1。"],
        "method": "幂函数求导法则",
    },
    {
        "qid": "50000000-0000-4000-8000-000000000052",
        "vid": "51000000-0000-4000-8000-000000000052",
        "stem": "【本地练习样例】幂函数 f(x)=x⁴ 在 x=2 处的导数值是？",
        "options": [("A", "8"), ("B", "16"), ("C", "32"), ("D", "64")],
        "answer": "C",
        "title": "幂函数求导取值：样例讲解",
        "summary": "先求导得 f'(x)=4x³，再代入 x=2 得 4×8=32。",
        "steps": ["按幂函数法则求导：f'(x)=4x³。", "代入 x=2：4×2³=32。"],
        "hints": ["先求导函数，再代具体数值。"],
        "method": "幂函数求导 + 代入求值",
    },
    {
        "qid": "50000000-0000-4000-8000-000000000053",
        "vid": "51000000-0000-4000-8000-000000000053",
        "stem": "【本地练习样例】函数 y=x^(1/2) 的定义域是？",
        "options": [("A", "全体实数"), ("B", "x≥0"), ("C", "x>0"), ("D", "x≤0")],
        "answer": "B",
        "title": "分数指数幂定义域：样例讲解",
        "summary": "x^(1/2)=√x，偶次根号下要求被开方数非负，故定义域为 x≥0。",
        "steps": ["把分数指数改写为根式：x^(1/2)=√x。", "偶次根式要求被开方数 ≥ 0，故 x≥0。"],
        "hints": ["分数指数先化成根号再看限制。"],
        "method": "根式有意义条件",
    },
]


def sql_literal(obj) -> str:
    text = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    return "'" + text.replace("'", "''") + "'"


lines = []
for item in QUESTIONS:
    payload = {
        "question": {
            "id": item["qid"],
            "versionId": item["vid"],
            "subjectId": SUBJECT,
            "knowledgeId": KID,
            "knowledgeVersion": 1,
            "kind": "singleChoice",
            "stem": item["stem"],
            "options": [{"id": oid, "text": text} for oid, text in item["options"]],
            "difficulty": "medium",
            "maxScore": 5,
            "sources": [],
        },
        "correctAnswer": {"kind": "singleChoice", "optionId": item["answer"]},
        "explanation": {
            "kind": "explanation",
            "title": item["title"],
            "summary": item["summary"],
            "steps": item["steps"],
            "hints": item["hints"],
            "method": item["method"],
            "sources": [],
            "modelVersion": "authored-local-v1",
        },
        "year": 2026,
    }
    lines.append(
        "MERGE INTO questions (id, owner_id, version, payload, created_at, updated_at) KEY(id) "
        f"VALUES ('{item['vid']}', 'public', 1, {sql_literal(payload)}, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP);"
    )

out = pathlib.Path(".local-data/seed_power_questions.sql")
out.write_text("\n".join(lines) + "\n", encoding="utf-8")
print(f"已生成 {out}，共 {len(lines)} 条 INSERT")
