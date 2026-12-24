# ForgeCore 文档中心

本目录保存产品基线、技术设计、当前 API 契约、运行手册与实施证据。**判断当前行为时，以代码、Flyway 迁移、OpenAPI 和 `Implementation_Status.md` 为准**；PRD 与技术设计保留目标范围和架构背景，不代表所有能力均已实现。

## 文档地图

| 文档 | 路径 | 当前用途 |
|---|---|---|
| 当前实施状态 | [implementation/Implementation_Status.md](implementation/Implementation_Status.md) | 已实现范围、测试结果、真实运行证据和外部待验证项 |
| 完成度审计 | [implementation/Completion_Audit.md](implementation/Completion_Audit.md) | M01–M16 当前完成度、证据与延期边界 |
| 本地运行手册 | [operations/Local_Runbook.md](operations/Local_Runbook.md) | 本地 PostgreSQL、API、前端、沙箱、模板、定时计划与排查 |
| 系统使用手册 | [operations/System_User_Manual.md](operations/System_User_Manual.md) | 当前页面、角色、工作台、流程、模板、运行与交付操作 |
| OpenAPI V1.5 当前契约 | [reference/api/openapi.v1.5.0.json](reference/api/openapi.v1.5.0.json) | 当前 HTTP 路径、JSON camelCase、幂等和错误响应 |
| 闭环优化实施记录 | [implementation/Closed_Loop_Optimization_2026-12-24.md](implementation/Closed_Loop_Optimization_2026-12-24.md) | 本轮并行 DAG、重跑、模板、定时、隔离与预算的实现证据 |
| 产品需求基线 V1.2 | [requirements/ForgeCore_Product_Requirements_v1.2.md](requirements/ForgeCore_Product_Requirements_v1.2.md) | M01–M16 目标范围、角色、门禁和 P0/P1/P2 边界 |
| 技术设计基线 V1.2 | [design/ForgeCore_Detailed_Technical_Design_v1.2.md](design/ForgeCore_Detailed_Technical_Design_v1.2.md) | 架构决策、领域边界、安全设计、WBS 与历史补全清单 |
| LoopForge 对齐分析（历史） | [design/LoopForge_Architecture_Analysis_and_ForgeCore_Alignment.md](design/LoopForge_Architecture_Analysis_and_ForgeCore_Alignment.md) | 2026-12-22 对齐背景，不作为当前实现清单 |
| OpenAPI V1.0 历史基线 | [reference/api/openapi.v1.0.0.baseline.yaml](reference/api/openapi.v1.0.0.baseline.yaml) | 原始基线存档，不用于当前实现 |

## 当前契约

- 数据库迁移：`backend/forgecore-app/src/main/resources/db/migration/V001` 至 `V011`。
- 组织隔离：PostgreSQL RLS + 应用层项目成员/角色校验；运行账号必须非 Owner、非 SUPERUSER、非 BYPASSRLS。
- JSON 响应统一 camelCase，时间使用 ISO-8601；非认证/非 Webhook JSON 写接口要求 `Idempotency-Key`。
- 认证：本地 Argon2id + RS256 Access JWT + Refresh Cookie 原子轮换；OIDC/SSO 未实现。
- Agent：Codex CLI 与 DeepSeek Harness CLI 使用 Java 原生 Runner；本地执行优先使用环境白名单，可选 Docker 平台沙箱。
- 工作流：支持条件边、真实并行 DAG、汇合规则、节点重试、按节点级联重跑、审批返工和不可变运行快照。未实现的 `PARALLEL/JOIN/LOOP/SUBFLOW/CONDITION/DEPLOY` 节点类型会被发布校验拒绝。
- 模板与定时：V010 模板目录/不可变版本；V011 Cron 定时计划。模板实例会生成独立工作流版本，定时计划只会触发已发布版本。
- V004 在无 pgvector 时自动降级为全文模式；向量检索需 PostgreSQL `vector` 扩展。

## 生成客户端类型

```cmd
cd frontend/apps/console
pnpm generate:api
pnpm typecheck
pnpm test
pnpm build
```
