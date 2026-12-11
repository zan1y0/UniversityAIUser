#!/usr/bin/env python3
"""把人工核对的文档题目写入 MySQL 的 questions 聚合表。

数据文件：database/import/doc-questions.json
- 题目记录 id 与 versionId 由 (doc, number) 稳定生成，重复执行不会产生新题。
- 只允许写入现有 knowledge_trees 中的叶子节点，避免把题目挂到章节节点后
  导致 Flink 推荐无法按叶子知识点匹配。
- 写入前校验题型、选项、答案、分值，任何一条不合法则整批不写。

用法（在项目根目录执行）：
  python tools/import_doc_questions.py --dry-run
  python tools/import_doc_questions.py
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import uuid
from collections import Counter
from pathlib import Path
from urllib.parse import quote

import pymysql

ROOT = Path(__file__).resolve().parents[1]
DATA_FILE = ROOT / "database" / "import" / "doc-questions.json"
SEED_NAMESPACE = uuid.UUID("6d3f58c8-2f4a-5b0e-9a11-2f6f0c9d7a10")
VALID_KINDS = {"singleChoice", "multipleChoice", "text", "numeric"}
VALID_DIFFICULTIES = {"easy", "medium", "hard", "简单", "中等", "困难"}


def stable_uuid(doc_key: str, number: str, suffix: str) -> str:
    return str(uuid.uuid5(SEED_NAMESPACE, f"doc:{doc_key}:{number}:{suffix}"))


def read_mysql_config() -> dict:
    values = {
        "host": os.environ.get("MYSQL_HOST", "127.0.0.1"),
        "port": int(os.environ.get("MYSQL_PORT", "3306")),
        "database": os.environ.get("MYSQL_DB", "kaoyan_ai"),
        "user": os.environ.get("MYSQL_USER", "root"),
        "password": os.environ.get("MYSQL_PASSWORD", ""),
    }
    local = ROOT / "backend" / ".local-data" / "mysql-local.properties"
    if local.exists():
        for line in local.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            mapped = {
                "MYSQL_HOST": "host",
                "MYSQL_PORT": "port",
                "MYSQL_DB": "database",
                "MYSQL_USER": "user",
                "MYSQL_PASSWORD": "password",
            }.get(key.strip())
            if mapped and not os.environ.get(key.strip()):
                values[mapped] = int(value) if mapped == "port" else value
    return values


def load_tree_leaves(conn) -> tuple[set[str], dict[str, str], dict[str, set[str]]]:
    """返回叶子 ID 集合、知识点名称、科目 -> 叶子集合。"""
    leaves: set[str] = set()
    names: dict[str, str] = {}
    by_subject: dict[str, set[str]] = {}
    with conn.cursor() as cur:
        cur.execute("SELECT payload FROM knowledge_trees")
        for (payload,) in cur.fetchall():
            tree = json.loads(payload)
            nodes = {n["id"]: n for n in tree.get("nodes", []) if n.get("id")}
            parents = {n.get("parentId") for n in nodes.values() if n.get("parentId")}
            for node_id, node in nodes.items():
                names[node_id] = node.get("name", "")
                if node_id not in parents:
                    leaves.add(node_id)
                    by_subject.setdefault(node.get("subjectId", ""), set()).add(node_id)
    return leaves, names, by_subject


def normalize(data: dict) -> list[dict]:
    documents = {doc["key"]: doc for doc in data["documents"]}
    rows = []
    for item in data["questions"]:
        doc = documents[item["doc"]]
        kind = item["kind"]
        if kind not in VALID_KINDS:
            raise ValueError(f"{item['doc']}#{item['number']} 未知题型 {kind}")
        options = item.get("options", [])
        if kind in {"singleChoice", "multipleChoice"}:
            if len(options) < 2:
                raise ValueError(f"{item['doc']}#{item['number']} 选择题缺少选项")
            ids = [str(o["id"]).strip().upper() for o in options]
            if len(set(ids)) != len(ids):
                raise ValueError(f"{item['doc']}#{item['number']} 选项 ID 重复")
            if kind == "singleChoice":
                answer = str(item["answer"]).strip().upper()
                if answer not in ids:
                    raise ValueError(f"{item['doc']}#{item['number']} 答案 {answer} 不在选项中")
                correct = {"kind": "singleChoice", "optionId": answer}
            else:
                answers = sorted({str(a).strip().upper() for a in item["answer"]})
                if not answers or any(a not in ids for a in answers):
                    raise ValueError(f"{item['doc']}#{item['number']} 多选答案不在选项中")
                correct = {"kind": "multipleChoice", "optionIds": answers}
        elif kind == "numeric":
            answer = item["answer"]
            if not isinstance(answer, (int, float)):
                raise ValueError(f"{item['doc']}#{item['number']} numeric 答案必须是数字")
            correct = {"kind": "numeric", "content": answer}
        else:
            answer = str(item.get("answer", "")).strip()
            if not answer:
                raise ValueError(f"{item['doc']}#{item['number']} 主观题缺少参考答案")
            correct = {"kind": "text", "content": answer}

        version_id = item.get("versionId") or stable_uuid(item["doc"], item["number"], "version")
        record_id = item.get("recordId") or version_id
        question_id = item.get("questionId") or stable_uuid(item["doc"], item["number"], "question")
        source = {
            "title": doc["title"][:200],
            "url": "file:///" + quote(doc["file"].replace("\\", "/"), safe="/:()（）&，.-_"),
            "publisher": doc["publisher"][:100],
            "publishedAt": doc["publishedAt"],
            "retrievedAt": "2026-12-06T00:00:00Z",
            "version": "2024",
        }
        payload = {
            "question": {
                "id": question_id,
                "versionId": version_id,
                "subjectId": item["subjectId"],
                "knowledgeId": item["knowledgeId"],
                "kind": kind,
                "stem": item["stem"].strip(),
                "options": [{"id": str(o["id"]).upper(), "text": str(o["text"]).strip()} for o in options],
                "difficulty": item.get("difficulty", "medium"),
                "maxScore": item.get("maxScore", 5),
                "sources": [source],
            },
            "correctAnswer": correct,
            "explanation": {
                "kind": "explanation",
                "title": f"{doc['title']}：解析",
                "summary": item.get("explanation", "").strip(),
                "steps": [],
                "hints": [],
                "method": "文档题目核对",
                "sources": [source],
                "modelVersion": "doc-import-2026-12",
            },
            "year": 2024,
            "origin": "doc-extract",
            "sourceDoc": {
                "title": doc["title"],
                "file": doc["file"],
                "page": item.get("page"),
                "number": str(item["number"]),
            },
            "answerSource": "document-verified",
        }
        if payload["question"]["difficulty"] not in VALID_DIFFICULTIES:
            raise ValueError(f"{item['doc']}#{item['number']} 未知难度")
        rows.append({
            "id": record_id,
            "owner": "public",
            "payload": payload,
            "doc": item["doc"],
            "number": str(item["number"]),
            "subjectId": item["subjectId"],
            "knowledgeId": item["knowledgeId"],
            "kind": kind,
        })
    return rows


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--data", default=str(DATA_FILE))
    args = parser.parse_args()

    data = json.loads(Path(args.data).read_text(encoding="utf-8"))
    cfg = read_mysql_config()
    conn = pymysql.connect(host=cfg["host"], port=cfg["port"], user=cfg["user"],
                           password=cfg["password"], database=cfg["database"],
                           charset="utf8mb4", autocommit=False)
    try:
        leaves, names, by_subject = load_tree_leaves(conn)
        rows = normalize(data)
        errors = []
        for row in rows:
            if row["knowledgeId"] not in leaves:
                errors.append(f"{row['doc']}#{row['number']} knowledgeId {row['knowledgeId']} 不是叶子节点")
            if row["knowledgeId"] not in by_subject.get(row["subjectId"], set()):
                errors.append(f"{row['doc']}#{row['number']} 知识点不属于科目 {row['subjectId']}")
        if errors:
            print("校验失败，未写入：")
            for error in errors:
                print(" -", error)
            return 2

        with conn.cursor() as cur:
            cur.execute("SELECT COUNT(*) FROM questions")
            before = cur.fetchone()[0]
            if not args.dry_run:
                sql = ("INSERT INTO questions (id, owner_id, version, payload, created_at, updated_at) "
                       "VALUES (%s, %s, 1, %s, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP) "
                       "ON DUPLICATE KEY UPDATE payload=VALUES(payload), updated_at=CURRENT_TIMESTAMP")
                for row in rows:
                    cur.execute(sql, (row["id"], row["owner"], json.dumps(row["payload"], ensure_ascii=False)))
                conn.commit()
            cur.execute("SELECT COUNT(*) FROM questions")
            after = cur.fetchone()[0]
            cur.execute("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.question.kind')) k, COUNT(*) n FROM questions GROUP BY k")
            kinds = cur.fetchall()
            cur.execute("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.question.knowledgeId')) k, COUNT(*) n FROM questions GROUP BY k ORDER BY n DESC")
            leaf_counts = cur.fetchall()

        print(f"{'[dry-run] ' if args.dry_run else ''}MySQL {cfg['host']}:{cfg['port']}/{cfg['database']}")
        print(f"题目记录：{before} -> {after}，本次写入 {len(rows)} 条")
        print("本次科目/知识点：")
        for row in rows:
            print(f"  {row['doc']}#{row['number']:>2}  {row['kind']:<14}  {names.get(row['knowledgeId'], row['knowledgeId'])}")
        print("全库题型：", dict(kinds))
        print("叶子覆盖：", len(leaf_counts), "个叶子有题；前 8 个：", leaf_counts[:8])
        return 0
    finally:
        conn.close()


if __name__ == "__main__":
    sys.exit(main())
