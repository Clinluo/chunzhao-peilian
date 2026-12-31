# eval · AI 质量评测

本目录用于验证"评分可信"：**人工标注集**是基线与验收的唯一依据，不能用它之外的印象说"效果不错"。

```
eval/
├── datasets/
│   ├── scoring.schema.json     # 评分样本 JSON Schema（字段约束）
│   ├── scoring.seed.jsonl      # 3 条格式样例（真集放 private/ 且不进仓库）
│   ├── injection.seed.jsonl    # 5 条 Prompt 注入对抗样例（扩充到 20 条）
│   └── private/                # 真实标注集（.gitignore 已排除，仅本地/评测机保存）
├── scripts/
│   └── agreement.py            # 评分一致性：Spearman ρ / MAE / ±10 一致率（纯标准库）
├── load/                       # k6 压测脚本（W4 添加）
└── reports/                    # 评测报告（report-YYYYMMDD.{json,md}）
```

## 标注集约定（详见 docs/08 第 5 节）

- 规模：150 条 = 30 `dev` + 120 `test`；正式评测（W4）起 **test 集不参与调 Prompt**。
- 每条字段：`id, split, category, question, answer, reference, human{tech,depth,structure,expression,fit,overall}, annotator, notes`。
- `human.overall` 与模型总分使用同一公式：`round((tech*25 + depth*20 + structure*20 + expression*15 + fit*20) / 100)`。
- 分层抽样：差 / 中 / 好回答各约 1/3；覆盖 JAVA_BASIC、JVM、CONCURRENCY、MYSQL、REDIS、PROJECT、HR 七类。
- 复核：随机 20%（≥ 30 条）由第二人盲标，总体分差 > 15 或单维分差 > 20 的条目仲裁修订。

## 一致性脚本用法

```bash
# 比较人工与模型（或两位标注者）的总分
python eval/scripts/agreement.py \
  --a eval/datasets/private/scoring.test.v1.jsonl --field-a human.overall \
  --b eval/reports/llm-scores.jsonl --field-b overall \
  --tolerance 10
```

输出：样本数、Spearman ρ、MAE、±10 分一致率、最大偏差与不一致样本 id 清单。
约束：两个文件按 `id` 对齐（`--id` 默认 `id`），仅统计数据齐全的交集。

## 必须产出

| 产物 | 时点 | 位置 |
|---|---|---|
| 标注手册与 rubric | W3 末 | `eval/datasets/README.md`（团队内部约定） |
| 基线评测（3 次均值） | W4 周一 | `eval/reports/report-baseline.md` |
| 终版评测（基线 vs 终版） | W6 | `eval/reports/report-final.md` |
| 注入对抗结果 | W4 / W6 | 报告内含"注入拦截率 / 误伤率 / 失败样例" |
| 失败案例复盘（≤ 5 条） | W4 / W6 | 报告内含样本 id 与原因 |
