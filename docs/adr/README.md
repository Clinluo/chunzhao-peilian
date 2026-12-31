# 架构决策记录（ADR）

> 记录影响架构、数据、依赖、部署的重要决定。格式：背景 → 决策 → 备选 → 后果。状态：Accepted / Superseded / Deprecated。
> 新增 ADR 用下一个编号，禁止修改历史内容（只能改状态并指向替代它的 ADR）。

| 编号 | 标题 | 状态 | 日期 |
|---|---|---|---|
| [0001](0001-模块化单体优先于微服务.md) | 模块化单体优先于微服务 | Accepted | 2026-12-31 |
| [0002](0002-数据与检索存储.md) | 业务数据用 MySQL 8 + Redis，向量检索用进程内索引 | Accepted | 2026-12-31 |
| [0003](0003-流式协议与断线续接.md) | 面试流式用 SSE + Redis Stream 事件缓冲支持断线续接 | Accepted | 2026-12-31 |
| [0004](0004-自研轻量AI网关.md) | 自研轻量 AI 网关，不直接依赖 Spring AI / 各厂商 SDK | Accepted | 2026-12-31 |
| [0005](0005-异步任务与延迟队列.md) | v1 异步/延迟任务用 Redis Stream + ZSet，不引入独立 MQ | Accepted | 2026-12-31 |

## 模板

```markdown
# NNNN 标题

- 状态：Proposed / Accepted / Superseded by NNNN / Deprecated
- 日期：YYYY-MM-DD
- 相关：文档/PR 链接

## 背景
## 决策
## 备选方案
## 后果
（正面 / 负面 / 何时重新评估）
```
