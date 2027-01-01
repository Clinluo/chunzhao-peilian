# 种子题库（W2-01）

`questions-v1.jsonl` 是「春招陪练」初始题库（102 题，Java 后端方向），一行一题（JSONL）。
它有两个消费方：

1. **Flyway 迁移 `V8__seed_questions.sql`**：由 `scripts/gen_seed_questions_sql.py` 从本文件生成，新库启动即带 102 道 `source=SEED` 的题目；
2. **管理端导入接口** `POST /api/v1/admin/questions/import`：可用来追加/更新题库、或验证导入流程。

## 文件格式

每行一个 JSON 对象（UTF-8，无 BOM），字段：

| 字段 | 必填 | 说明 |
|---|---|---|
| `stem` | 是 | 题干，≤ 2000 字符 |
| `category` | 是 | JAVA_BASIC / JVM / CONCURRENCY / MYSQL / REDIS / MQ / NETWORK / OS / SPRING / PROJECT / HR |
| `difficulty` | 是 | EASY / NORMAL / HARD |
| `referenceAnswer` | 是 | 参考要点，≤ 20000 字符 |
| `tags` | 否 | 逗号分隔字符串或字符串数组，归一化后 ≤ 255 字符 |
| `rubricPoints` | 否 | 得分点字符串数组，最多 10 条、每条 ≤ 200 字符，入库为 `rubric_json = {"points":[...]}` |
| `positionTag` | 否 | 岗位标签，默认 `JAVA_BACKEND` |

导入规则（`QuestionService.importJsonl`）：

- 空行跳过但仍占行号；单行 JSON 解析失败或字段不合法只记入 `errors[{line,message}]`，不影响其他行；
- 导入成功视为上线（`status=1`、`source=IMPORT`）；
- 文件为空、或非空行超过 2000 行时整批拒绝（错误码 `60001`）。

## 当前题库分布（102 题）

| 分类 | 数量 | 分类 | 数量 |
|---|---|---|---|
| JAVA_BASIC | 10 | SPRING | 12 |
| JVM | 8 | MQ | 6 |
| CONCURRENCY | 12 | NETWORK | 8 |
| MYSQL | 12 | OS | 9 |
| REDIS | 10 | PROJECT | 7 |
| HR | 8 | 难度 | EASY 25 / NORMAL 68 / HARD 9 |

## 用法一：重新生成 V8 迁移

修改 `questions-v1.jsonl` 后，在仓库根目录执行：

```bash
python scripts/gen_seed_questions_sql.py
```

脚本会校验必填字段/分类/难度/题干不重复，并生成 `backend/peilian-bootstrap/src/main/resources/db/migration/V8__seed_questions.sql`（已应用的迁移不要改，追加新题请新建 V9+ 或走导入接口）。

## 用法二：通过管理端接口导入

前提：有一个 `role=ADMIN` 的账号。注册后可在本地库执行一次：

```sql
UPDATE users SET role = 'ADMIN' WHERE email = '你的管理员邮箱';
```

然后：

```bash
bash scripts/import-questions.sh http://127.0.0.1:8080 admin@example.com '你的密码' deploy/seed/questions-v1.jsonl
```

响应示例（成功 102 题、0 失败）：

```json
{"code":0,"message":"ok","data":{"imported":102,"failed":0,"errors":[]},"traceId":"..."}
```

若文件里有错误行，返回类似：

```json
{"code":0,"message":"ok","data":{"imported":100,"failed":2,"errors":[{"line":101,"message":"JSON 解析失败: ..."},{"line":102,"message":"stem 不能为空"}]},"traceId":"..."}
```
