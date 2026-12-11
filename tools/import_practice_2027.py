#!/usr/bin/env python3
"""把 2027 考研练习题集（621 题）写入 MySQL 的 questions 聚合表。

数据源：database/import/practice-2027/questions.json
对应文档：C:\\Users\\jack\\Desktop\\2027考研练习题集（含答案解析）.docx

特点：
- 621 题全部经过题型、选项、答案、叶子知识点、科目一致性校验；
- 记录 ID 由题目自身的稳定 _qid 生成，重复执行不会新增题目；
- 同一章节内题号会重置，不能用 (doc, number) 作为唯一键；
- 使用 year=2027、origin=platform-authored，与题库中 2024 年真题区分；
- 题目、参考答案、解析、难度、来源一次写入 payload。

用法（项目根目录）：
  python tools/import_practice_2027.py --dry-run
  python tools/import_practice_2027.py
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
DATA_FILE = ROOT / "database" / "import" / "practice-2027" / "questions.json"
SOURCE_DOCX = r"C:\Users\jack\Desktop\2027考研练习题集（含答案解析）.docx"
NAMESPACE = uuid.UUID("20270701-2027-4a27-9a27-202707010001")
VALID_KINDS = {"singleChoice", "multipleChoice", "text", "numeric"}
VALID_DIFFICULTIES = {"easy", "medium", "hard"}


def stable_uuid(doc: str, number: str, suffix: str) -> str:
    return str(uuid.uuid5(NAMESPACE, f"practice-2027:{doc}:{number}:{suffix}"))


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
    # 题目中的 doc 使用 practice-2027-* 前缀，文档清单的 key 是 math/english/...，
    # 同时注册两种键，兼容手写数据和生成器输出。
    documents.update({f"practice-2027-{key}": doc for key, doc in list(documents.items())})
    rows: list[dict] = []
    seen_stems: dict[str, str] = {}
    seen_question_ids: set[str] = set()
    for item in data["questions"]:
        doc = documents[item["doc"]]
        number = str(item["number"])
        kind = item["kind"]
        if kind not in VALID_KINDS:
            raise ValueError(f"{item['doc']}#{number} 未知题型 {kind}")
        stem = item["stem"].strip()
        if not stem:
            raise ValueError(f"{item['doc']}#{number} 题干为空")
        if stem in seen_stems:
            raise ValueError(f"{item['doc']}#{number} 题干与 {seen_stems[stem]} 重复")
        seen_stems[stem] = f"{item['doc']}#{number}"

        options = item.get("options", [])
        ids = [str(o["id"]).strip().upper() for o in options]
        if kind in {"singleChoice", "multipleChoice"}:
            if len(ids) < 2 or len(set(ids)) != len(ids):
                raise ValueError(f"{item['doc']}#{number} 选项非法")
            if kind == "singleChoice":
                answer = str(item["answer"]).strip().upper()
                if answer not in ids:
                    raise ValueError(f"{item['doc']}#{number} 答案 {answer} 不在选项中")
                correct = {"kind": "singleChoice", "optionId": answer}
            else:
                answers = sorted({str(a).strip().upper() for a in item["answer"]})
                if not answers or any(a not in ids for a in answers):
                    raise ValueError(f"{item['doc']}#{number} 多选答案不在选项中")
                correct = {"kind": "multipleChoice", "optionIds": answers}
        elif kind == "numeric":
            if not isinstance(item["answer"], (int, float)):
                raise ValueError(f"{item['doc']}#{number} numeric 答案必须是数字")
            correct = {"kind": "numeric", "content": item["answer"]}
        else:
            answer = str(item.get("answer", "")).strip()
            if not answer:
                raise ValueError(f"{item['doc']}#{number} 主观题缺少参考答案")
            correct = {"kind": "text", "content": answer}

        difficulty = item.get("difficulty", "medium")
        if difficulty not in VALID_DIFFICULTIES:
            raise ValueError(f"{item['doc']}#{number} 未知难度 {difficulty}")

        question_id = str(item.get("_qid") or stable_uuid(item["doc"], f"{number}:{item['knowledgeId']}", "question"))
        version_id = stable_uuid(item["doc"], question_id, "version")
        record_id = version_id
        if question_id in seen_question_ids:
            raise ValueError(f"{item['doc']}#{number} questionId 重复")
        seen_question_ids.add(question_id)

        source = {
            "title": doc["title"][:200],
            "url": "file:///" + quote(SOURCE_DOCX.replace("\\", "/"), safe="/:()（）&，.-_"),
            "publisher": doc.get("publisher", "")[:100],
            "publishedAt": doc.get("publishedAt", "2026-12-07T00:00:00Z"),
            "retrievedAt": "2026-12-07T00:00:00Z",
            "version": "2027",
        }
        payload = {
            "question": {
                "id": question_id,
                "versionId": version_id,
                "subjectId": item["subjectId"],
                "knowledgeId": item["knowledgeId"],
                "knowledgeVersion": 1,
                "kind": kind,
                "stem": stem,
                "options": [{"id": str(o["id"]).upper(), "text": str(o["text"]).strip()} for o in options],
                "difficulty": difficulty,
                "maxScore": item.get("maxScore", 2),
                "sources": [source],
            },
            "correctAnswer": correct,
            "explanation": {
                "kind": "explanation",
                "title": f"{doc['title']}：解析",
                "summary": item.get("explanation", "").strip(),
                "steps": [],
                "hints": [],
                "method": "2027 练习题集配套解析",
                "sources": [source],
                "modelVersion": "practice-2027",
            },
            "year": 2027,
            "origin": "platform-authored",
            "batch": "practice-2027",
            "sourceDoc": {
                "title": "2027考研练习题集（含答案解析）.docx",
                "file": SOURCE_DOCX,
                "number": number,
            },
            "answerSource": "platform-authored",
        }
        rows.append({
            "id": record_id,
            "owner": "public",
            "payload": payload,
            "doc": item["doc"],
            "number": number,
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
    rows = normalize(data)
    if len(rows) != 621:
        raise SystemExit(f"题目数量异常：期望 621，实际 {len(rows)}")
    if len({row["id"] for row in rows}) != len(rows):
        raise SystemExit("稳定记录 ID 重复：题目编号在多个章节内复用，需确保生成键唯一")

    cfg = read_mysql_config()
    conn = pymysql.connect(host=cfg["host"], port=cfg["port"], user=cfg["user"],
                           password=cfg["password"], database=cfg["database"],
                           charset="utf8mb4", autocommit=False)
    try:
        leaves, names, by_subject = load_tree_leaves(conn)
        errors = []
        for row in rows:
            if row["knowledgeId"] not in leaves:
                errors.append(f"{row['doc']}#{row['number']} knowledgeId 不是叶子节点")
            if row["knowledgeId"] not in by_subject.get(row["subjectId"], set()):
                errors.append(f"{row['doc']}#{row['number']} 知识点不属于科目")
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
            kinds = dict(cur.fetchall())
            cur.execute("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.question.knowledgeId')) k, COUNT(*) n FROM questions GROUP BY k ORDER BY n DESC")
            leaf_counts = cur.fetchall()

        print(f"{'[dry-run] ' if args.dry_run else ''}MySQL {cfg['host']}:{cfg['port']}/{cfg['database']}")
        print(f"题目记录：{before} -> {after}，本次处理 {len(rows)} 条")
        print("本次科目/题型：", dict(Counter((r['subjectId'], r['kind']) for r in rows)))
        print("覆盖叶子：", len(leaf_counts))
        print("全库题型：", kinds)
        print("本次前 5 题：")
        for row in rows[:5]:
            print(f"  {row['doc']}#{row['number']}  {row['kind']}  {row['payload']['question']['difficulty']}  {names.get(row['knowledgeId'], row['knowledgeId'])}")
        return 0
    finally:
        conn.close()


if __name__ == "__main__":
    sys.exit(main())
