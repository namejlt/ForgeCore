# ForgeCore 文档中心

本目录保存 ForgeCore 产品需求、详细技术设计、可执行 OpenAPI 契约、数据库迁移与实施状态，作为开发、契约生成、测试和上线评审的统一入口。

## 文档地图

| 文档 | 路径 | 用途 |
|---|---|---|
| 产品需求规格说明书 V1.2 | [requirements/ForgeCore_Product_Requirements_v1.2.md](requirements/ForgeCore_Product_Requirements_v1.2.md) | 产品目标、M01–M16、角色权限、门禁、非功能需求、验收与需求差距 |
| 详细技术设计 V1.2 | [design/ForgeCore_Detailed_Technical_Design_v1.2.md](design/ForgeCore_Detailed_Technical_Design_v1.2.md) | 架构、Temporal + SOP、Agent、GitLab、数据库、Vue 前端、API、部署、安全、WBS 与补充设计 |
| OpenAPI V1.4 实现契约 | [reference/api/openapi.v1.4.0.json](reference/api/openapi.v1.4.0.json) | 当前前后端契约：认证、项目、仓库、需求、产物、Agent、SOP、运行、审批（含补充信息）、质量、评审、交付、知识、治理与 GitLab Webhook |
| OpenAPI V1.0 原始基线 | [reference/api/openapi.v1.0.0.baseline.yaml](reference/api/openapi.v1.0.0.baseline.yaml) | 附件原始契约存档 |
| 核心数据库 DDL V001 | [reference/database/V001__forgecore_core_schema.sql](reference/database/V001__forgecore_core_schema.sql) | PostgreSQL 核心表基线 |
| 组织隔离 RLS V002 | [reference/database/V002__row_level_security.sql](reference/database/V002__row_level_security.sql) | 组织级行级安全策略基线 |
| 实施状态 | [implementation/Phase1_Status.md](implementation/Phase1_Status.md) | 已实现范围、自动化验证结果、真实环境差异与未决事项 |

代码中的数据库迁移是运行时权威来源：

- `backend/forgecore-app/src/main/resources/db/migration/V001__forgecore_core_schema.sql`
- `V002__row_level_security.sql`
- `V003__local_identity_and_approval.sql`
- `V004__knowledge_pgvector.sql`
- `V005__quality_delivery_and_gitlab.sql`
- `V006__function_search_path_hardening.sql`

## 权威顺序

1. 已评审的产品需求文档决定“做什么”和验收目标。
2. 已评审的详细技术设计决定架构、模块边界、数据、安全、部署和实施约束。
3. `openapi.v1.4.0.json` 与 Flyway 迁移是当前代码生成、数据库变更与 API 测试的契约来源；新增接口或字段必须先更新契约/迁移及测试。
4. 运行行为以自动化测试和真实环境验证结果为准；未在目标环境执行的系统必须在实施状态中明确标记。

## 契约与实现约定

- 当前 V1.4 JSON 响应统一使用 camelCase；时间使用 ISO-8601。
- 除登录/刷新/登出和 GitLab Webhook 外，所有 JSON 写接口要求 `Idempotency-Key`；文件上传由应用服务层按请求摘要幂等重放。
- 认证采用本地账号过渡方案：Argon2id、RS256 Access JWT、Refresh Cookie 原子轮换；OIDC/SSO 保留边界。
- 组织隔离采用 PostgreSQL RLS 与应用层项目成员校验双重防护；应用运行账号必须非 Owner、非 SUPERUSER、非 BYPASSRLS。
- Agent 执行首期只认证 Codex CLI，通过 Java 原生 Runner 执行；部署执行由 GitLab/现有 DevOps 承担，ForgeCore 负责门禁、审批、MR 与状态追踪。
- 知识向量使用 PostgreSQL pgvector，V004 采用可变维度 vector 列；HNSW/IVFFlat 索引待模型维度与负载确认后另迁移。

## 契约生成

修改 OpenAPI 后执行：

```cmd
cd frontend/apps/console
pnpm generate:api
```

生成结果位于 `frontend/apps/console/src/api/schema.d.ts`，并应在同一变更中通过 TypeScript 类型检查与生产构建。
