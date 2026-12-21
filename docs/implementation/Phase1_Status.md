# ForgeCore V1.4 实施状态

**日期**：2026-12-21
**对应计划**：ForgeCore V1.2 整体开发计划（5–7 人 / 24 周）

## 已实现范围

| 范围 | 实现 |
|---|---|
| 构建与 Monorepo | `backend/`、`frontend/`、`docs/`、`infra/`、GitHub Actions CI；Java 21、Spring Boot 4.2.1、Temporal SDK 1.42.0、Vue 3.5.48、Vite 7、Vue Flow 2.1 |
| 身份与访问 | 本地 Argon2id、RS256 Access JWT、Refresh Cookie 原子轮换/撤销、管理员 Bootstrap、用户/角色/权限、项目成员、项目级资源授权与跨项目越权测试 |
| 多租户数据库 | V001/V002/V003/V005/V006 在嵌入式 PostgreSQL 16.16 执行；非 Owner 且非 BYPASSRLS 应用账号验证 RLS；组织目录与 GitLab 项目目录触发器生效 |
| 项目与仓库 | 项目创建者自动成为 Owner；GitLab 仓库绑定、多仓库关联、部署环境管理 |
| 需求与产物 | 需求创建/版本追加/分析排队；PRD 等 12 类产物 schema 校验、版本化存储、上传幂等、预览与差异对比；Filesystem/S3(MinIO) 对象存储适配 |
| Agent 与模型 | 模型 Provider/Model Config/Tool 目录；Agent 定义、版本、发布与冒烟评估；Codex CLI Java 原生 Runner；多仓库工作区、Git 提交/推送、凭据按 SecretRef 解析 |
| SOP 与 Temporal | SOP 图校验/发布；DAG 拓扑执行；Temporal Workflow/Activity、暂停/恢复/取消、审批信号关联、打回返工、反馈注入、人工门禁幂等、Outbox Dispatcher；Temporal 测试运行时覆盖回退与完成流程 |
| 审批 | 7 动作 `approve/approve_with_changes/request_changes/provide_information/escalate/reject/cancel`；补充信息往返；项目成员/指定审批人校验；并发状态条件更新；节点执行与审批状态同步 |
| 质量与评审 | 质量规则、检查、限时豁免、测试用例/执行与质量报告；独立代码评审（实现人与评审人职责分离） |
| 交付与发布 | GitLab MR、Pipeline/Webhook 事件去重与状态投影；验收、G07/G08 门禁、生产发布审批、部署记录、回滚与发布适配器接口 |
| 知识库 | 文档注册/上传、分块、全文检索、Embedding Provider SPI、可选 pgvector 向量检索、重建索引；无向量提供方时走纯全文索引 |
| 治理 | 通知、审计、模型用量记录到 `fc_model_usage`、成本与吞吐分析，并按项目权限限制可见范围 |
| 前端 | 工作台、项目、需求、产物、Agent、Vue Flow SOP 设计器、运行、审批、质量、评审、交付、知识库、审计与分析页面；幂等请求封装与 401 刷新重试 |

## 自动化验证结果

### 后端

执行：

```cmd
set JAVA_HOME=D:\sys\jdk21
set PATH=D:\sys\jdk21\bin;D:\sys\maven\bin;%PATH%
mvn -s D:\download\forgecore-maven-settings.xml -f backend/pom.xml test
```

结果：**34 个测试全部通过**（0 failures / 0 errors / 0 skipped）：

- `forgecore-domain`：16 个领域规则测试。
- `forgecore-cli-runner`：5 个 Codex JSONL/CLI Runner 测试。
- `forgecore-app`：13 个测试，包括：
  - `DatabaseMigrationIntegrationTest`：真实嵌入式 PostgreSQL 16.16 执行迁移与 RLS 隔离，验证 V005 新表与跨租户写入拒绝。
  - `CoreFlowIntegrationTest`：真实 PostgreSQL + 文件对象存储 + 本地 Git 仓库，覆盖项目/身份/目录/Agent/SOP/运行/需求/产物/任务/质量/审批补充信息/代码评审/交付/Webhook/部署/知识检索/治理/成本/用量/多仓库工作区与越权访问。
  - `IdempotencyFilterIntegrationTest`：真实数据库验证 JSON 写请求幂等重放、冲突 409 与失败后重试。
  - `SopRunWorkflowImplTest`：Temporal 测试运行时验证审批打回回退、反馈记录、批准推进与完成状态。
  - `GitLabRestClientTest`、`ConfiguredSecretResolverTest`、`FilesystemObjectStorageTest` 等。

### 前端

执行：

```cmd
cd frontend/apps/console
pnpm typecheck
pnpm test
pnpm build
```

结果：`vue-tsc --noEmit` 通过；Vitest **4 个测试通过**（StatusTag 1 + API 幂等封装 3）；Vite 生产构建通过。

### OpenAPI

`docs/reference/api/openapi.v1.4.0.json` 已作为前端生成输入；`pnpm generate:api` 生成 `src/api/schema.d.ts`。契约补充了补充信息接口、工作流版本详情、治理查询参数及 camelCase 模型字段。

## 当前环境未实测的外部依赖

以下能力已实现代码路径与单元/集成替代验证，但当前开发机没有目标服务，不能声称已在真实环境验收：

- **V004 pgvector**：本地嵌入式 PostgreSQL 不包含 `vector` 扩展，V004 未在本机执行；需在带 pgvector 的 PostgreSQL 16 镜像中执行迁移并验证向量检索。
- **真实 Temporal Server**：使用 Temporal SDK 测试运行时验证了 Workflow 行为；未连接真实 Temporal 集群验证 Worker 生命周期与持久化。
- **真实 GitLab**：REST 客户端与 Webhook 服务已通过本地 HTTP/真实 PostgreSQL 验证；未连接企业 GitLab 实例验证 MR/Pipeline/Token 权限。
- **真实 Kubernetes**：Job 清单生成与安全字段有单元测试；未在目标 K8s 集群验证 InCluster API 与 Runner Pod。
- **真实 MinIO/S3**：Filesystem 适配已实测；S3 适配需在目标 MinIO/S3 endpoint 上做集成测试。
- **发布系统 Webhook**：Webhook 适配器已实现；需在目标发布系统验证签名/回调与部署结果对账。
- **Secrets**：本地实现解析 `env:` 与 `file:`；`vault:`/`k8s:` 作为契约保留，企业环境需接入对应 Secret Manager 适配器。

## 受控差异与后续运维建议

- 认证采用本地账号过渡，保留 OIDC/SSO 接入边界，不改变 RBAC/项目授权模型。
- Agent 首期只认证 Codex CLI；Java 原生 Runner 参考 LoopForge 模式，不嵌入 Go Runner。
- 生产部署由 GitLab/现有 DevOps 执行；ForgeCore 负责门禁、审批、MR 与状态追踪。
- 多仓库工作区在同一运行工作区下按仓库目录隔离；每个仓库独立创建提交并推送临时分支。
- 前后端位于同一 Monorepo，但独立构建、独立镜像、独立部署。

本文件如实区分“代码与自动化测试通过”和“目标环境集成验收通过”。
