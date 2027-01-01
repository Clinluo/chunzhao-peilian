#!/usr/bin/env python3
"""把 deploy/seed/questions-v1.jsonl 生成 Flyway 迁移脚本 V8__seed_questions.sql。

用法（在仓库根目录执行）：
    python scripts/gen_seed_questions_sql.py

为什么用脚本生成而不是手写 SQL：题目文本含中文引号/顿号/换行风险，手写转义容易出错；
JSONL 作为唯一数据源，脚本负责 JSON 校验、SQL 转义与可重复生成（CI 可重新生成比对）。
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SEED_FILE = ROOT / "deploy" / "seed" / "questions-v1.jsonl"
OUT_FILE = (
    ROOT
    / "backend"
    / "peilian-bootstrap"
    / "src"
    / "main"
    / "resources"
    / "db"
    / "migration"
    / "V8__seed_questions.sql"
)
REQUIRED = ("stem", "category", "difficulty", "referenceAnswer")
CATEGORIES = {
    "JAVA_BASIC", "JVM", "CONCURRENCY", "MYSQL", "REDIS", "MQ",
    "NETWORK", "OS", "SPRING", "PROJECT", "HR",
}
DIFFICULTIES = {"EASY", "NORMAL", "HARD"}


def sql_str(value: str) -> str:
    """MySQL 单引号字符串字面量：反斜杠与单引号都要转义（默认 sql_mode 不含 NO_BACKSLASH_ESCAPES）。"""
    return "'" + value.replace("\\", "\\\\").replace("'", "''") + "'"


def main() -> int:
    if not SEED_FILE.exists():
        print(f"seed file not found: {SEED_FILE}", file=sys.stderr)
        return 1
    lines = SEED_FILE.read_text(encoding="utf-8").splitlines()
    rows: list[str] = []
    seen: set[str] = set()
    for idx, raw in enumerate(lines, start=1):
        raw = raw.strip()
        if not raw:
            continue
        try:
            item = json.loads(raw)
        except json.JSONDecodeError as exc:
            print(f"line {idx}: invalid json: {exc}", file=sys.stderr)
            return 1
        for key in REQUIRED:
            if not str(item.get(key, "")).strip():
                print(f"line {idx}: missing {key}", file=sys.stderr)
                return 1
        if item["category"] not in CATEGORIES:
            print(f"line {idx}: bad category {item['category']}", file=sys.stderr)
            return 1
        if item["difficulty"] not in DIFFICULTIES:
            print(f"line {idx}: bad difficulty {item['difficulty']}", file=sys.stderr)
            return 1
        if item["stem"] in seen:
            print(f"line {idx}: duplicate stem", file=sys.stderr)
            return 1
        seen.add(item["stem"])
        points = item.get("rubricPoints") or []
        rubric_sql = "NULL" if not points else sql_str(json.dumps({"points": points}, ensure_ascii=False))
        tags = item.get("tags", "")
        if isinstance(tags, list):
            tags = ",".join(tags)
        rows.append(
            "({position}, {category}, {difficulty}, {stem}, {answer}, {rubric}, {tags}, 'SEED', 1)".format(
                position=sql_str("JAVA_BACKEND"),
                category=sql_str(item["category"]),
                difficulty=sql_str(item["difficulty"]),
                stem=sql_str(item["stem"].strip()),
                answer=sql_str(item["referenceAnswer"].strip()),
                rubric=rubric_sql,
                tags=sql_str(tags.strip()),
            )
        )

    header = f"""-- ============================================================
-- V8__seed_questions.sql  |  模块：peilian-interview
-- 内容：初始题库 {len(rows)} 题（source=SEED，全部上线 status=1）
-- 生成：python scripts/gen_seed_questions_sql.py（数据源 deploy/seed/questions-v1.jsonl）
-- 注意：本文件由脚本生成，请勿手改；修改题目请改 JSONL 后重新生成。
-- ============================================================

INSERT INTO questions (position_tag, category, difficulty, stem, reference_answer, rubric_json, tags, source, status)
VALUES
"""
    sql = header + ",\n".join(rows) + ";\n"
    OUT_FILE.write_text(sql, encoding="utf-8", newline="\n")
    print(f"generated {OUT_FILE.relative_to(ROOT)} with {len(rows)} questions")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
