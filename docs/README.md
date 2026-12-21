# ForgeCore 文档中心

本目录保存 ForgeCore 产品需求、详细技术设计以及 V1.1 技术交付包中的参考契约，作为后续前后端开发、数据库迁移、测试和上线评审的统一入口。

## 文档地图

| 文档 | 路径 | 用途 |
|---|---|---|
| 产品需求规格说明书 V1.2 | [requirements/ForgeCore_Product_Requirements_v1.2.md](requirements/ForgeCore_Product_Requirements_v1.2.md) | 产品目标、M01–M16、角色权限、门禁、非功能需求、验收与需求差距 |
| 详细技术设计 V1.2 | [design/ForgeCore_Detailed_Technical_Design_v1.2.md](design/ForgeCore_Detailed_Technical_Design_v1.2.md) | 架构、Temporal + SOP、Agent、GitLab、数据库、Vue 前端、API、部署、安全、WBS、接口/模块补充设计 |
| OpenAPI V1.0 基线 | [reference/api/openapi.v1.0.0.baseline.yaml](reference/api/openapi.v1.0.0.baseline.yaml) | 附件原始契约存档；实施前须按技术设计第 21 节补齐缺口 |
| 核心数据库 DDL V001 | [reference/database/V001__forgecore_core_schema.sql](reference/database/V001__forgecore_core_schema.sql) | PostgreSQL 43 张核心表基线；须在 staging 真实执行验证 |
| 组织隔离 RLS V002 | [reference/database/V002__row_level_security.sql](reference/database/V002__row_level_security.sql) | 组织级行级安全策略；须使用非 Owner/非 BYPASSRLS 运行账号验证 |
| Phase 0/1 实施状态 | [implementation/Phase1_Status.md](implementation/Phase1_Status.md) | 已实现范围、自动化验证结果与后续阶段清单 |

## 权威顺序

1. 已评审的产品需求文档决定“做什么”和验收目标。
2. 已评审的详细技术设计决定架构、模块边界、数据、安全、部署和实施约束。
3. OpenAPI 与 Flyway 迁移是代码生成和数据库变更的契约来源；任何扩展必须先更新契约/迁移及其测试。
4. 当前仓库 `main` 最新拉取结果为提交 `142a359`（初始仅有 `LICENSE`），尚无代码实现可供行为对照。

## 基线状态与重要提示

- 文档版本：需求 V1.2、技术设计 V1.2；前端技术路线已统一为 Vue 3.5.27+、TypeScript、Vite、Vue Flow 2（`@xyflow/vue`）。
- 仓库形态：前后端位于同一个 Git 仓库（Monorepo），`backend/`、`frontend/`、`docs/` 分目录管理并独立构建部署。
- OpenAPI V1.0 是附件基线存档，不是补齐后的最终实现契约：后续需增加 `operationId`、统一认证/权限/错误响应、P0 业务接口和写接口幂等声明。
- V001/V002 只完成过文档层面的静态检查；尚未在目标 PostgreSQL、Temporal、GitLab、Secret Manager、对象存储或 Kubernetes 环境执行集成/安全/恢复验证。
- 知识库向量存储、企业 OIDC、GitLab、Secret Manager、对象存储和发布系统参数需在项目启动阶段按文档确认，未确认时使用技术设计给出的安全默认值。
- 本文档由 2026-12-21 对最新仓库、项目分析分享以及 V1.1 Vue 技术交付包的交叉分析产生。需求文档明确记录 15 项查漏补缺，技术设计记录接口契约整改项、实现退出条件和需求追踪矩阵。
