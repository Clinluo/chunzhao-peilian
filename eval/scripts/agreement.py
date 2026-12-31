#!/usr/bin/env python3
"""评分一致性统计（纯标准库）。

用法：
  python agreement.py --a a.jsonl --field-a human.overall \
                      --b b.jsonl --field-b overall --tolerance 10

两个 JSONL 文件按 id 对齐；字段支持点号路径（如 human.overall）。输出：
  n、Spearman ρ（并列取平均秩）、MAE、±tolerance 一致率、最大绝对偏差、不一致样本 id。
"""
from __future__ import annotations

import argparse
import json
import sys
from typing import Any, Dict, List, Tuple


def load_scores(path: str, id_field: str, score_field: str) -> Dict[str, float]:
    out: Dict[str, float] = {}
    with open(path, "r", encoding="utf-8") as f:
        for lineno, line in enumerate(f, 1):
            line = line.strip()
            if not line:
                continue
            try:
                obj = json.loads(line)
            except json.JSONDecodeError as exc:
                raise SystemExit(f"{path}:{lineno} 不是合法 JSON：{exc}")
            item_id = _dig(obj, id_field)
            value = _dig(obj, score_field)
            if item_id is None or value is None:
                raise SystemExit(f"{path}:{lineno} 缺少字段 {id_field} 或 {score_field}")
            out[str(item_id)] = float(value)
    return out


def _dig(obj: Any, dotted: str) -> Any:
    cur = obj
    for part in dotted.split("."):
        if not isinstance(cur, dict) or part not in cur:
            return None
        cur = cur[part]
    return cur


def average_ranks(values: List[float]) -> List[float]:
    """升序秩，并列取平均秩。"""
    n = len(values)
    order = sorted(range(n), key=lambda i: values[i])
    ranks = [0.0] * n
    i = 0
    while i < n:
        j = i
        while j + 1 < n and values[order[j + 1]] == values[order[i]]:
            j += 1
        avg = (i + j) / 2.0 + 1.0
        for k in range(i, j + 1):
            ranks[order[k]] = avg
        i = j + 1
    return ranks


def spearman(xs: List[float], ys: List[float]) -> float | None:
    if len(xs) < 2:
        return None
    rx, ry = average_ranks(xs), average_ranks(ys)
    mx, my = sum(rx) / len(rx), sum(ry) / len(ry)
    num = sum((a - mx) * (b - my) for a, b in zip(rx, ry))
    den = (sum((a - mx) ** 2 for a in rx) * sum((b - my) ** 2 for b in ry)) ** 0.5
    if den == 0:
        return None
    return num / den


def evaluate(
    a: Dict[str, float], b: Dict[str, float], tolerance: float = 10.0
) -> Tuple[Dict[str, Any], List[Tuple[str, float, float, float]]]:
    ids = sorted(set(a) & set(b))
    pairs = [(i, a[i], b[i], abs(a[i] - b[i])) for i in ids]
    if not pairs:
        raise SystemExit("两个文件没有可按 id 对齐的样本")
    xs = [p[1] for p in pairs]
    ys = [p[2] for p in pairs]
    diffs = [p[3] for p in pairs]
    rho = spearman(xs, ys)
    summary = {
        "n": len(pairs),
        "spearman_rho": None if rho is None else round(rho, 4),
        "mae": round(sum(diffs) / len(diffs), 2),
        "within_tolerance_rate": round(sum(1 for d in diffs if d <= tolerance) / len(diffs), 4),
        "max_abs_diff": max(diffs),
        "tolerance": tolerance,
    }
    mismatches = [p for p in pairs if p[3] > tolerance]
    return summary, mismatches


def main() -> int:
    parser = argparse.ArgumentParser(description="评分一致性统计（Spearman / MAE / 一致率）")
    parser.add_argument("--a", required=True, help="基准评分 JSONL（如人工标注）")
    parser.add_argument("--b", required=True, help="对比评分 JSONL（如模型输出）")
    parser.add_argument("--id", dest="id_field", default="id")
    parser.add_argument("--field-a", default="human.overall")
    parser.add_argument("--field-b", default="overall")
    parser.add_argument("--tolerance", type=float, default=10.0)
    parser.add_argument("--json", action="store_true", help="输出 JSON 摘要")
    args = parser.parse_args()

    a = load_scores(args.a, args.id_field, args.field_a)
    b = load_scores(args.b, args.id_field, args.field_b)
    summary, mismatches = evaluate(a, b, args.tolerance)

    if args.json:
        print(json.dumps({"summary": summary, "mismatches": [
            {"id": i, "a": va, "b": vb, "diff": d} for i, va, vb, d in mismatches
        ]}, ensure_ascii=False, indent=2))
    else:
        rho = "N/A" if summary["spearman_rho"] is None else f"{summary['spearman_rho']:.4f}"
        print(f"样本数 n                : {summary['n']}")
        print(f"Spearman ρ              : {rho}")
        print(f"MAE                     : {summary['mae']}")
        print(f"±{args.tolerance:g} 分一致率          : {summary['within_tolerance_rate'] * 100:.2f}%")
        print(f"最大绝对偏差            : {summary['max_abs_diff']}")
        if mismatches:
            print(f"超出容差的样本（{len(mismatches)} 条）:")
            for i, va, vb, d in mismatches:
                print(f"  - {i}: a={va:g}, b={vb:g}, |Δ|={d:g}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
