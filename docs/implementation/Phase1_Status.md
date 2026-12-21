# ForgeCore Phase 0/1 实施状态

**日期**：2026-12-21
**对应计划**：ForgeCore V1.2 整体开发计划（5–7 人 / 24 周）

## 已落地

| 范围 | 实现 |
|---|---|
| Monorepo | `backend/`、`frontend/`、`docs/`、`infra/`、`.github/workflows/ci.yml` |
| 构建 | Java 21、Spring Boot 4.2.1、Temporal SDK 1.42.0、MyBatis Starter 4.1.0；Vue 3.5.48、Vite 7、Vue Flow 2.1 |
| 数据库 | V001/V002 基线 + V003 本地身份/凭据绑定/审批 7 动作/executor_version + V004 pgvector |
| 身份 | 本地账号 + Argon2id + ES256 Access JWT + 轮换 Refresh Cookie；受控管理员 Bootstrap；OIDC 边界保留 |
| 领域 | 审批策略、SOP 图校验、运行状态机、Codex JSONL 解析、CLI 进程 Runner |
| API | 认证、项目、Agent、SOP、运行、审批与健康检查的 Phase 1 路径 |
| 安全 | 事务级 `set_config('forgecore.org_id')`、新表 RLS、审计追加写入、SecretRef 凭据绑定模型 |
| 前端 | 登录、工作台、项目、运行、审批页面与 StatusTag 单测 |
| 部署 | 开发 Compose、控制面 K8s 清单、NetworkPolicy、API 镜像基线 |

## 与 V1.2 文档的受控差异（实现优先）

以下为本项目启动确认后的 Phase 1 实施决策；在需求/技术设计正式升级 V1.3 前，作为当前代码的受控差异：

- 认证：Phase 1 使用本地账号 + Argon2id + ES256/RS256（当前代码采用 RSA RS256 非对称 JWT）与轮换 Refresh Cookie；保留 OIDC 后续接入边界，不改变权限模型。
- Agent 接入：直接对接 Agent CLI，首期只认证 Codex；Java 原生 Runner，参考 LoopForge 的 Provider、私有 HOME、配置注入、MCP、流解析和取消模式，不引入外部 Go Runner。
- 凭据：组织/项目 SecretRef 为主，个人 SecretRef 可选；当前数据模型新增 `fc_credential_binding`，不存明文。
- 审批：7 动作 `approve/approve_with_changes/request_changes/provide_information/escalate/reject/cancel`，数据库约束已扩展。
- 知识：采用 PostgreSQL pgvector，V1 使用可变维度 `vector` 列与精确检索，HNSW 等模型维度/负载确认后另迁移。
- 发布：GitLab/现有 DevOps 执行真实部署；ForgeCore 只负责门禁、审批、MR 与状态追踪。
- 部署：staging/prod 使用 Kubernetes；本地开发使用 Compose 或本地进程。

## 已执行验证

- 后端：`mvn -f backend/pom.xml test`，14 个测试通过（领域策略 7、Codex/进程 Runner 5、本地认证 2）。
- 前端：`pnpm typecheck`、`pnpm test`（1 个组件测试）、`pnpm build` 全部通过。
- OpenAPI：已从基线执行 `openapi-typescript` 生成 `src/api/schema.d.ts`。
- 构建环境：JDK 21.0.6 与 Maven 3.9.11 安装于 `D:\sys\jdk21`、`D:\sys\maven`。
- 尚未在真实 PostgreSQL/Temporal/Kubernetes 上执行迁移与集成测试，因为当前机器没有 PostgreSQL、Docker 或 kubectl。

## 尚未完成（按计划后续阶段）

- GitLab REST/Git Hook、MR/Pipeline/Webhook 全链路。
- Temporal Worker/Activity 实现、Outbox Dispatcher、K8s Job Launcher 与真实隔离执行。
- Artifact 全生命周期、PRD/原型/UI/架构生成与对象存储适配。
- 测试/质量执行、交付部署回调、通知、成本与效能看板。
- 企业环境 PostgreSQL/Temporal/Kubernetes/GitLab 的真实集成测试。

本文件如实区分“代码与单元测试完成”和“真实环境验证完成”。
