# ForgeCore 文档中心

本目录保存需求、技术设计、最新 OpenAPI 契约与实施审计文档。运行时契约以代码和迁移为准：

## 文档地图

| 文档 | 路径 | 用途 |
|---|---|---|
| 产品需求规格说明书 V1.2 | [requirements/ForgeCore_Product_Requirements_v1.2.md](requirements/ForgeCore_Product_Requirements_v1.2.md) | M01–M16 功能需求、角色、门禁、验收与需求差距 |
| 详细技术设计 V1.2 | [design/ForgeCore_Detailed_Technical_Design_v1.2.md](design/ForgeCore_Detailed_Technical_Design_v1.2.md) | 架构、Temporal/SOP、Agent、GitLab、数据库、前端、API、部署、安全与 WBS |
| OpenAPI V1.5 实现契约 | [reference/api/openapi.v1.5.0.json](reference/api/openapi.v1.5.0.json) | 当前前后端接口、camelCase 模型、幂等与错误响应契约 |
| OpenAPI V1.0 历史基线 | [reference/api/openapi.v1.0.0.baseline.yaml](reference/api/openapi.v1.0.0.baseline.yaml) | 附件原始基线存档，不用于当前实现 |
| 实施状态 | [implementation/Implementation_Status.md](implementation/Implementation_Status.md) | 当前已实现范围、自动化测试结果与目标环境前提 |
| 完成度审计 | [implementation/Completion_Audit.md](implementation/Completion_Audit.md) | 按 M01–M16 对照需求的实现证据、外部待验证项和受控延期项 |
| 本地运行与 DeepSeek Harness 接入手册 | [operations/Local_Runbook.md](operations/Local_Runbook.md) | 本地 PostgreSQL、API、Agent CLI、端到端流程与故障排查 |
| 系统使用手册 | [operations/System_User_Manual.md](operations/System_User_Manual.md) | 登录、角色、各模块操作、标准需求开发流程与常见问题 |

## 权威顺序

1. 产品需求决定“做什么”和验收目标。
2. 详细技术设计决定架构、模块边界、数据、安全与部署约束。
3. OpenAPI 与 Flyway 迁移是当前代码、契约测试和数据库变更来源。
4. 自动化测试结果与实施状态记录当前证据；目标环境未实测项不得宣称已验证。

## 当前契约约定

- JSON 响应统一 camelCase，时间 ISO-8601。
- 非认证/非 Webhook 的 JSON 写接口要求 `Idempotency-Key`；上传接口按请求摘要提供服务端幂等重放。
- 认证：本地 Argon2id + RS256 Access JWT + Refresh Cookie 原子轮换；OIDC/SSO 作为后续接入边界。
- 组织隔离：PostgreSQL RLS + 应用层项目成员/角色校验；运行账号必须非 Owner、非 SUPERUSER、非 BYPASSRLS。
- Agent：Codex CLI 与 DeepSeek Harness CLI 均有 Java 原生 Runner；本地模式通过 LocalWorkflowStarter + Outbox 运行；多仓库工作区按仓库独立提交/推送。
- 数据库迁移位于 `backend/forgecore-app/src/main/resources/db/migration/`，当前为 V001–V007；V004 在无 pgvector 时自动降级为全文模式，向量检索需带 vector 扩展的 PostgreSQL 镜像。

## 生成客户端类型

```cmd
cd frontend/apps/console
pnpm generate:api
```

生成 `src/api/schema.d.ts`，并运行 `pnpm typecheck`、`pnpm test`、`pnpm build`。
