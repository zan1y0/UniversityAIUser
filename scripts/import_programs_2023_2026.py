# -*- coding: utf-8 -*-
"""Import 2023-2026 院校专业数据 (xlsx) into the `programs` JSON-aggregate table.

The table stores one JSON document per row in `payload` with EXACTLY the 12 keys
required by contracts/openapi.yaml#/components/schemas/Program.  No schema change
is made: id / owner_id / version / payload only.

Idempotent: rows are addressed by their natural key
(year, school, majorCode, department, studyMode, examMode).  Rows that already
exist keep their id, snapshotId and any richer metric (official retest line /
official plan), while missing metrics and sources are filled from the workbook.

Usage:
  python scripts/import_programs_2023_2026.py            # full import
  python scripts/import_programs_2023_2026.py --dry-run  # report only
  python scripts/import_programs_2023_2026.py --years 2025 --limit 2000
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time
import uuid
from datetime import datetime, timezone

import openpyxl

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
XLSX = os.path.join(ROOT, "data", "2023_2026", "2023-2026院校专业数据.xlsx")
PROPS = os.path.join(ROOT, "backend", ".local-data", "mysql-local.properties")
MYSQL = r"C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"

NAMESPACE = uuid.UUID("6f1c1a3e-6f4a-4f0e-9f7e-6a1b2c3d4e5f")
RETRIEVED_AT = "2026-11-11T00:00:00Z"
DEFAULT_SOURCE_URL = "https://www.kaoyan.cn/"
SHEETS = ["2023", "2024", "2025", "2026"]

PROGRAM_FIELDS = (
    "id", "schoolName", "programName", "major", "region", "year", "difficulty",
    "scoreLine", "enrollment", "admissionRatio", "sources", "snapshotId",
)
SOURCE_FIELDS = ("title", "url", "publisher", "publishedAt", "retrievedAt", "version")

NAME_RE = re.compile(r"^([0-9]{4}[0-9A-Z]{2})\s+(.+?)\s*·\s*(?:(\d+)\s+)?(.+)$")
DEPT_CODE_RE = re.compile(r"^\s*(\d{2,4})\s+(.+)$")
WS_RE = re.compile(r"\s+")

TIER_TO_DIFFICULTY = {
    "T0": "hard", "T1": "hard", "T2": "medium", "T3": "easy", "T4": "easy",
}
DIFFICULTY_SET = {"easy", "medium", "hard"}


def read_props() -> dict[str, str]:
    props: dict[str, str] = {}
    if not os.path.exists(PROPS):
        return props
    with open(PROPS, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            props[key.strip()] = value.strip()
    for key in ("MYSQL_HOST", "MYSQL_PORT", "MYSQL_DB", "MYSQL_USER", "MYSQL_PASSWORD"):
        env_value = os.environ.get(key)
        if env_value is not None:
            props[key] = env_value
    return props


def clean(value) -> str:
    """Normalise a cell to a single-line trimmed string."""
    if value is None:
        return ""
    if isinstance(value, float) and value.is_integer():
        value = int(value)
    text = WS_RE.sub(" ", str(value)).replace("\x00", "").strip()
    return text


def to_int(value):
    if value is None:
        return None
    if isinstance(value, bool):
        return None
    if isinstance(value, int):
        return value
    if isinstance(value, float):
        return int(value) if value.is_integer() else None
    text = clean(value)
    if re.fullmatch(r"-?\d+", text):
        return int(text)
    return None


def norm_school(value: str) -> str:
    return clean(value).replace(" ", "").lower()


def norm_code(value: str) -> str:
    return clean(value).upper()


def norm_dept(value: str) -> str:
    text = clean(value)
    match = DEPT_CODE_RE.match(text)
    if match:
        text = match.group(2)
    return text.replace(" ", "").lower()


def parse_program_name(program_name: str):
    """Split `085405 软件工程 · 060 中法航空学院` into (code, deptCode, dept)."""
    match = NAME_RE.match(clean(program_name))
    if not match:
        return "", "", norm_dept(program_name)
    return match.group(1).upper(), (match.group(3) or ""), match.group(4)


def identity(year, school, major_code, dept, mode, exam):
    return (
        int(year),
        norm_school(school),
        norm_code(major_code),
        norm_dept(dept),
        clean(mode),
        clean(exam),
    )


def loose_identity(year, school, major_code, dept):
    return (int(year), norm_school(school), norm_code(major_code), norm_dept(dept))


def mysql_args(props: dict[str, str]) -> list[str]:
    return [
        MYSQL,
        "--default-character-set=utf8mb4",
        "--raw",
        "-h", props.get("MYSQL_HOST", "127.0.0.1"),
        "-P", props.get("MYSQL_PORT", "3306"),
        "-u", props.get("MYSQL_USER", "root"),
        props.get("MYSQL_DB", "kaoyan_ai"),
    ]


def mysql_env(props: dict[str, str]) -> dict[str, str]:
    env = dict(os.environ)
    env["MYSQL_PWD"] = props.get("MYSQL_PASSWORD", "")
    return env


def sql_quote(text: str) -> str:
    return "'" + text.replace("\\", "\\\\").replace("'", "''") + "'"


def load_existing(props: dict[str, str]):
    """Return (by_identity, by_loose, ids, payloads)."""
    sql = (
        "SELECT JSON_ARRAY(p.id, p.payload, a.original_payload) FROM programs p "
        "LEFT JOIN program_catalog_archive a ON a.program_id = p.id "
        "WHERE p.owner_id='public'"
    )
    proc = subprocess.run(
        mysql_args(props) + ["-N", "-B", "-e", sql],
        capture_output=True, text=True, encoding="utf-8", env=mysql_env(props),
    )
    if proc.returncode != 0:
        raise SystemExit(f"failed to read existing programs: {proc.stderr}")

    by_identity: dict[tuple, list[str]] = {}
    by_loose: dict[tuple, list[str]] = {}
    ids: set[str] = set()
    payloads: dict[str, dict] = {}
    for line in proc.stdout.split("\n"):
        if not line.strip():
            continue
        pid, payload_text, archive_text = json.loads(line)
        payload = json.loads(payload_text)
        ids.add(pid)
        payloads[pid] = payload
        if isinstance(archive_text, str) and archive_text:
            archive = json.loads(archive_text)
            key = identity(
                payload.get("year"), payload.get("schoolName"),
                archive.get("majorCode", ""), archive.get("department", ""),
                archive.get("studyMode", ""), archive.get("examMode", ""),
            )
            loose = loose_identity(
                payload.get("year"), payload.get("schoolName"),
                archive.get("majorCode", ""), archive.get("department", ""),
            )
        else:
            code, _dept_code, dept = parse_program_name(payload.get("programName", ""))
            key = identity(payload.get("year"), payload.get("schoolName"), code, dept, "", "")
            loose = loose_identity(payload.get("year"), payload.get("schoolName"), code, dept)
        by_identity.setdefault(key, []).append(pid)
        by_loose.setdefault(loose, []).append(pid)
    return by_identity, by_loose, ids, payloads


def build_sources(row: dict, school: str, major: str, year: int) -> list[dict]:
    published_source = clean(row.get("数据来源")) or "掌上考研/中国教育在线"
    publisher = published_source.split("（")[0].strip() or "掌上考研/中国教育在线"
    url = clean(row.get("来源网址"))
    if not re.match(r"^https?://", url):
        url = DEFAULT_SOURCE_URL
    sources = [{
        "title": f"{year} 年 {school} {major} 招生计划与复试分数线",
        "url": url,
        "publisher": publisher[:100],
        "publishedAt": None,
        "retrievedAt": RETRIEVED_AT,
        "version": f"kaoyan-cn-{year}",
    }]
    official = clean(row.get("招生官网"))
    if official and re.match(r"^https?://", official) and official != url:
        sources.append({
            "title": f"{school}研究生招生官网",
            "url": official,
            "publisher": f"{school}研究生招生网"[:100],
            "publishedAt": None,
            "retrievedAt": RETRIEVED_AT,
            "version": "official-site",
        })
    return sources


def merge_sources(existing: list, incoming: list) -> list:
    merged: list[dict] = []
    seen = set()
    for item in list(existing or []) + list(incoming):
        if not isinstance(item, dict):
            continue
        key = (item.get("url"), item.get("version"), item.get("title"))
        if key in seen:
            continue
        seen.add(key)
        merged.append({field: item.get(field) for field in SOURCE_FIELDS})
    return merged[:30]


def make_payload(row: dict, row_id: str, snapshot_id: str):
    school = clean(row["院校名称"])
    major = clean(row["专业名称"])
    major_code = clean(row["专业代码"])
    dept = clean(row["院系所"])
    program_name = f"{major_code} {major} · {dept}" if dept else f"{major_code} {major}"
    tier = clean(row["系统梯度"]).upper()
    difficulty = TIER_TO_DIFFICULTY.get(tier)
    if difficulty is None:
        raise SystemExit(f"unknown 系统梯度 {tier!r} for {school} {major_code}")
    score_line = to_int(row["复试总分线"])
    enrollment = to_int(row["招生计划"])
    year = int(row["招生年份"])
    if score_line is not None and not 0 <= score_line <= 500:
        raise SystemExit(f"scoreLine out of range: {score_line} {school} {major_code}")
    if enrollment is not None and not 0 <= enrollment <= 100000:
        raise SystemExit(f"enrollment out of range: {enrollment} {school} {major_code}")
    payload = {
        "id": row_id,
        "schoolName": school[:100],
        "programName": program_name[:100],
        "major": major[:100],
        "region": clean(row["所在省"])[:100],
        "year": year,
        "difficulty": difficulty,
        "scoreLine": score_line,
        "enrollment": enrollment,
        "admissionRatio": None,
        "sources": build_sources(row, school, major, year),
        "snapshotId": snapshot_id,
    }
    assert tuple(payload.keys()) == PROGRAM_FIELDS, payload.keys()
    return payload


def merge_payload(existing: dict, incoming: dict) -> dict:
    merged = dict(incoming)
    merged["id"] = existing.get("id") or incoming["id"]
    merged["snapshotId"] = existing.get("snapshotId") or incoming["snapshotId"]
    merged["schoolName"] = existing.get("schoolName") or incoming["schoolName"]
    merged["programName"] = existing.get("programName") or incoming["programName"]
    merged["major"] = existing.get("major") or incoming["major"]
    merged["region"] = existing.get("region") or incoming["region"]
    merged["year"] = int(existing.get("year") or incoming["year"])
    if existing.get("difficulty") in DIFFICULTY_SET:
        merged["difficulty"] = existing["difficulty"]
    if existing.get("scoreLine") is not None:
        merged["scoreLine"] = existing["scoreLine"]
    if existing.get("enrollment") is not None:
        merged["enrollment"] = existing["enrollment"]
    if existing.get("admissionRatio") is not None:
        merged["admissionRatio"] = existing["admissionRatio"]
    merged["sources"] = merge_sources(existing.get("sources"), incoming["sources"])
    return {field: merged[field] for field in PROGRAM_FIELDS}


def iter_rows(years: set[int]):
    wb = openpyxl.load_workbook(XLSX, read_only=True, data_only=True)
    try:
        for sheet in SHEETS:
            if int(sheet) not in years:
                continue
            ws = wb[sheet]
            rows = ws.iter_rows(values_only=True)
            header = [clean(h) for h in next(rows)]
            for values in rows:
                if values is None or values[0] is None:
                    continue
                yield dict(zip(header, values))
    finally:
        wb.close()


class BatchWriter:
    def __init__(self, props: dict[str, str], batch_size: int = 500):
        self.batch_size = batch_size
        self.buffer: list[str] = []
        self.proc = subprocess.Popen(
            mysql_args(props), stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE, env=mysql_env(props), text=True,
            encoding="utf-8",
        )
        assert self.proc.stdin is not None
        self.proc.stdin.write("SET NAMES utf8mb4;\n")
        self.written = 0

    def add(self, row_id: str, payload: dict):
        body = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
        self.buffer.append(
            "('" + row_id + "','public',1," + sql_quote(body) + ")"
        )
        if len(self.buffer) >= self.batch_size:
            self.flush()

    def flush(self):
        if not self.buffer:
            return
        if self.proc.poll() is not None:
            raise SystemExit(f"mysql exited: {(self.proc.stderr.read() if self.proc.stderr else '')}")
        statement = (
            "INSERT INTO programs (id, owner_id, version, payload) VALUES\n"
            + ",\n".join(self.buffer)
            + "\nON DUPLICATE KEY UPDATE payload=VALUES(payload), updated_at=CURRENT_TIMESTAMP;\n"
        )
        assert self.proc.stdin is not None
        self.proc.stdin.write(statement)
        self.buffer.clear()
        self.written += 1

    def close(self):
        self.flush()
        assert self.proc.stdin is not None
        self.proc.stdin.close()
        stderr = self.proc.stderr.read() if self.proc.stderr else ""
        code = self.proc.wait()
        if code != 0:
            raise SystemExit(f"mysql import failed ({code}): {stderr}")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--years", default=",".join(SHEETS))
    parser.add_argument("--limit", type=int, default=0)
    args = parser.parse_args()

    years = {int(item) for item in args.years.split(",") if item.strip()}
    props = read_props()
    print(f"db={props.get('MYSQL_DB')} host={props.get('MYSQL_HOST')} years={sorted(years)}")

    by_identity, by_loose, existing_ids, existing_payloads = load_existing(props)
    print(f"existing public programs: {len(existing_ids)} "
          f"(identities {len(by_identity)}, loose {len(by_loose)})")

    writer = None if args.dry_run else BatchWriter(props)
    stats = {
        "insert": 0, "update": 0, "unchanged": 0, "ambiguous": 0, "rows": 0,
        "score_filled": 0, "enroll_filled": 0, "sources_added": 0,
    }
    seen_ids: set[str] = set()
    started = time.time()

    for row in iter_rows(years):
        stats["rows"] += 1
        year = int(row["招生年份"])
        school = clean(row["院校名称"])
        code = clean(row["专业代码"])
        dept = clean(row["院系所"])
        mode = clean(row["学习方式"])
        exam = clean(row["考试方式"])
        key = identity(year, school, code, dept, mode, exam)
        loose = loose_identity(year, school, code, dept)

        target_id = None
        candidates = by_identity.get(key, [])
        if len(candidates) == 1:
            target_id = candidates[0]
        elif len(candidates) > 1:
            stats["ambiguous"] += 1
        else:
            loose_candidates = by_loose.get(loose, [])
            if len(loose_candidates) == 1:
                target_id = loose_candidates[0]

        if target_id is not None and target_id in seen_ids:
            # A second workbook row fell back to an already-used existing row
            # (e.g. the existing row has no studyMode).  Keep the workbook row
            # as a new record instead of dropping it.
            stats["ambiguous"] += 1
            target_id = None

        if target_id is None:
            if dept:
                key_text = f"{year}|{clean(row['院校代码']) or school}|{code}||{dept}|{mode}|{exam}"
            else:
                key_text = f"{year}|{clean(row['院校代码']) or school}|{code}||{mode}|{exam}"
            row_id = str(uuid.uuid5(NAMESPACE, key_text))
            snapshot_id = str(uuid.uuid5(NAMESPACE, f"{year}|{clean(row['院校代码']) or school}"))
        else:
            row_id = target_id
            snapshot_id = existing_payloads[row_id].get("snapshotId") or str(
                uuid.uuid5(NAMESPACE, f"{year}|{clean(row['院校代码']) or school}")
            )

        seen_ids.add(row_id)

        payload = make_payload(row, row_id, snapshot_id)
        existing = existing_payloads.get(row_id)
        if existing is not None:
            old_score = existing.get("scoreLine")
            old_enroll = existing.get("enrollment")
            merged = merge_payload(existing, payload)
            if old_score is None and merged.get("scoreLine") is not None:
                stats["score_filled"] += 1
            if old_enroll is None and merged.get("enrollment") is not None:
                stats["enroll_filled"] += 1
            if len(merged["sources"]) > len(existing.get("sources") or []):
                stats["sources_added"] += 1
            if merged == {field: existing.get(field) for field in PROGRAM_FIELDS}:
                stats["unchanged"] += 1
                continue
            stats["update"] += 1
            if writer is not None:
                writer.add(row_id, merged)
        else:
            stats["insert"] += 1
            if writer is not None:
                writer.add(row_id, payload)

        if stats["rows"] % 20000 == 0:
            elapsed = time.time() - started
            print(f"  {stats['rows']} rows  insert={stats['insert']} update={stats['update']} "
                  f"unchanged={stats['unchanged']} {stats['rows']/elapsed:.0f} rows/s", flush=True)
        if args.limit and stats["rows"] >= args.limit:
            break

    if writer is not None:
        writer.close()
        print(f"mysql batches: {writer.written}")

    elapsed = time.time() - started
    print(f"done in {elapsed:.1f}s: rows={stats['rows']} insert={stats['insert']} "
          f"update={stats['update']} unchanged={stats['unchanged']} ambiguous={stats['ambiguous']} "
          f"score_filled={stats['score_filled']} enroll_filled={stats['enroll_filled']} "
          f"sources_added={stats['sources_added']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
