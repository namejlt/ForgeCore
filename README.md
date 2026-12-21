# ForgeCore

ForgeCore 是公司内网私有化部署的企业级 AI 研发流水线平台。本仓库采用 Monorepo 管理：

- `backend/`：Java 21、Spring Boot 4.2、Spring Security、Spring JDBC、Flyway、Temporal SDK、Codex CLI Runner。
- `frontend/`：Vue 3.5、TypeScript、Vite、Pinia、TanStack Vue Query、Ant Design Vue、Vue Flow 2。
- `docs/`：产品需求、详细技术设计、OpenAPI 契约、数据库迁移与实施状态。
- `infra/`：Docker Compose、Kubernetes 与数据库角色初始化基线。

## 已实现范围

- 本地身份：Argon2id 密码、RS256 Access JWT、Refresh Cookie 轮换与撤销、管理员 Bootstrap、RBAC 与项目成员授权。
- 多租户隔离：PostgreSQL 行级安全（RLS）、组织上下文事务、非 Owner/非 BYPASSRLS 运行账号验证。
- 项目与仓库：项目创建者自动成为 Owner、项目成员管理、GitLab 仓库绑定、部署环境管理。
- 需求与产物：需求版本、需求分析运行、PRD/原型/UI/架构/数据库/OpenAPI/测试与交付报告等类型化产物、对象存储、版本历史与差异对比。
- SOP 与运行：SOP 图校验与发布、运行状态机、Temporal 工作流、Outbox Dispatcher、暂停/恢复/取消、人工门禁回退与返工反馈、节点/尝试/审计投影。
- Agent 与模型：模型 Provider/Model Config/Tool 目录、Agent 版本发布与冒烟评估、Java 原生 Codex CLI Runner、工作区隔离、Git 提交与多仓库推送。
- 审批：7 种动作（通过、修改后通过、打回、补充信息、升级、拒绝、取消）、补充信息往返、职责分离与幂等审批信号。
- 质量与评审：质量规则、检查、限时豁免、测试用例/执行、质量门禁报告、独立代码评审与评审人校验。
- 交付与发布：GitLab MR、Pipeline/Webhook 去重与状态投影、验收、G07/G08 门禁、生产发布审批、部署记录、回滚。
- 知识库：文档上传与文本分块、全文检索、可选 pgvector 向量检索、Embedding Provider SPI、重建索引。
- 治理：通知、审计事件、模型成本、运行吞吐分析，按项目权限限制可见范围。
- 前端：项目、需求、产物、Agent、SOP 可视化设计器、运行、审批、质量、评审、交付、知识库、审计与分析页面，以及上传幂等键。

## API 与数据库契约

- 最新 OpenAPI：`docs/reference/api/openapi.v1.4.0.json`（JSON 响应统一使用 camelCase）。
- 所有非认证、非 Webhook 的 JSON 写接口要求 `Idempotency-Key`；上传接口同样校验并重放幂等响应。
- 数据库迁移：`V001` 核心 schema、`V002` RLS、`V003` 本地身份与审批扩展、`V004` pgvector、`V005` 交付/质量/代码评审、`V006` 函数搜索路径加固。

## 本地构建

后端要求 JDK 21、Maven 3.9+：

```cmd
mvn -f backend/pom.xml test
```

前端要求 Node 20+、pnpm 11+：

```cmd
cd frontend/apps/console
pnpm install
pnpm typecheck
pnpm test
pnpm build
```

## 运行与集成配置

主要配置位于 `backend/forgecore-app/src/main/resources/application.yml`，使用环境变量覆盖：

- `FORGECORE_DB_*`：PostgreSQL 连接。
- `FORGECORE_BOOTSTRAP_*`：首个组织与管理员初始化。
- `FORGECORE_TEMPORAL_CLIENT_ENABLED` / `FORGECORE_TEMPORAL_WORKER_ENABLED` / `FORGECORE_OUTBOX_ENABLED`：启用 Temporal 与 Outbox。
- `TEMPORAL_TARGET`、`TEMPORAL_NAMESPACE`、`TEMPORAL_TASK_QUEUE`：Temporal 连接。
- `FORGECORE_EXECUTOR_MODE`：`local`（Codex CLI 子进程）或 `k8s`（每个尝试一个隔离 Job）。
- `FORGECORE_OBJECT_STORAGE_TYPE`：`filesystem` 或 `s3`（MinIO/S3）。
- `GITLAB_INSTANCE_URL`、`GITLAB_WEBHOOK_SECRET_REF`：GitLab 集成。
- `FORGECORE_RELEASE_ADAPTER_ENABLED`：启用发布 Webhook 适配器。

本地可启动 Compose 基线：`compose.dev.yaml`；生产/预发按 `infra/k8s/forgecore.yaml` 部署控制面。

## 验证说明

仓库测试包含真实嵌入式 PostgreSQL 16、真实本地 Git 仓库、Temporal 测试运行时和 HTTP Stub；具体通过数量与未在目标环境实测的外部系统见 `docs/implementation/Phase1_Status.md`。V004 的 pgvector 扩展需在装有 pgvector 的 PostgreSQL 镜像中验证。
