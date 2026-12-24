# ForgeCore

ForgeCore 是公司内网私有化部署的企业级 AI 研发流水线平台。本仓库采用 Monorepo 管理：

- `backend/`：Java 21、Spring Boot 4.2、Spring Security、Spring JDBC、Flyway、Temporal SDK、LocalWorkflowStarter、Codex CLI 与 DeepSeek Harness CLI Runner。
- `frontend/`：Vue 3.5、TypeScript、Vite、Pinia、TanStack Vue Query、Ant Design Vue、Vue Flow 2。
- `docs/`：产品需求、详细技术设计、OpenAPI 契约、实施状态与完成度审计。
- `infra/`：Docker Compose、Kubernetes 与数据库角色初始化基线。

## 当前实现范围

- 身份与治理：本地 Argon2id 账号、RS256 JWT、Refresh Token 原子轮换/撤销、管理员 Bootstrap、组织/部门/用户/角色/权限、项目成员角色与用户禁用。
- 项目与仓库：项目创建、编辑、暂停/激活/归档、技术栈与开发规范、本地 Git 与多 GitLab 仓库绑定、连通性检查/解绑、环境元数据。
- 需求与产物：产品/功能/缺陷/技术债/变更需求、版本化分析结果、PRD/验收标准/待确认问题、版本对比、终止、附件、12 类 Artifact Schema 校验、对象存储、预览与对比。
- Agent 与模型：Provider/Model/Tool 目录、Agent 不可变版本、发布、冒烟评估、输出 Schema 校验、工具白名单与定义检查、模型用量记录；Codex CLI 与 DeepSeek Harness CLI Java 原生 Runner；DeepSeek Harness 支持独立 DSH_HOME、JSONL 事件解析、token 汇总与错误归一化。
- SOP 与运行：Vue Flow 2 可视化设计器、节点配置、图校验、条件边路由、草稿/发布、不可变快照、Temporal Workflow/Activity、并行 DAG 批次调度、节点重试与按节点级联重跑、暂停/恢复/取消、审批回退、返工反馈、Outbox Dispatcher、运行 SSE 状态流；本地模式通过 LocalWorkflowStarter + Outbox 独立运行。未实现的节点类型会在发布前被拒绝。
- SOP 模板与定时：数据库化模板目录、不可变模板版本、内置只读模板、项目/组织模板、从已有流程保存模板、预检清单、JSON 导入导出；Cron 定时计划支持启停、立即触发、持久化下次执行时间和 Outbox 驱动运行。
- Agent 执行隔离与预算：子进程环境白名单、可选 Docker 平台沙箱（只读根文件系统、能力丢弃、资源与网络隔离）；K8s Runner 支持共享 PVC 工作区、独立 HOME、临时盘与资源配置；节点和 Agent 预算会硬拦截超限执行。
- 审批与质量：7 种审批动作、补充信息往返、超时升级（不自动放行）、角色与指定审批人校验、审批详情/历史；质量规则、检查、限时豁免、测试用例/执行、质量报告、独立代码评审。
- 交付与知识：GitLab MR/Pipeline/Webhook 去重、测试环境部署、验收、G08 发布审批、回滚、交付报告；知识文档上传/原文下载、分块、全文/向量 SPI、访问范围过滤、有效期与过期清理、重建索引。
- Tool Gateway：工具定义/白名单授权与审计；模型供应商配置健康检查。
- 可观测与治理：通知、追加式审计、模型成本、运行吞吐、运行投影对账、模型供应商配置健康检查。

## API 与数据库契约

- 最新 OpenAPI：`docs/reference/api/openapi.v1.5.0.json`，JSON 响应统一 camelCase。
- 非认证/非 Webhook 的 JSON 写接口要求 `Idempotency-Key`；上传接口在同一请求摘要下幂等重放。
- 运行时数据库迁移唯一来源：`backend/forgecore-app/src/main/resources/db/migration/V001` 至 `V011`。
- 应用运行账号必须非 Owner、非 SUPERUSER、非 BYPASSRLS；组织隔离由 PostgreSQL RLS + 应用层项目成员校验共同保证。

## 本地构建

后端要求 JDK 21、Maven 3.9+：

```cmd
mvn -f backend/pom.xml test
```

前端要求 Node 20+、pnpm 11+：

```cmd
cd frontend/apps/console
pnpm install
pnpm generate:api
pnpm typecheck
pnpm test
pnpm build
```

## 运行与集成配置

主要配置位于 `backend/forgecore-app/src/main/resources/application.yml`：

- `FORGECORE_DB_*`：PostgreSQL 连接。
- `FORGECORE_BOOTSTRAP_*`：首个组织与管理员初始化。
- `FORGECORE_TEMPORAL_CLIENT_ENABLED` / `FORGECORE_TEMPORAL_WORKER_ENABLED` / `FORGECORE_OUTBOX_ENABLED`：启用 Temporal 与 Outbox。
- `TEMPORAL_TARGET`、`TEMPORAL_NAMESPACE`、`TEMPORAL_TASK_QUEUE`：Temporal 连接。
- `FORGECORE_EXECUTOR_MODE`：`local`（Codex CLI 或 DeepSeek Harness CLI 子进程）或 `k8s`（隔离 Job）；本地模式另见 `FORGECORE_LOCAL_RUNTIME_ENABLED`、`FORGECORE_DEEPSEEK_BINARY`、`FORGECORE_DEEPSEEK_BASE_URL`、`FORGECORE_DEEPSEEK_API_KEY`。
- `FORGECORE_EXECUTOR_SANDBOX_MODE`：本地执行器的 `process`（环境白名单隔离）或 `docker`（平台容器沙箱）；Docker 模式还需 `FORGECORE_EXECUTOR_SANDBOX_IMAGE`。
- `FORGECORE_RUN_SCHEDULES_ENABLED`：启用持久化 Cron 调度轮询；本地 profile 默认开启。K8s 模式通过 `FORGECORE_K8S_WORKSPACE_CLAIM` 挂载 API 与 Runner 共享工作区。
- `FORGECORE_OBJECT_STORAGE_TYPE`：`filesystem` 或 `s3`（MinIO/S3）。
- `GITLAB_INSTANCE_URL`、`GITLAB_WEBHOOK_SECRET_REF`：GitLab 集成。
- `FORGECORE_APPROVAL_TIMEOUT_SCHEDULER_ENABLED`：审批超时升级调度器。
- `FORGECORE_RELEASE_ADAPTER_ENABLED`：发布 Webhook 适配器。

本地可启动 Compose 基线：`compose.dev.yaml`（PostgreSQL 使用带 pgvector 的 `pgvector/pgvector:pg16`）；生产/预发按 `infra/k8s/forgecore.yaml` 部署。

## 验证与文档

- 当前实施状态与自动化验证结果：`docs/implementation/Implementation_Status.md`
- 逐模块完成度审计：`docs/implementation/Completion_Audit.md`
- 文档地图与权威顺序：`docs/README.md`
- 当前系统使用手册：`docs/operations/System_User_Manual.md`

外部 Temporal/GitLab/Kubernetes/MinIO/Vault 与真实 pgvector 环境需在目标 staging 完成集成验收，详见完成度审计。
