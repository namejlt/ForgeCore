# ForgeCore 技术架构设计与开发实施说明书

> **基线说明**：本文记录架构决策、目标边界和分阶段 WBS，包含规划中或暂缓能力，不是当前实现清单。当前代码契约以 `docs/reference/api/openapi.v1.5.0.json`、`backend/forgecore-app/src/main/resources/db/migration/V001`–`V011` 和 `docs/implementation/Implementation_Status.md` 为准。当前并行能力由 DAG 多出边调度实现，未实现的显式循环/子流程/控制节点会被校验拒绝；个人 Runner、OIDC、完整技能/MCP 目录等仍为后续边界。

| 项目 | 内容 |
|---|---|
| 文档编号 | FC-TAD-002 |
| 文档版本 | V1.2 |
| 状态 | 需求评审与技术实施基线（对齐 FC-PRD-001 V1.2） |
| 产品 | ForgeCore 企业内部 AI 软件研发流水线平台 |
| 部署形态 | 公司内网私有化部署 |
| 目标用户规模 | 10–50 人 |
| 技术决策 | Java Spring Boot、Temporal + 自研 SOP、多执行器适配（CLI + API）、GitLab Self-Managed |
| 关联需求 | [ForgeCore 产品需求规格说明书 V1.2](../requirements/ForgeCore_Product_Requirements_v1.2.md) |

## 0. 文档用途、边界与重要声明

本文档用于指导 ForgeCore 第一阶段至企业内部生产版本的架构设计、数据库实现、前后端工程搭建、API 开发、部署、安全和测试。它是架构基线，不替代迭代级用户故事、UI 设计稿、详细测试用例和部署环境的现场核查。

本文档采用以下边界：

1. **ForgeCore 自研部分**：项目与需求资产、SOP 定义及版本、运行治理、Agent 岗位与版本、权限、人工审批、研发产物、质量门禁、审计、成本和交付追溯。
2. **集成部分**：Temporal、GitLab、模型服务、CLI Agent、对象存储、密钥管理、CI/CD、监控系统。
3. **不自研的基础设施**：Git 服务、模型推理引擎、通用容器编排、通用可观测性存储、通用身份认证协议。
4. **生产原则**：模型输出是候选结果，不是流程事实；只有运行时、确定性质量规则和有权限的人可以改变正式状态。

### 0.1 已冻结的技术决策

| 领域 | 决策 | 说明 |
|---|---|---|
| Java | Java 21 LTS | 第一版以生态兼容和长期维护为优先；后续升级由兼容性矩阵决定 |
| 后端框架 | Spring Boot 4.x | 采用当前稳定维护分支的最新补丁版；上线前锁定具体 patch 与 BOM |
| 构建 | Maven 多模块 | 统一依赖版本和插件版本，CI 可复现构建 |
| 持久化访问 | MyBatis + Spring JDBC + Flyway | 显式 SQL，便于 JSONB、事务 Outbox 和 PostgreSQL RLS 上下文控制；禁止 Hibernate 自动建表 |
| 安全 | Spring Security OAuth2 Resource Server | 校验企业 OIDC JWT，并在服务端做项目级授权 |
| 前端 | Vue 3.5.27+ + TypeScript + Vite | 管理工作台和 SOP 设计器；采用 Composition API 与单文件组件 |
| UI 组件 | Ant Design Vue | 企业管理界面；流程画布采用 Vue Flow 2（`@xyflow/vue`） |
| 主数据库 | PostgreSQL 16+ | 应用业务库；核心状态关系化，节点配置和上下文使用 JSONB |
| 工作流 | Temporal Java SDK | 持久化执行、任务队列、定时器、重试和恢复 |
| SOP | ForgeCore 自研定义、校验和图执行语义 | SOP 版本快照与 Temporal 解耦 |
| Agent 执行 | API Adapter + CLI Adapter | CLI 在临时隔离执行环境中运行 |
| 代码平台 | GitLab Self-Managed | Git 操作使用 Git CLI，项目/MR/Pipeline 管理使用 GitLab REST API |
| 文件 | MinIO 或企业现有 S3 兼容存储 | PRD、原型、截图、日志、测试报告和交付物 |
| 部署 | 内网 Kubernetes（优先 RKE2/K3s，按公司现有平台） | Docker Compose 仅用于本地开发和单机试点 |
| 认证 | 企业 OIDC/SSO 优先 | 无现成 IdP 时才提供本地账号过渡方案 |

**版本说明**：Spring Boot 官方系统要求页面列明 4.x 支持的 Java 范围；但生产项目不能只依据“最低 Java 版本”决定全部依赖，仍需验证 Temporal Java SDK、Spring Security、数据库驱动、观测代理和内部组件的兼容性。建议 Java 21 LTS + Spring Boot 4.x 最新稳定补丁版作为锁定候选，项目启动时通过 Maven Enforcer 与依赖收敛测试冻结具体版本。

### 0.2 第一版范围

第一版架构应覆盖完整需求到交付链路，但按阶段启用：

- 需求输入、需求澄清、PRD 和验收标准。
- 产品流程、页面规格和 HTML 原型预览。
- UI 设计规范和可开发页面描述。
- 系统架构、ERD、OpenAPI、开发任务拆解。
- 前端和后端 Agent 开发、Git 分支、Diff、PR/MR。
- 构建、单元测试、API 测试、E2E 测试和质量门禁。
- 人工审批、打回、反馈注入、恢复和审计。
- 测试环境部署、用户验收、生产发布审批与交付归档。

可视化 SOP 编排器、完整多 Agent 并行、条件分支、子流程和循环从架构上预留，但首批生产 SOP 建议先采用串行和有限并行，逐步开放高复杂度节点类型。

### 0.3 暂不纳入首版

- 对外多租户 SaaS 商业化和计费。
- Agent 自动修改或发布 SOP。
- AI 无审批直接合并受保护分支或部署生产环境。
- 任意用户编写任意 Shell 并在平台宿主机执行。
- 任意 MCP Server 自动接入并获得默认权限。
- 多区域 Temporal 集群自动故障切换。
- 用 AI 自动签署法律、财务或合规意义上的业务批准。

> **V1.2 修订说明**：本版基于原 V1.1 Vue 技术架构、V1.2 产品需求文档和仓库最新代码基线修订。变更包括：明确前后端位于同一个 Git 仓库并独立构建部署；补充产品需求中的接口与数据缺口清单、模块到实体/接口/运行时的追踪矩阵、知识库向量方案决策、API 契约整改前置条件、统一审批决策映射和实现验收矩阵。所有原有安全、Temporal、GitLab、RLS 和部署约束继续有效。

### 0.4 单仓库（Monorepo）边界

ForgeCore 前后端位于同一个 Git 仓库、同一套评审与版本基线中，但保持独立构建与独立部署：

```text
ForgeCore/
├── backend/       # Maven 多模块：domain/application/infrastructure/api/worker/dispatcher
├── frontend/      # pnpm workspace：Vue 3 SPA、共享 UI、流程画布、API 生成客户端
├── docs/          # 需求、设计、契约基线与实施证据
├── infra/         # 后续放 K8s manifests、Helm、镜像和部署脚本
└── README.md
```

单仓库不意味着把前后端打成同一个进程：API、Worker、Dispatcher、Web 和 Agent/Test Job 均按第 6、7、9 节独立构建、镜像和发布。公共变更通过仓库级 CI 验证，前后端都可以独立回滚，但必须共享同一 OpenAPI 版本与变更记录。

---

## 1. 总体架构

### 1.1 架构总览

```mermaid
flowchart TB
  U[业务人员 / 产品 / 技术 / 测试] --> WEB[Vue 3 Web]
  WEB --> GW[Ingress / TLS / API]
  GW --> API[ForgeCore API - Spring Boot]
  API --> DB[(ForgeCore PostgreSQL)]
  API --> OBJ[(MinIO / S3)]
  API --> OUT[Outbox Dispatcher]
  OUT --> TS[Temporal Service]
  TS --> WF[Workflow Worker]
  WF --> TA[Temporal Activities]
  TA --> AD[Agent Dispatch Service]
  AD --> APIA[Model/API Adapter]
  AD --> CLI[CLI Executor Adapter]
  CLI --> JOB[Ephemeral Agent Pod / Job]
  JOB --> GL[GitLab]
  TA --> GIT[GitLab Integration]
  GIT --> GL
  TA --> CI[GitLab CI / Runner]
  GL --> WH[GitLab Webhook Receiver]
  WH --> API
  TS --> TDB[(Temporal Persistence DBs)]
  API --> VAULT[Vault / KMS]
  JOB --> EGRESS[Controlled Egress Proxy]
  EGRESS --> MODEL[Approved Model Endpoints]
  API --> OBS[OTel / Prometheus / Loki]
  WF --> OBS
```

### 1.2 部署单元

| 部署单元 | 形态 | 职责 | 是否可横向扩展 |
|---|---|---|---|
| `frontend` | 静态站点/Nginx | Web 前端 | 是 |
| `forgecore-api` | Spring Boot | 认证、业务 API、查询、审批、配置管理 | 是 |
| `forgecore-workflow-worker` | Spring Boot + Temporal Worker | 注册 Workflow，消费 SOP Workflow Task | 是，按 Task Queue 和 Worker Version 扩展 |
| `forgecore-activity-worker` | Spring Boot Worker | Agent、Git、Script、Build、Test、Deploy 活动 | 是，按任务类型扩展 |
| `forgecore-outbox-dispatcher` | Spring Boot 定时/后台进程 | 投递启动、审批信号、GitLab webhook 后续事件 | 是，使用数据库锁/租约防重复 |
| `temporal-server` | Temporal Service | 工作流持久化与调度 | 初期单实例；后续按官方生产部署方式扩展 |
| `temporal-ui` | 内网管理界面 | 运维和开发诊断 | 可单实例 |
| `postgresql` | 独立数据库服务 | ForgeCore 业务数据；Temporal 使用独立数据库 | 由 DBA/平台方案决定 |
| `minio` | 对象存储 | 研发产物和日志 | 建议使用现有企业对象存储或 HA 部署 |
| `redis` | 可选 | 缓存、限流、短期互斥 | 可扩展；不能保存工作流权威状态 |
| `vault/kms` | 企业服务 | 凭据和密钥管理 | 依企业现状 |

### 1.3 进程边界与职责

**API 应用**处理短请求，不执行长时间模型推理，不在 HTTP 请求线程中运行构建和测试。创建运行时先在 PostgreSQL 同一事务写入 `fc_workflow_run` 和 `fc_outbox_event`，返回 `202 Accepted`。Outbox Dispatcher 负责启动 Temporal Workflow，成功后写回 Temporal 标识。

**Workflow Worker**运行确定性的编排代码。它只决定“下一步应该做什么、等待什么、是否满足推进条件”，不直接访问 GitLab、模型 API、数据库或文件系统。

**Activity Worker**执行有副作用或非确定性的操作，包括调用模型、调用 CLI、Git 操作、脚本、构建、测试、部署、写入运行投影等。不同 Activity 类型可以绑定不同 Task Queue 和 K8s Worker Deployment。

**临时 Agent 执行 Pod**不运行 ForgeCore API，不持有数据库凭据，不挂载宿主机 Docker Socket。它只获得一次执行所需的短期凭据、工作目录和工具白名单。

### 1.4 模块化单体原则

第一期不按业务模块拆成大量微服务。代码仍按领域边界组织，API 和 Worker 作为不同启动应用，共享 Domain/Application 模块。只有当独立伸缩、故障隔离、团队自治或安全域确实要求拆分时，才把某个模块独立成服务。

---

## 2. Temporal + 自研 SOP 的运行时设计

### 2.1 权责划分

| 能力 | ForgeCore | Temporal |
|---|---|---|
| SOP 图定义和可视化编辑 | 权威来源 | 不负责 |
| 节点 Schema、权限和发布校验 | 权威来源 | 不负责 |
| SOP 版本和不可变快照 | 权威来源 | 通过 Workflow 输入/Activity 读取快照 |
| Workflow 生命周期和任务调度 | 展示投影 | 权威执行控制 |
| Activity 重试、超时、心跳、取消 | 配置策略并记录结果 | 提供机制 |
| Human Gate 的审批人授权 | 权威来源 | 等待 Signal / Update |
| 审批业务记录 | 权威来源 | 不替代审批数据库 |
| 运行审计业务视图 | 权威来源 | 提供执行历史 |

### 2.2 推荐 Workflow 设计

使用一个通用的 `SopRunWorkflow` 作为 SOP 执行入口。Workflow 输入仅传 `runId`、`workflowVersionId` 和运行参数摘要等稳定标识，避免把大型文档或代码仓库内容直接放进 Temporal Workflow 输入。

Workflow 启动后调用 `LoadRunSnapshotActivity` 获取不可变 SOP 图、版本、节点配置和输入引用。Activity 的返回值会进入 Temporal 历史，因此 Workflow Replay 时可以复现该输入。所有数据库、模型、GitLab、对象存储和脚本操作均放到 Activity。

Workflow 核心逻辑：

1. 读取固定 SOP 快照。
2. 根据拓扑与条件选择可执行节点。
3. 创建节点执行投影（幂等）。
4. 调用对应 Activity。
5. 检查标准输出、Schema、质量门禁及 Artifact 引用。
6. 满足出口条件则推进；不满足则按失败策略重试、阻断或等待人工。
7. Human Gate 节点持久化审批请求，然后等待授权 Signal。
8. 将终态写入业务投影，结束 Workflow。

### 2.3 Workflow 确定性要求

Workflow 代码禁止直接：

- 调用 `RestTemplate`、`WebClient`、模型 SDK 或 GitLab API。
- 直接查询 PostgreSQL、Redis、MinIO。
- 读取系统时钟、随机数或环境变量来决定流程分支。
- 执行 Shell、读写本地文件。
- 在 Workflow 线程中运行长耗时业务逻辑。

上述操作必须位于 Activity。Workflow 中的时间和计时使用 Temporal Workflow API；流程分支所依赖的动态结果通过 Activity 返回值或 Signal 输入进入 History。

### 2.4 人工门禁的可靠交互

审批决策流程必须是：

1. API 校验当前登录用户、组织、项目、审批权限和审批状态。
2. 在一个 PostgreSQL 事务中锁定 `fc_approval`，写入决策人、决策动作、意见、产物快照和 `decided_at`，同时插入 Outbox 事件。
3. 事务提交后，由 Outbox Dispatcher 向对应 Temporal Workflow 发送审批 Signal。
4. Workflow 收到 Signal 后验证 Signal 中的 `approvalId` 和 `decisionVersion`，再通过 Activity 读取审批业务记录确认它已提交且有效。
5. Workflow 推进或打回。重复 Signal 不会重复审批，因为审批记录和 Signal 均按 ID/版本幂等。

**严禁** Workflow 自己写审批记录或把一个未持久化的浏览器请求当成审批完成。审批 API 不能在事务提交前向 Temporal 发 Signal。

### 2.5 Outbox 与状态投影

- `fc_outbox_event` 与业务实体在同一数据库事务内写入。
- Dispatcher 通过 `FOR UPDATE SKIP LOCKED` 抢占待发送事件，使用 lease/超时回收避免任务永久卡住。
- 每个事件具有唯一 ID；消费端以事件 ID 做幂等。
- Temporal Workflow ID 使用 `forgecore-run-{runId}`，保证相同业务运行不会重复创建不同 Workflow。
- Workflow 启动成功后写入 `temporal_workflow_id`、`temporal_run_id`。
- Activity 更新 `workflow_run`、`node_execution` 等查询投影时采用版本号/状态迁移条件更新，不能无条件覆盖更晚状态。
- 定期运行 reconciler，对比 PostgreSQL 运行投影与 Temporal Describe Workflow 结果，修复暂时性不一致并产生审计事件。

### 2.6 重试、超时和幂等

Temporal Activity 可以因为 Worker 崩溃、Start-to-Close 超时等场景重新执行。Activity 对外部系统的副作用必须幂等：

| Activity | 幂等键建议 | 设计 |
|---|---|---|
| 创建审批 | `runId:nodeKey:iteration` | 数据库唯一约束，重复返回既有审批 |
| 调用模型 | `attemptId` | 若供应商支持 request id 则传入；否则保存请求摘要与结果，避免自动无限重试 |
| 创建 Git 分支 | `repoId:runId:branchName` | 先查询分支是否存在，再核对基准 SHA |
| 创建 MR | `repoId:sourceBranch:targetBranch:runId` | 先查已有 MR，再创建；保存 MR IID |
| 触发 Pipeline | `deliveryId:commitSha` | 保存 pipeline id，回调事件去重 |
| 上传 Artifact | `artifactId:versionNo:checksum` | 对象 key 确定化并校验 checksum |
| 执行脚本/测试 | `runId:nodeKey:attemptNo` | 独立工作目录，输出以 attempt 为单位保存 |

建议为不同 Activity 设置明确的 `ScheduleToStartTimeout`、`StartToCloseTimeout`、`HeartbeatTimeout`、`RetryOptions`；模型调用与 CLI 执行必须配置最大尝试次数和预算上限。不要沿用 Temporal 默认的无限重试语义作为业务默认值。

### 2.7 SOP 节点类型和上线顺序

| 节点 | V1.0 | 说明 |
|---|---:|---|
| Start / End | 必须 | 唯一入口和终点 |
| Agent | 必须 | 绑定固定 Agent 版本和输入输出 Schema |
| Human Gate | 必须 | 人工批准/打回/补充意见 |
| Script | 必须 | 只能执行管理员发布的静态命令模板 |
| Git | 必须 | 受限 Git 操作 |
| Build / Test | 必须 | 通过 GitLab CI 或受控执行器完成 |
| Quality Gate | 必须 | 根据确定性规则判断是否阻断 |
| Condition | V1.1 | 只允许受控表达式，不执行任意脚本 |
| Parallel / Join | V1.1 | 并发上限、失败策略和汇合规则必须明确 |
| Subflow | V1.2 | 子流程版本必须锁定 |
| Loop | V1.2 | 必须定义最大迭代次数、总预算和退出条件 |
| Browser | V1.2 | 独立权限和网络沙箱，不作为任意网页访问通道 |

### 2.8 状态定义

**Run 状态**：`created`、`queued`、`running`、`waiting_approval`、`paused`、`blocked`、`failed`、`completed`、`cancelled`、`terminated`。

**Node 状态**：`pending`、`ready`、`running`、`waiting_approval`、`succeeded`、`failed`、`skipped`、`cancelled`、`blocked`。

**状态迁移**必须由后端领域服务校验。前端不能直接 PATCH 状态字段；只能调用 pause/resume/cancel/approval 等命令接口。

---

## 3. Agent 与执行器架构

### 3.1 Agent 不是独立的系统进程

Agent 定义由岗位职责、提示词版本、模型策略、工具白名单、知识范围、输入输出 Schema、预算和执行器类型组成。Agent Version 发布后不可原地修改，运行中的任务始终绑定创建时的 Agent 版本。

### 3.2 统一执行器接口

```java
public interface AgentExecutor {
    ExecutorType type();
    ExecutionHandle submit(AgentExecutionRequest request);
    ExecutionSnapshot getStatus(String executionId);
    void cancel(String executionId, CancellationReason reason);
}

public record AgentExecutionRequest(
    UUID executionId,
    UUID organizationId,
    UUID projectId,
    UUID runId,
    UUID nodeExecutionId,
    String agentCode,
    int agentVersion,
    String modelCode,
    String promptRef,
    Map<String, Object> input,
    WorkspaceRef workspace,
    ToolGrantSet toolGrants,
    ExecutionBudget budget,
    String idempotencyKey
) {}
```

`submit` 不应把长执行绑定到 API HTTP 线程。它返回执行句柄，Activity Worker 通过轮询、回调或 CLI 进程状态查询获得结果。生产实现需对日志做脱敏并限制大小。

### 3.3 API Adapter

负责：

- 统一 OpenAI-compatible、Anthropic 风格和企业自部署模型协议。
- Provider/Model 能力探测、超时、限流、熔断和用量采集。
- 结构化输出模式和 JSON Schema 校验。
- 上下文裁剪、Artifact 引用传递和敏感字段脱敏。
- 模型选择由策略配置决定，不能让 Agent 任意更换供应商或绕开数据策略。

模型 API 的原始请求/响应不得无差别写入审计日志。只保存必要摘要、引用、Token、费用、模型标识和请求 Trace ID；敏感数据按策略脱敏。

### 3.4 CLI Adapter

CLI Adapter 负责在隔离执行 Pod 中运行指定的编码 Agent CLI：

1. 按项目仓库、运行 ID 和 attempt ID 创建独立 workspace。
2. 以只读方式挂载 SOP/项目规则；仓库 workspace 可写。
3. 短时凭据只通过受控 Secret Volume 或内存文件注入，禁止进命令行参数和日志。
4. 启动固定镜像中的固定 CLI 二进制；用户输入不能拼接成宿主机 Shell 命令。
5. 限制 CPU、内存、磁盘、PID、执行时间、文件访问和网络访问。
6. 默认拒绝公网和任意内网访问，仅允许 GitLab、模型代理、制品存储等白名单目的地。
7. 输出结构化 JSON 结果、Git Diff、测试日志和 Artifact 引用。
8. 取消运行时发送终止信号并清理临时资源。

Agent 不能获得 Kubernetes API Token、宿主机目录、Docker Socket、数据库密码或平台管理员凭据。

### 3.5 Tool Gateway

所有工具调用经过 Tool Gateway 鉴权和审计。一个工具至少声明：

- tool_code / version。
- 输入 JSON Schema。
- 允许的项目/仓库/环境范围。
- 读/写/执行权限。
- 风险等级。
- 是否需要人工确认。
- 网络出口策略。
- 超时、速率、预算和结果大小限制。

MCP 工具作为 Tool Gateway 的一种适配类型，不允许直接把任意 MCP Server 暴露给 Agent。

---

## 4. GitLab 集成设计

### 4.1 集成方式

- **Git 数据面**：通过 Git CLI 执行 clone/fetch/checkout/branch/commit/push/diff。
- **GitLab 控制面**：通过 GitLab REST API 查询项目、分支、MR、Pipeline、状态和 Webhook。
- **质量门禁**：优先由 GitLab CI Pipeline 执行构建、测试、安全扫描；ForgeCore 负责发起、等待、汇总和判断。
- **交付策略**：ForgeCore 可以创建源分支和 MR，但不能默认合并受保护分支。生产发布必须通过独立审批和 GitLab protected environment / protected branch 约束。

### 4.2 凭据策略

1. 首选 GitLab Self-Managed Project Access Token，按仓库/项目最小授权。
2. 代码拉取使用只读仓库权限；推送分支才授予写仓库权限；MR 管理 API 需要时再授予相应 API scope。
3. 不建议用员工个人 PAT 作为长期平台凭据。
4. Token 只保存在 Vault/KMS/企业 Secret Manager，数据库仅保存 `credential_secret_ref`。
5. 设置过期日期、轮换提醒、禁用和撤销流程。
6. 对创建 MR 的机器人身份授予 Developer 或满足必要动作的最低角色，不授予 Owner。

GitLab 官方文档说明 Project Access Token 可限制到单个项目，并可配置 `read_repository`、`write_repository`、`read_api`、`api` 等 Scope；`api` 的权限更广，因此应按操作拆分凭据，而不是默认给予全 API 权限。

### 4.3 标准交付流程

1. 读取绑定仓库默认分支当前 SHA。
2. 创建 `forgecore/{requirementKey}/{runShortId}` 分支。
3. 在独立 Worktree 中执行编码任务。
4. 检查 Diff、文件白名单和敏感文件变更。
5. Commit 并 Push。
6. 创建 MR，描述包含需求、任务、质量报告和 ForgeCore 运行链接。
7. 触发或等待 GitLab Pipeline。
8. 接收 Pipeline Webhook 并校验 Token/签名与事件 UUID。
9. 等待 MR 可合并状态和 required checks 更新。
10. 人工合并，或由独立的 GitLab 审批策略完成；ForgeCore 不自行绕过保护规则。

GitLab 的 MR mergeability 状态可能异步更新，集成层必须轮询或订阅 Webhook，并对事件重复投递去重，不应在创建 MR 后立即假设已可合并。

### 4.4 Webhook 安全

- webhook secret 与 GitLab Token 分开管理。
- 校验 `X-Gitlab-Token` 或部署版本支持的签名验证机制。
- 对 `X-Gitlab-Event-UUID` 做去重。
- 对允许的 GitLab instance、project ID、事件类型做白名单校验。
- Webhook 处理先落库再异步处理，快速返回 202。
- 不信任 webhook body 中的任意 URL、脚本或命令。

---

## 5. 数据架构与数据治理

### 5.1 数据库策略

- PostgreSQL 16+ 作为 ForgeCore 应用主库。
- Temporal Persistence 使用独立数据库（小规模可在独立数据库实例/独立数据库名上共享 PostgreSQL 集群，但必须独立角色、连接池和备份策略）。
- 不把 Temporal 内部表放入 `forgecore` Schema。
- JSONB 用于 SOP 节点配置、Agent 参数、运行快照和灵活元数据；用户、审批、运行、版本、审计等核心关系仍使用关系表和约束。
- 大文件和大文本放对象存储，数据库保存 URI、checksum、MIME、大小和权限元数据。
- 通过 Flyway 管理版本化迁移，禁止直接在生产手工改表。

### 5.2 核心数据实体

| 领域 | 核心表 | 说明 |
|---|---|---|
| 组织权限 | `fc_organization`、`fc_user`、`fc_role`、`fc_permission`、`fc_user_role` | 组织、用户、角色和权限 |
| 项目仓库 | `fc_project`、`fc_repository`、`fc_project_member` | 项目和 GitLab 连接 |
| AI 平台 | `fc_model_provider`、`fc_model_config`、`fc_agent_definition`、`fc_agent_version`、`fc_tool_definition` | 模型、Agent、工具 |
| SOP | `fc_workflow_definition`、`fc_workflow_version`、`fc_workflow_node`、`fc_workflow_edge` | 流程图和不可变版本 |
| 需求 | `fc_requirement`、`fc_requirement_version` | 需求及版本 |
| 任务资产 | `fc_development_task`、`fc_task_dependency`、`fc_artifact` | 任务依赖和产物版本 |
| 运行治理 | `fc_workflow_run`、`fc_node_execution`、`fc_execution_attempt` | 运行、节点、尝试 |
| 人工审批 | `fc_approval` | 审批决策和产物快照 |
| 质量测试 | `fc_quality_rule`、`fc_quality_check`、`fc_test_case`、`fc_test_execution` | 质量规则和测试结果 |
| 交付 | `fc_deployment_environment`、`fc_delivery` | MR、Pipeline、环境和发布 |
| 知识 | `fc_knowledge_document`、`fc_knowledge_chunk` | 文档元数据及分块 |
| 治理支撑 | `fc_audit_event`、`fc_outbox_event`、`fc_idempotency_record`、`fc_model_usage`、`fc_notification` | 审计、可靠事件、费用和通知 |

### 5.3 多组织隔离

所有组织数据表带 `organization_id`。应用层每个请求从可信认证上下文解析组织 ID，禁止信任前端传来的 `organizationId`。PostgreSQL Row Level Security（RLS）作为纵深防御：事务开始时在同一 JDBC 事务连接执行 `SELECT set_config('forgecore.org_id', :orgId, true)`（等价于事务级 `SET LOCAL`），策略按 `organization_id` 过滤。

重要实施要求：

- 应用连接账号不得是表 Owner、Superuser 或带 `BYPASSRLS`。
- 迁移账号与运行账号分离。
- 连接池必须在事务内设置并自动清理 `SET LOCAL`，防止连接复用时组织上下文泄漏。
- `fc_permission` 是全局权限字典，不带 `organization_id`；应用角色只需读取。
- 组织开通/首个管理员初始化由单独的受控 Bootstrap 管理流程执行；普通业务 API 不允许创建或切换组织上下文。
- 服务层在写入关联关系时必须校验关联实体属于同一组织；RLS 主要保护读取和写入边界，但不能代替跨实体组织一致性校验。
- 后端查询仍必须显式带项目授权校验，RLS 不能取代业务授权。

### 5.4 版本不可变

以下对象发布后不可原地覆盖：

- Agent Version。
- Workflow/SOP Version。
- Requirement Version。
- Artifact Version。
- 运行时 `spec_snapshot`。

更新必须创建新版本。运行记录固定绑定 SOP 版本和 Agent 版本，历史运行不随配置编辑而改变。

### 5.5 Artifact 规范

推荐对象 key：

```text
org/{orgId}/project/{projectId}/run/{runId}/node/{nodeKey}/artifact/{artifactId}/v{versionNo}/{filename}
```

所有 Artifact 记录：`artifact_type`、`version_no`、`storage_uri`、`checksum`、`content_type`、`file_size_bytes`、`source_node_key`、`created_by_type`、`created_by`。下载通过后端鉴权后生成短有效期 Signed URL；不要把对象存储永久凭据或 bucket 公开给前端。

### 5.6 审计事件

`fc_audit_event` 采用追加写入。普通 API 运行账号只允许 INSERT/SELECT，不授予 UPDATE/DELETE。审计快照应保存变更前后必要字段，但必须脱敏 Token、密码、Cookie、完整提示词中的敏感业务数据。

---

## 6. 后端工程结构

建议 Maven 多模块、领域分包；API 和 Worker 是不同 Boot 应用，业务领域规则放在共享模块。

```text
backend/
├── pom.xml                         # parent、dependencyManagement、pluginManagement
├── forgecore-shared/               # Result、错误码、时钟、Trace、通用值对象
├── forgecore-domain/                # 聚合、实体、领域服务、领域事件、Repository 接口
│   └── src/main/java/com/company/forgecore/domain/
│       ├── organization/
│       ├── identity/
│       ├── project/
│       ├── requirement/
│       ├── artifact/
│       ├── agent/
│       ├── workflow/
│       ├── run/
│       ├── approval/
│       ├── quality/
│       └── delivery/
├── forgecore-application/            # 用例、Command/Query、事务边界、权限策略
│   └── src/main/java/com/company/forgecore/application/
│       ├── project/
│       ├── requirement/
│       ├── workflow/
│       ├── run/
│       ├── approval/
│       └── delivery/
├── forgecore-infrastructure-persistence/ # JPA/JDBC、Flyway、RLS Context、Outbox
├── forgecore-infrastructure-gitlab/      # GitLab REST、Git CLI、Webhook
├── forgecore-infrastructure-model/       # Provider adapters、模型路由、Token 计量
├── forgecore-infrastructure-executor/    # CLI/API/Script/Build/Test 执行器
├── forgecore-infrastructure-storage/     # MinIO/S3 Artifact 实现
├── forgecore-infrastructure-security/    # OIDC、RBAC、Vault/KMS、脱敏
├── forgecore-temporal-workflows/         # Workflow 接口和确定性 Workflow 实现
├── forgecore-temporal-activities/        # Activity 接口/实现、Task Queue 注册
├── forgecore-app-api/                    # Spring Boot API 启动模块
├── forgecore-app-worker/                 # Temporal Worker 启动模块
├── forgecore-app-dispatcher/             # Outbox dispatcher 启动模块
└── src/test/                             # 如使用聚合测试模块，保留契约/架构测试
```

### 6.1 推荐后端基础依赖

- Spring Boot Web / Validation / Actuator。
- Spring Security OAuth2 Resource Server。
- MyBatis Spring Boot Starter + Spring JDBC。
- Flyway PostgreSQL。
- PostgreSQL JDBC Driver。
- Temporal Java SDK（按 Temporal Server 版本矩阵锁定）。
- Jackson、Micrometer、OpenTelemetry Java Agent/Starter。
- Testcontainers、JUnit 5、WireMock/MockWebServer。

业务 Schema 以 Flyway SQL 为唯一权威；禁止在生产开启 ORM 自动 DDL。RLS 需要在同一 JDBC 事务连接上执行 `SELECT set_config('forgecore.org_id', :orgId, true)`，不能依赖连接池级永久 `SET`。

### 6.2 依赖方向

```text
app-api -----------┐
app-worker --------┼--> application --> domain
app-dispatcher ---┘        ^              ^
                           |              |
infrastructure-* ----------┴--------------┘
workflow/activities ----> application ports + temporal sdk adapters
```

- `domain` 不依赖 Spring、Temporal SDK、GitLab SDK、JPA。
- `application` 定义用例和 Port，不直接依赖具体外部实现。
- `infrastructure` 实现 Repository、Model、GitLab、Storage、Executor 等 Port。
- `app-api` 和 `app-worker` 负责装配依赖。
- Temporal Workflow 实现必须保持 Deterministic；具体 Activity 实现负责 IO。

### 6.3 后端包命名示例

```text
com.company.forgecore
├── api
│   ├── controller
│   ├── request
│   ├── response
│   ├── advice
│   └── security
├── application
│   ├── command
│   ├── query
│   ├── service
│   └── port
├── domain
│   ├── model
│   ├── event
│   ├── policy
│   └── exception
├── infrastructure
│   ├── persistence
│   ├── gitlab
│   ├── model
│   ├── executor
│   ├── storage
│   └── secret
├── temporal
│   ├── workflow
│   ├── activity
│   ├── signal
│   └── worker
└── bootstrap
```

---

## 7. 前端工程结构（Vue 3）

采用 pnpm workspace + Vue 3 + TypeScript + Vite。前端作为独立 SPA 部署，由 Nginx 提供静态资源和 `/api` 反向代理，不引入 SSR，除非未来确有公开 SEO 页面需求。

**核心工程约束**：统一使用 Vue 3 Composition API 和 `<script setup lang="ts">`；页面使用 `.vue` 单文件组件；路由按页面懒加载；后端数据状态由 TanStack Vue Query 管理，Pinia 只保存用户会话、工作区选择、编辑器 UI 等客户端状态，禁止把服务端业务数据重复复制到 Pinia 形成双缓存。

```text
frontend/
├── package.json
├── pnpm-workspace.yaml
├── pnpm-lock.yaml
├── vite.config.ts
├── tsconfig.json
├── eslint.config.js
├── apps/
│   └── console/
│       ├── index.html
│       └── src/
│           ├── main.ts                 # createApp、Pinia、Router、VueQueryPlugin
│           ├── App.vue
│           ├── app/
│           │   ├── providers/          # 全局插件、错误处理、主题
│           │   ├── layouts/            # 主布局、登录布局
│           │   ├── router/             # Vue Router 路由和守卫
│           │   └── directives/         # v-permission 等界面指令（非安全边界）
│           ├── pages/
│           │   ├── dashboard/
│           │   ├── projects/
│           │   ├── requirements/
│           │   ├── product-design/
│           │   ├── ui-design/
│           │   ├── architecture/
│           │   ├── workflow-list/
│           │   ├── workflow-editor/
│           │   ├── run-monitor/
│           │   ├── approvals/
│           │   ├── agents/
│           │   ├── quality/
│           │   ├── delivery/
│           │   └── administration/
│           ├── features/               # 按业务用例组织的组合逻辑和复合组件
│           ├── components/             # 通用展示组件
│           ├── composables/            # 可复用组合式逻辑
│           ├── services/               # API、SSE、文件下载等基础服务
│           ├── stores/                 # Pinia：仅客户端/界面状态
│           ├── styles/                 # Design Token、主题、全局样式
│           ├── types/
│           └── test/
├── packages/
│   ├── api-client/                    # 由 openapi.yaml 生成，禁止手工修改生成文件
│   ├── contracts/                     # SOP JSON Schema、前端领域契约
│   ├── ui/                             # ForgeCore Design System 与共享组件
│   ├── workflow-canvas/                # Vue Flow 自定义节点、边、图编辑器和校验提示
│   └── utils/
└── e2e/                                # Playwright 端到端测试
```

### 7.1 前端技术规范

| 领域 | 选型 | 约束/用途 |
|---|---|---|
| Framework | Vue 3.5.27+ + TypeScript | Composition API、`<script setup lang="ts">`、SFC |
| Build | Vite + `@vitejs/plugin-vue` | 开发和生产构建；生产构建必须运行类型检查 |
| Type Check | `vue-tsc` | 检查 `.vue` 模板和 TypeScript 类型，不能只运行 `tsc` |
| Package Manager | pnpm | workspace、lockfile 固定、离线镜像缓存 |
| UI | Ant Design Vue | 企业管理界面、表格、表单、弹窗、反馈组件 |
| Workflow Canvas | Vue Flow 2：`@xyflow/vue` | SOP 节点、边、缩放、拖拽、自定义节点和 MiniMap |
| Server State | `@tanstack/vue-query` | API 缓存、分页、轮询、失效和异步状态同步 |
| Client/UI State | Pinia | 当前项目、界面偏好、编辑器临时状态；不代替服务端缓存 |
| Form & Validation | `vee-validate` + `@vee-validate/zod` + Zod | 表单校验和共享契约校验 |
| Router | Vue Router 4 | 路由、懒加载、导航守卫 |
| API Client | `openapi-typescript` + `openapi-fetch` | 从 `openapi.yaml` 生成类型化客户端；禁止前端重复定义 DTO |
| Code Preview | Monaco Editor | Diff、日志、JSON/YAML、代码预览 |
| Diagram | Mermaid + Vue Flow | 架构图、ERD、流程设计 |
| Charts | ECharts | 运行监控、成本和研发效能图表 |
| Unit/Component | Vitest + `@vue/test-utils` | 组件、composable、权限展示和表单测试 |
| E2E | Playwright | 关键业务链路、审批、流程编辑和回归测试 |
| Lint/Format | ESLint + Prettier | 统一代码规范和 CI 检查 |

**Vue Flow 依赖特别说明**：当前 Vue Flow 2 使用包名 `@xyflow/vue`，不应在新项目中继续使用已迁移/弃用的 `@vue-flow/core`。Vue Flow 2 官方迁移说明列出的最低条件为 Vue `>=3.5.27` 和 `@vueuse/core` v14，因此前端基线将 Vue 3.5.27 作为最低版本；项目实际构建时仍须在 `pnpm-lock.yaml` 锁定经过 CI 验证的精确版本。不要在架构文档中仅写 `latest`。

### 7.2 前端设计与工程原则

- 页面组件使用 Composition API，优先采用 `<script setup lang="ts">`；禁止在同一模块混用多套状态管理方案。
- 路由页面只编排功能，不承载大段 API、业务规则和流程图校验逻辑；业务逻辑沉淀到 `features/` 与 `composables/`。
- 服务端数据统一走 TanStack Vue Query；Pinia 只维护客户端状态。Query Cache 不得被复制进 Pinia。
- API 类型和 DTO 从 OpenAPI 生成；请求拦截器统一注入认证信息、Trace ID 和 Idempotency-Key（适用时）。
- SOP 编辑器采用 Vue Flow 作为画布组件，节点配置表单独立实现；画布只编辑本地草稿，最终合法性以服务端 SOP Validator 结果为准。
- SOP 节点、边和视口状态需要区分：业务定义（节点/边）可提交保存；纯 UI 视口状态不应作为业务流程语义的一部分。
- Human Gate 页面只提交审批命令，不直接修改运行状态；后端负责授权、状态校验、持久化审批和可靠 Signal 投递。
- 前端隐藏按钮不是权限；每个 API 都必须在后端重新校验。
- 实时状态优先 SSE；只有确需双向通信时才使用 WebSocket。断线后依靠运行 ID 重新拉取投影状态。
- 产物预览通过后端临时签名 URL；短链接过期后允许重新获取。
- 所有长任务操作返回 `202 Accepted` + `runId`，前端通过 SSE 或轮询读取投影。
- 构建流水线必须执行 `vue-tsc --noEmit`、ESLint、Vitest 和生产构建；`vite build` 本身不能替代类型检查。

### 7.3 前端初始化命令基线

```bash
# 在内网开发机执行；首次从外部同步依赖后应通过公司 npm/pnpm 代理或离线制品库
mkdir -p frontend/apps
cd frontend
pnpm create vue@latest apps/console

# 在 frontend/pnpm-workspace.yaml 纳入 apps/* 与 packages/*
# 依赖添加到 console 包；具体包名以生成后的 package.json 为准
cd apps/console
pnpm add ant-design-vue pinia vue-router @tanstack/vue-query
pnpm add @xyflow/vue @vueuse/core
pnpm add vee-validate @vee-validate/zod zod
pnpm add echarts vue-echarts monaco-editor mermaid
pnpm add openapi-fetch
pnpm add -D openapi-typescript vite typescript vue-tsc
pnpm add -D vitest @vue/test-utils jsdom @playwright/test
pnpm add -D eslint prettier

# 在 frontend 根目录执行类型检查、单测、E2E、构建
cd ../..
pnpm exec vue-tsc -p apps/console/tsconfig.json --noEmit
pnpm exec vitest run
pnpm exec playwright test
pnpm --filter <console-package> build
```

实际初始化时由项目脚手架选择 Vue Router、Pinia、Vitest、ESLint 等基础选项；上述命令表达依赖基线，不要求重复安装脚手架已加入的包。生产环境依赖须通过内网 npm Registry/制品代理，锁定精确版本和完整性校验。

### 7.4 前端交付与验收

- 登录、组织切换、项目选择和 RBAC 页面展示正常；越权 API 仍由后端拦截。
- 需求、PRD、Artifact 的列表、详情、版本和预览页面可用。
- SOP 编辑器能创建、编辑、连接节点、配置节点、保存草稿、查看服务端校验问题和发布状态。
- 运行监控能呈现节点状态、重试、等待审批、事件、日志和产物。
- 审批工作台能通过、打回并填写反馈；重复提交有幂等保护。
- Vue 单元/组件测试、类型检查、E2E 和生产构建纳入 GitLab CI 阻断条件。

## 8. API 契约与错误约定

完整 OpenAPI 3.1 定义见随文档交付的 `openapi.yaml`。以下是接口规则和主要资源边界。

### 8.1 API 规范

- Base Path：`/api/v1`。
- JSON：UTF-8；时间统一 ISO-8601 UTC。
- 身份：Bearer JWT，由企业 OIDC Provider 签发。
- 组织/项目：由服务端从认证上下文和资源关系解析，不能信任请求体中的组织权限声明。
- 分页：`page` 从 0 开始，默认 `size=20`，最大 100。
- 幂等：创建运行、创建 PR、审批决策、外部副作用接口必须携带 `Idempotency-Key`。
- 错误：统一 `application/problem+json`。
- 版本：破坏性契约变化使用 `/api/v2`；向后兼容字段新增不升主版本。
- 请求 Trace：所有请求返回 `X-Trace-Id`；异步任务继续携带 `correlationId`。

### 8.2 核心 API 清单

| 领域 | Method | Path | 用途 |
|---|---|---|---|
| 项目 | GET/POST | `/projects` | 项目列表/创建 |
| 项目 | GET/PATCH | `/projects/{projectId}` | 项目详情/修改 |
| 仓库 | GET/POST | `/projects/{projectId}/repositories` | 仓库绑定 |
| 需求 | GET/POST | `/requirements` | 查询/提交需求 |
| 需求 | GET/POST | `/requirements/{id}/versions` | 需求版本 |
| 需求 | POST | `/requirements/{id}/analyze` | 发起 AI 分析 |
| 产物 | GET | `/artifacts/{artifactId}` | 产物元数据及临时下载地址 |
| Agent | GET/POST | `/agents` | Agent 定义 |
| Agent | GET/POST | `/agents/{id}/versions` | Agent 不可变版本 |
| SOP | GET/POST | `/workflows` | SOP 定义 |
| SOP | GET/POST | `/workflows/{id}/versions` | SOP 草稿版本 |
| SOP | POST | `/workflow-versions/{id}/validate` | 图结构/Schema/权限校验 |
| SOP | POST | `/workflow-versions/{id}/publish` | 发布 SOP |
| 运行 | GET/POST | `/runs` | 查询/创建运行 |
| 运行 | GET | `/runs/{id}` | 运行详情 |
| 运行 | POST | `/runs/{id}/pause` | 请求暂停 |
| 运行 | POST | `/runs/{id}/resume` | 恢复运行 |
| 运行 | POST | `/runs/{id}/cancel` | 取消运行 |
| 运行 | GET | `/runs/{id}/nodes` | 节点状态 |
| 运行 | GET | `/runs/{id}/events` | 事件时间线 |
| 审批 | GET | `/approvals/pending` | 当前用户待审批 |
| 审批 | POST | `/approvals/{id}/decide` | 人工审批 |
| 质量 | GET | `/runs/{id}/quality` | 质量报告 |
| 交付 | POST | `/runs/{id}/deliveries` | 创建 GitLab MR 交付 |
| 交付 | GET | `/deliveries/{id}` | MR/Pipeline/部署状态 |
| 集成 | POST | `/webhooks/gitlab` | GitLab Webhook |

### 8.3 创建运行请求示例

```http
POST /api/v1/runs
Authorization: Bearer <JWT>
Idempotency-Key: 9c60d4cb-3cae-4d9a-9c8c-b5f2c07eaf13
Content-Type: application/json
```

```json
{
  "projectId": "7fdbb0cf-fc2d-4c9a-9d6e-0c37e1714b38",
  "workflowVersionId": "2c3113ac-0551-4d39-93e0-3a76b1498268",
  "requirementId": "d0d22c0b-f843-40b0-8940-e9668b9d42dd",
  "displayName": "新增订单异常处理功能",
  "input": {
    "businessGoal": "减少订单异常人工处理时间",
    "acceptanceCriteria": ["异常订单可筛选", "操作有审计记录"]
  },
  "selectedRepositories": ["6d7d958d-c110-444a-90a9-a2fb8c261bd5"]
}
```

响应：

```json
{
  "runId": "18e33a8f-cc29-4a6b-a0f5-e8a1c631d98d",
  "temporalWorkflowId": "forgecore-run-18e33a8f-cc29-4a6b-a0f5-e8a1c631d98d",
  "status": "queued",
  "acceptedAt": "2026-12-21T06:00:00Z"
}
```

### 8.4 人工审批请求示例

```http
POST /api/v1/approvals/{approvalId}/decide
Idempotency-Key: 4ff3ec0f-...
```

```json
{
  "decision": "request_changes",
  "comment": "订单异常页面缺少批量处理的二次确认。",
  "feedbackTargetNodeKey": "frontend_development",
  "feedback": "增加批量处理二次确认弹窗，并补充取消和失败状态。"
}
```

只有授权用户可以审批。若用户选择打回，`feedbackTargetNodeKey` 必须是 SOP 定义允许的打回目标节点；不能由前端任意指定任意节点。响应成功代表“审批事实已持久化并进入可靠投递队列”，不代表 Temporal 已瞬间消费该 Signal。

### 8.5 错误码

| HTTP | Code | 说明 |
|---|---|---|
| 400 | `INVALID_REQUEST` | 请求格式错误 |
| 401 | `UNAUTHENTICATED` | 未登录或 Token 失效 |
| 403 | `PERMISSION_DENIED` | 无操作权限 |
| 404 | `RESOURCE_NOT_FOUND` | 资源不存在或不可见 |
| 409 | `STATE_CONFLICT` | 状态不允许该动作 |
| 409 | `IDEMPOTENCY_CONFLICT` | 相同幂等键对应不同请求 |
| 422 | `SCHEMA_VALIDATION_FAILED` | SOP/Agent/产物 Schema 校验失败 |
| 429 | `RATE_LIMITED` | 限流或预算限制 |
| 502 | `DEPENDENCY_UNAVAILABLE` | GitLab/模型/外部依赖不可用 |
| 503 | `EXECUTION_CAPACITY_EXHAUSTED` | Worker/并发容量不足 |
| 504 | `DEPENDENCY_TIMEOUT` | 外部依赖超时 |

---

## 9. 部署架构（公司内网私有化）

### 9.1 推荐网络分区

```mermaid
flowchart TB
  subgraph USER[用户访问区]
    B[Browser]
  end
  subgraph CONTROL[平台控制区]
    ING[Internal Ingress / WAF]
    WEB[Web]
    API[API x2]
    WF[Temporal Workflow Worker]
    DIS[Outbox Dispatcher]
  end
  subgraph DATA[数据区]
    PG[(ForgeCore PostgreSQL)]
    TPG[(Temporal DB / Visibility DB)]
    S3[(MinIO / S3)]
    SEC[Vault / KMS]
  end
  subgraph EXEC[受控执行区]
    AW[Activity Worker]
    POD[Ephemeral Agent/Test Jobs]
    PROXY[Egress Proxy]
  end
  subgraph EXT[企业内部依赖区]
    GL[GitLab]
    CI[GitLab Runner]
    LLM[Approved Model Endpoint]
  end
  B --> ING --> WEB
  ING --> API
  API --> PG
  API --> S3
  API --> SEC
  DIS --> PG
  DIS --> WF
  WF --> TPG
  WF --> AW
  AW --> POD
  POD --> S3
  POD --> PROXY
  PROXY --> GL
  PROXY --> LLM
  API --> GL
  GL --> CI
  GL --> API
```

### 9.2 环境划分

至少建立四套环境：

- `local`：开发者本地，Temporal CLI Dev Server、Testcontainers、Mock GitLab/模型。
- `dev`：共享开发环境，可运行试验 SOP，不存真实生产凭据。
- `staging`：与生产近似，验证升级、数据库迁移、GitLab Webhook、质量门禁和回滚。
- `prod`：正式内网环境，开启 SSO、RLS、密钥管理、审计、备份和执行隔离。

不同环境使用不同数据库、Bucket、Temporal Namespace/Cluster 配置、GitLab Token 和模型 Secret。

### 9.3 小规模生产拓扑

面向 10–50 人，推荐先部署在公司内网 Kubernetes（已有标准集群优先；没有时评估 RKE2/K3s），控制面和 Agent 执行面使用不同 Node Pool。

**控制面建议起始资源（估算，需按实际压测调整）**：

| 组件 | 副本 | 单副本初始 requests | 说明 |
|---|---:|---:|---|
| Web | 2 | 0.25 vCPU / 256Mi | 静态资源 |
| API | 2 | 1 vCPU / 2Gi | 无长耗时 AI 执行 |
| Workflow Worker | 2 | 1 vCPU / 2Gi | 以确定性编排为主 |
| Dispatcher | 2 | 0.5 vCPU / 1Gi | 数据库租约 + 幂等 |
| Activity Worker | 2–4 | 1 vCPU / 2Gi | 按 Task Queue 扩容 |
| Temporal Server | 初期 1 | 2–4 vCPU / 4–8Gi | 小规模模式；无服务级 HA |
| Temporal UI | 1 | 0.25 vCPU / 512Mi | 仅内网管理网可访问 |
| PostgreSQL | 独立 VM/服务 | 4–8 vCPU / 16–32Gi | 应用库与 Temporal 库逻辑隔离 |
| MinIO | 现有服务优先 | 依存储容量规划 | 开启版本控制/备份策略 |

**Agent/测试执行池**独立扩容。建议起步支持 3–5 个并发 Agent/测试执行任务，每个执行 Job 根据项目语言分配 2–4 vCPU、4–8Gi，并设置 namespace ResourceQuota。CLI Agent 与 Build/Test Job 可配置不同资源池。

上述为初始规划值，不是容量保证；必须用实际仓库、实际 Agent CLI、实际测试命令进行持续压测。并发上限由平台配额、Worker 数量和模型供应商限流共同决定。

### 9.4 Temporal 部署级别选择

Temporal 官方提供小规模自托管部署模式：一个 Temporal Server 进程、PostgreSQL 和 Temporal Web UI；工作流状态及 Visibility 存储在 Temporal 独立数据库中。该模式适合小团队可接受短时维护窗口的负载，但 Temporal Server 进程本身没有 HA，停止期间 Workflow 会暂停，恢复后继续。

因此建议：

- **首期内部试运行**：使用小规模 Temporal 自托管模式；Temporal Persistence 数据库独立，启用备份、监控和维护窗口。
- **正式 SLA 要求高于单机容错能力时**：升级为 Temporal 官方推荐的生产部署拓扑，拆分服务角色并按负载扩容；不要只把单进程 Temporal 容器副本数直接改为 2。
- Temporal Server 不得暴露公网；只允许 API/Worker/运维网络访问。
- Temporal UI 只向运维和研发管理员开放。

### 9.5 PostgreSQL 与对象存储

- ForgeCore 应用库和 Temporal Persistence 使用独立数据库、独立账号、独立连接池；负载增长后拆到独立数据库实例。
- PostgreSQL 生产开启 WAL 归档和 PITR，备份恢复必须定期演练。
- 对象存储启用版本控制或对象锁定策略（按成本和合规选用），并做定期备份。
- SQL 审计与运行审计采用不同保留策略。
- Redis 只用于缓存、速率控制等非权威状态；Redis 丢失不能导致工作流不可恢复。

### 9.6 网络访问规则

| 源 | 目标 | 允许用途 | 默认策略 |
|---|---|---|---|
| 用户浏览器 | Ingress | HTTPS 访问 Web/API | 允许公司办公网/VPN |
| Web | API | HTTPS API、SSE | 仅内部服务 |
| API | PostgreSQL | 业务事务 | 允许固定 DB 地址/端口 |
| API/Worker | Temporal Frontend | Workflow Start/Signal/Query | 允许固定 Temporal 地址 |
| Worker/Agent Job | MinIO/S3 | Artifact 上传/下载 | 短期凭据 + Bucket 限定 |
| Worker | Vault/KMS | 获取短期 Secret | 允许固定 Secret 服务 |
| Agent Job | GitLab | Git/REST 操作 | Egress 白名单 |
| Agent Job | Model Proxy | 批准模型推理 | Egress 白名单；按数据分类路由 |
| Temporal UI | 运维终端 | Workflow 诊断 | 运维网/VPN；禁止公网 |

Agent 执行 Pod 默认不能访问 PostgreSQL、Temporal DB、Kubernetes API、其他项目的工作目录和未批准的内网服务。

### 9.7 离线/半离线安装

私有化环境通常需要软件供应链镜像：

- 内部 OCI Registry 镜像缓存：ForgeCore、Temporal、PostgreSQL、MinIO、CLI Agent、Playwright、构建镜像。
- Maven 私服/Nexus/Artifactory：缓存 Maven 依赖。
- npm/pnpm 私服：缓存 NPM 包。
- Helm Chart 仓库和 Kubernetes 镜像包留档。
- SBOM、镜像签名、漏洞扫描和版本清单纳入发布包。
- 模型访问通过企业批准的内网推理服务或受控 Egress Proxy；不能默认允许所有执行 Pod 访问公网。

### 9.8 观测体系

- OpenTelemetry：Trace、Metrics、Logs 统一关联。
- Prometheus：API、Worker、Temporal、PostgreSQL、节点和队列指标。
- Grafana：运行成功率、等待审批时长、队列深度、Agent 费用、执行耗时。
- Loki/ELK：结构化日志；执行日志写对象存储，日志平台保留索引与摘要。
- 每次 run 生成 `correlationId`，贯穿 API、Temporal Workflow、Activity、Agent Pod、GitLab Pipeline。

---

## 10. 安全设计

### 10.1 身份与授权

- 企业 OIDC SSO；JWT 只承载身份和必要声明。
- RBAC + 项目资源授权；必要时补充 ABAC 条件。
- 所有 API 进行服务端鉴权，避免 IDOR。
- 用户、Agent、服务账号使用不同主体类型。
- Agent 执行权限是运行时临时授权的交集：Agent Version Allowlist ∩ SOP Node Grant ∩ Project Policy ∩ Environment Policy。
- 生产发布、受保护分支合并、凭据管理、SOP 发布应分权。
- Agent 不能执行审批 API，也不能冒用当前登录用户身份。

### 10.2 执行容器安全

每个 Agent/Script/Test 执行 Job：

- 非 root 用户运行。
- `allowPrivilegeEscalation: false`。
- `readOnlyRootFilesystem: true`（工作目录单独挂载可写卷）。
- Drop Linux Capabilities。
- seccomp/AppArmor 按集群标准启用。
- 禁止 hostPath、hostNetwork、hostPID、Docker Socket。
- CPU/Memory/Ephemeral Storage/PID 限额。
- 网络策略默认拒绝，按目的地址允许。
- 作业结束后销毁 Pod 和临时 Secret。
- 仓库输入文件、README、注释、测试数据均按不可信内容处理，防止 Prompt Injection 和工具滥用。

### 10.3 Secrets

- 数据库只保存 `secret_ref`。
- Secret 由 Vault/KMS/企业密钥平台保存。
- Worker 在需要时取短期凭据，按执行范围限制。
- 日志、异常栈、模型输入输出过滤 Secret。
- 定期轮换，撤销时同步禁用关联 Repository/Provider。

### 10.4 关键威胁和控制

| 威胁 | 控制 |
|---|---|
| Prompt Injection | 所有仓库/文档/网页内容按不可信数据；工具调用仍经过确定性授权 |
| Agent 越权读写 | 项目、仓库、目录、工具、网络四层授权 |
| 任意 Shell 执行 | 固定工具接口和静态 Script 模板；禁止 Agent 拼接宿主 Shell |
| 数据跨项目泄露 | API 资源校验 + PostgreSQL RLS + 知识检索权限过滤 |
| 自动批准自己产物 | 审批 API 只接受真实用户主体；Agent 身份无 approval 权限 |
| MR 越权合并 | GitLab Protected Branch / Approval Rule；Token 不授予不必要角色 |
| 恶意依赖/构建脚本 | 隔离 Runner、依赖扫描、网络策略、资源限额 |
| 日志泄露凭据 | 结构化脱敏、短期凭据、日志访问授权 |
| 重复事件/任务 | Idempotency-Key、Outbox event ID、GitLab webhook UUID、唯一约束 |

### 10.5 审计保留

审计保留时长需由企业内部制度确定。建议区分：

- 安全审计事件：按公司安全要求留存，防篡改/限制删除。
- Workflow History：按 Temporal Namespace Retention 策略管理，重要结果和 Artifact 引用另行归档。
- 执行日志：热存储短期保留，对象存储较长期归档。
- 模型请求/响应：最小化留存，默认不持久化完整敏感原文。

---

## 11. 质量、测试与验收

### 11.1 测试层级

| 测试层 | 内容 | 工具建议 |
|---|---|---|
| Unit | 领域规则、状态机、SOP 校验器 | JUnit 5、AssertJ |
| Integration | Repository、Outbox、RLS、对象存储 | Testcontainers |
| Temporal | Workflow Replay、Signal、Activity Retry、恢复 | Temporal Test Framework / Test Server |
| API Contract | OpenAPI 契约、错误响应、幂等 | REST Assured / Spring MockMvc |
| Frontend Unit | Vue SFC 组件、表单、权限渲染 | Vitest、Vue Test Utils |
| E2E | 提交需求、审批、运行监控、交付 | Playwright |
| Agent Evaluation | 固定样本、Schema、准确性和工具使用 | 内部 Evaluation Harness |
| Security | 越权、RLS、命令注入、提示词注入 | 自动化安全测试 + 人工红队 |
| Load | API、Temporal 队列、并发 Agent、DB | k6 / Gatling |
| DR | DB 恢复、对象恢复、Temporal 重启 | 演练脚本 |

### 11.2 最低上线质量门槛

- SOP 节点图合法性校验全部通过。
- 发布版本不可变，运行绑定确定版本。
- Human Gate 不可由 Agent 签署或绕过。
- Activity 超时/重试不会产生重复 MR、重复部署等重复副作用。
- Worker 被杀/节点重启后能从持久化状态恢复。
- RLS 测试证明不同组织无法互读写。
- Agent 运行环境不能访问宿主机 Docker Socket/数据库凭据。
- GitLab Protected Branch 策略生效。
- 需求到 PR 的真实项目端到端验收通过。
- 生产发布必须有授权人工审批和回滚方案。

### 11.3 建议初始 SLO

| 指标 | 首期目标 | 说明 |
|---|---:|---|
| 平台月可用性 | 99.5% | 不包括计划维护，按可用性定义统计 |
| 常规 API P95 | ≤500ms | 不包括 AI/文件下载/外部 GitLab 响应 |
| API 错误率 | <1% | 排除明确业务校验拒绝 |
| 核心审计事件持久化 | 100% | 关键操作有事件记录 |
| 门禁绕过成功次数 | 0 | 自动化安全测试和生产监控 |
| Workflow 状态丢失 | 0 | 通过故障演练验证 |
| 运行恢复 | ≤5 分钟恢复调度 | Temporal Service 可用前提下，实际以演练为准 |
| 业务 RPO | ≤15 分钟 | PostgreSQL PITR 目标，需验证备份链路 |
| 业务 RTO | ≤2 小时 | 内网基础设施恢复目标 |

小规模 Temporal 单进程模式不具备 Temporal Server 级 HA；如公司要求跨节点故障无中断，则必须提升 Temporal 部署形态，不能只引用上述平台 SLO。

---

## 12. 开发实施计划与任务拆解

### 12.1 建议团队配置

适合 10–50 名内部用户的初始项目团队建议 5–7 人核心配置：

| 角色 | 人数 | 主要职责 |
|---|---:|---|
| 技术负责人/架构师 | 1 | 架构、技术决策、代码评审、风险治理 |
| 后端工程师 | 2 | Spring Boot、数据模型、Temporal、GitLab 集成 |
| 前端工程师 | 1–2 | Vue 3 管理台、SOP 编辑器、运行与审批页面 |
| AI/Agent 工程师 | 1 | CLI/API Adapter、Prompt/Schema、Agent 评估 |
| QA/测试工程师 | 1 | 自动化、质量门禁、E2E、验收 |
| DevOps/SRE | 0.5–1 | 内网环境、K8s、DB、可观测性、备份恢复 |

可由一人兼任部分职责，但 Agent 执行安全、数据库和审批门禁必须有明确责任人。

### 12.2 阶段计划

| 阶段 | 周期 | 主目标 | 可验收交付物 |
|---|---|---|---|
| P0 技术验证 | 第 1–2 周 | 验证 Spring Boot/Temporal/GitLab/CLI Agent 链路 | 技术 Spike、环境、最小 Run Workflow |
| P1 平台骨架 | 第 3–5 周 | 身份、项目、仓库、Agent、模型和 Artifact | API、数据库迁移、SSO、GitLab 接入 |
| P2 SOP 与运行时 | 第 6–8 周 | SOP 版本、校验、运行、审批、恢复 | 一条缺陷修复 SOP 真实运行 |
| P3 需求与产品设计 | 第 9–11 周 | PRD、原型、UI/架构产物 | 需求到技术方案门禁闭环 |
| P4 编码与测试 | 第 12–16 周 | 前后端 Agent、CI、测试、MR | 完成功能开发并自动测试 |
| P5 部署与交付 | 第 17–19 周 | 测试环境部署、验收、发布审批 | 需求到可部署成品端到端 |
| P6 企业化加固 | 第 20–24 周 | 安全、监控、容量、恢复、SOP 模板 | 生产就绪评审通过 |

### 12.3 详细 WBS

| ID | 任务 | 主要负责人 | 预估 | 依赖 | 验收标准 |
|---|---|---|---:|---|---|
| ARC-001 | 架构基线、ADR 和依赖版本锁定 | 架构师 | 3d | 无 | ADR 评审完成 |
| OPS-001 | 内网开发/测试 Kubernetes 命名空间、Registry、TLS | DevOps | 4d | ARC-001 | 可部署 Web/API/Worker |
| DB-001 | PostgreSQL、Flyway、RLS、备份基线 | 后端 | 4d | OPS-001 | 迁移可重复，RLS 测试通过 |
| IAM-001 | OIDC 登录、用户同步、组织上下文 | 后端 | 5d | DB-001 | 登录和组织隔离通过 |
| IAM-002 | RBAC、项目成员、权限拦截器 | 后端 | 4d | IAM-001 | 正反向权限用例通过 |
| PRJ-001 | 项目/仓库/技术栈管理 API | 后端 | 4d | IAM-002 | CRUD 与审计完整 |
| GL-001 | GitLab REST/CLI Adapter、凭据引用 | 后端 | 5d | PRJ-001 | 拉取、分支、Diff、MR 可用 |
| ART-001 | Artifact Service、MinIO、版本和下载授权 | 后端 | 4d | DB-001 | 上传/下载/校验和通过 |
| AI-001 | Model Provider Adapter、用量和预算统计 | AI | 5d | SEC-001 | 一个 API 模型端到端可调用 |
| AI-002 | Agent Definition/Version、Schema 校验 | AI+后端 | 5d | AI-001 | Agent 版本发布及回滚可用 |
| EXE-001 | CLI Executor、临时容器、workspace 管理 | AI+DevOps | 8d | OPS-001 | CLI 执行隔离、取消和超时通过 |
| SEC-001 | Secret Manager 集成、日志脱敏 | DevOps+后端 | 4d | OPS-001 | DB 不保存明文凭据 |
| WF-001 | SOP JSON Schema、图校验器、发布版本 | 后端 | 6d | DB-001 | 非法图/循环/引用缺失被拒绝 |
| WF-002 | Temporal Workflow Worker 和 Activity Worker | 后端 | 7d | WF-001 | Worker 崩溃后可恢复 |
| WF-003 | Outbox、幂等、运行投影、Reconciler | 后端 | 6d | WF-002 | 故障注入后状态收敛 |
| WF-004 | Human Gate、审批 Signal、反馈注入 | 后端 | 6d | WF-003 | 无权限不能审批，重复 Signal 安全 |
| FE-001 | Vue 3 + Vite + TypeScript 工程骨架、OIDC 登录、Vue Router、Pinia、Ant Design Vue、项目工作台 | 前端 | 5d | IAM-001 | `vue-tsc`、ESLint、Vitest、生产构建通过；核心页面可用 |
| FE-002 | OpenAPI 类型客户端、TanStack Vue Query、需求/PRD/Artifact 页面 | 前端 | 6d | ART-001 | DTO 类型从契约生成；需求提交、产物版本和预览通过 |
| FE-003 | Vue Flow 2（`@xyflow/vue`）SOP 设计器、节点配置、图校验展示和发布 | 前端 | 8d | WF-001、AI-002 | 拖拽/连线/节点配置/服务端校验/保存发布通过 |
| FE-004 | 运行监控、SSE 状态、节点日志、Diff 与审批工作台 | 前端 | 6d | WF-004 | 断线重连、实时状态、审批幂等和反馈展示通过 |
| PRD-001 | 需求分析 Agent 与 PRD Schema | AI+产品 | 5d | AI-002、ART-001 | PRD 结构完整，有来源和待确认项 |
| DES-001 | 产品页面规格与 HTML 原型产物 | AI+前端 | 6d | PRD-001 | 原型可预览并能人工批注 |
| ARC-002 | 架构/ERD/OpenAPI 产物生成流程 | AI+后端 | 5d | DES-001 | 产物可被研发 Agent 消费 |
| DEV-001 | 前端 Agent 开发工作流 | AI+前端 | 7d | ARC-002、EXE-001 | 可提交真实前端代码 |
| DEV-002 | 后端 Agent 开发工作流 | AI+后端 | 7d | ARC-002、EXE-001 | 可提交真实后端代码和迁移 |
| DEV-003 | Worktree、并行冲突检测、集成 Agent | 后端+AI | 6d | DEV-001、DEV-002 | 冲突可识别，集成可追溯 |
| QA-001 | GitLab CI 接入、构建和测试报告归档 | QA+DevOps | 5d | GL-001、ART-001 | Pipeline 状态回传 |
| QA-002 | 质量规则引擎和阻断门禁 | 后端+QA | 5d | QA-001 | 阻断规则不可绕过 |
| QA-003 | Playwright E2E 和 UI 验证 | QA+前端 | 6d | QA-001 | 核心业务链路自动运行 |
| DEL-001 | MR 描述、发布审批、测试环境部署 | 后端+DevOps | 6d | QA-002 | PR 到测试环境部署成功 |
| OBS-001 | OTel、Prometheus、Grafana、日志 | DevOps | 5d | OPS-001 | Trace 跨 API/Workflow/Activity |
| SEC-002 | 安全测试、威胁建模、权限红队 | 安全+QA | 6d | SEC-001、EXE-001 | 高风险用例全部阻断 |
| DR-001 | PostgreSQL/Temporal/MinIO 备份恢复演练 | DevOps | 4d | OBS-001 | RPO/RTO 验证报告 |
| UAT-001 | 真实项目端到端 UAT 和缺陷修复 | 全团队 | 8d | DEV/QA/DEL 全部 | 三种真实场景验收通过 |

**估算说明**：表内为人日级别粗估，不是日历工期；多项可以并行。实际排期应在技术 Spike 结束后根据代码仓库规模、GitLab Runner、模型质量和 UI 复杂度校准。

### 12.4 阶段退出条件

**P0 技术验证退出**：Temporal Workflow 可以在 Worker 重启后恢复；CLI Agent 在隔离容器中读写测试仓库并产出 Diff；GitLab 能创建分支/MR；模型 Provider 可通过配置替换。

**P2 运行时退出**：SOP 发布后不可修改；运行绑定发布快照；Human Gate 不可绕过；打回反馈进入指定节点下一次执行；同一个 Activity 重试不重复创建业务副作用。

**P4 研发退出**：从 PRD/技术设计生成前后端代码；代码进入 GitLab 分支；Pipeline 完成构建和测试；失败能够定位到节点并打回修复；独立评审不由实现 Agent 自己完成。

**P5 交付退出**：测试环境部署成功；业务人员能够完成 UAT；生产发布前存在人工审批；最终交付资产可追溯到需求版本、SOP、Agent、Commit、测试报告和部署版本。

**P6 生产就绪退出**：安全、容量、监控、备份恢复、故障演练、运维手册和权限评审通过。

---

## 13. CI/CD、版本和发布流程

### 13.1 Git 分支策略

- `main`：受保护分支，只允许 MR 合并。
- `feature/*`：功能分支。
- `fix/*`：缺陷分支。
- `release/*`：发布准备分支（若公司采用）。
- `forgecore/{requirementKey}/{runShortId}`：AI 运行临时分支。

### 13.2 CI Pipeline 阶段

```text
validate -> compile -> unit-test -> integration-test -> security-scan
         -> package -> contract-test -> e2e-test -> publish-artifact
```

对变更按风险选择测试集，但不得让 AI 自己降低门禁要求。忽略某个安全/测试规则必须产生审批豁免记录，包括负责人、理由、影响范围和失效时间。

### 13.3 平台自身发布

- 后端：Maven 构建、单元/集成测试、镜像构建、SBOM、漏洞扫描、镜像签名。
- 前端：pnpm lockfile 固定、ESLint/TypeScript 检查、Vitest、Playwright、静态资源产物。
- 数据库：Flyway 迁移，先扩展兼容再切换，避免应用回滚后数据库不可用。
- Worker：Workflow 代码变更需要评估 Temporal Replay 兼容性；使用版本分支/Worker Versioning 或兼容部署策略。
- 生产：先部署 API，再升级兼容 Worker；涉及不兼容 Workflow 变更必须有版本迁移方案。

---

## 14. 运维、备份和恢复

### 14.1 备份范围

| 对象 | 备份内容 | 恢复验证 |
|---|---|---|
| ForgeCore PostgreSQL | Base backup + WAL/PITR | 定期恢复到隔离环境 |
| Temporal DB | Temporal Persistence + Visibility DB | Temporal Server 启动、Workflow 查询和恢复 |
| MinIO | Bucket 数据、元数据和版本 | checksum 抽查、Artifact 打开 |
| Secret Manager | Secret 元数据和恢复材料 | 按企业安全流程演练 |
| GitLab | 依赖 GitLab 自身备份，ForgeCore 保存关联 ID | MR/Commit 可重新定位 |
| Helm/配置 | Git 仓库、Chart、环境配置（不含明文 Secret） | 重建集群/namespace 演练 |

### 14.2 故障恢复

- API Pod 重启：无状态，重新拉起即可。
- Workflow Worker 重启：Temporal 重新调度 Workflow Task；必须做 Replay 兼容测试。
- Activity Worker 重启：Activity 按 Timeout/Retry Policy 重新调度，所有副作用幂等。
- Temporal Server 重启：小规模单进程模式下 Workflow 暂停，服务恢复后继续；需要验证数据库和 History 完整性。
- PostgreSQL 故障：按 DBA PITR 计划恢复；期间不得通过前端绕过审批继续执行。
- GitLab 故障：相关 Activity 有限重试后转 `blocked`，不能把未确认的 Push/MR 创建当成功。
- 模型供应商故障：按策略切换兼容模型或暂停；不能自动把敏感数据路由到未批准模型。

### 14.3 运维告警

至少告警：API 5xx、Temporal 不可用、Task Queue backlog、Activity heartbeat timeout、Outbox 积压、审批积压、Agent Job CrashLoop、模型限流、GitLab Webhook 失败、数据库连接池耗尽、磁盘/对象存储容量、证书即将过期、Secret 即将过期、备份任务失败。

---

## 15. 关键架构决策记录（ADR 摘要）

| ADR | 决策 | 原因 | 代价/风险 |
|---|---|---|---|
| ADR-001 | 模块化单体，不先拆微服务 | 10–50 人规模，控制运维复杂度 | 需要严格模块边界，避免包耦合 |
| ADR-002 | Temporal 做 durable execution | 长时间运行、等待人工、恢复和重试 | 需要 Workflow Determinism/Replay 治理 |
| ADR-003 | 自研 SOP 定义和图校验 | 公司研发流程是核心资产 | 需要维护版本、Schema 和编辑器 |
| ADR-004 | API/Worker 分离 | 隔离长任务，独立扩容 | 部署单元略增加 |
| ADR-005 | PostgreSQL 为业务事实源，Temporal 为执行事实源 | 清晰分工，UI 查询不依赖 Temporal History 全量扫描 | 需 Outbox、投影和 Reconciler |
| ADR-006 | RLS + 应用授权双层隔离 | 组织项目数据安全 | 连接池上下文必须严格实现 |
| ADR-007 | GitLab CI 承担构建测试 | 复用公司现有 Runner 和供应链策略 | Webhook 和 Pipeline 状态回调需治理 |
| ADR-008 | Agent CLI 在临时容器执行 | 降低代码执行对平台的影响 | 需要容器池和网络策略 |
| ADR-009 | Artifact 统一进入对象存储 | 可版本化、可追溯、可传给下游节点 | 需要生命周期/费用治理 |

---

## 16. 待项目启动时确认的环境参数

以下属于部署前必须填写的环境事实，不影响本架构主线，但不能由研发团队自行猜测：

1. GitLab Self-Managed 版本、URL、是否启用 Project Access Token、Webhook 网络可达性。
2. 公司现有 Kubernetes 平台（RKE2/K3s/其他）及执行 Pod 安全标准。
3. 企业 OIDC/SSO Provider、组织同步方式及用户停用同步机制。
4. 模型供应商/内网模型服务、数据是否允许出内网、允许的模型白名单。
5. Vault/KMS/Secret Manager 的具体产品和接入协议。
6. PostgreSQL 是否有 DBA 托管、HA、PITR 和备份能力。
7. 对象存储是 MinIO 还是公司统一 S3 服务。
8. 首批接入项目的前端、后端技术栈和 GitLab Runner 镜像。
9. 生产发布由 ForgeCore 发起 GitLab Pipeline，还是由现有 DevOps 发布系统接管。
10. 企业要求的审计保留期、RPO/RTO 和审批分权政策。

---

## 17. 正式上线检查清单

### 平台
- [ ] SSO 与用户禁用同步完成。
- [ ] RBAC 和项目资源授权通过测试。
- [ ] PostgreSQL RLS 已启用，应用账号不是表 Owner/BYPASSRLS。
- [ ] Secret Manager 已接入，数据库无明文凭据。
- [ ] Flyway 迁移已在 staging 演练。
- [ ] OpenAPI 契约生成前后端客户端并通过兼容测试。

### 工作流
- [ ] Workflow Code Replay 测试通过。
- [ ] SOP 发布快照不可变。
- [ ] Workflow ID 有稳定唯一规则。
- [ ] Outbox 和 Reconciler 已启用。
- [ ] Activity Retry/Timeout/Heartbeat 配置已评审。
- [ ] 人工审批事务提交后再发 Signal。
- [ ] Signal 重复投递、Webhook 重复投递均幂等。

### Agent 执行
- [ ] CLI Agent 运行在隔离 Pod。
- [ ] 无 Docker Socket、无宿主机挂载、无数据库凭据。
- [ ] 网络默认拒绝并使用白名单出口。
- [ ] CPU、内存、磁盘、时长、Token 和费用限额已配置。
- [ ] 取消/超时可终止执行并清理临时凭据。
- [ ] Prompt Injection 和恶意仓库文件用例已测试。

### GitLab / 交付
- [ ] 使用项目级最小权限凭据。
- [ ] Protected Branch / Approval Rules 已启用。
- [ ] ForgeCore 不具备默认生产合并权限。
- [ ] MR 和 Pipeline Webhook 已验签/校验并去重。
- [ ] Pipeline 状态可回传并关联 runId。
- [ ] 生产发布审批和回滚流程已演练。

### 运维
- [ ] OTel Trace 可串联 API、Temporal、Activity 和 Agent Pod。
- [ ] 关键指标和告警已配置。
- [ ] PostgreSQL、Temporal DB、对象存储备份已验证。
- [ ] Temporal Server 升级和停机窗口已演练。
- [ ] 恢复演练报告达到目标 RPO/RTO。
- [ ] 运维手册、故障联系人和升级流程已发布。

---

## 18. 官方技术参考

以下官方资料用于版本、运行机制和安全决策核对；最终实施时应按实际锁定版本复核。

1. Spring Boot System Requirements：<https://docs.spring.io/spring-boot/system-requirements.html>
2. Temporal Java SDK Developer Guide：<https://docs.temporal.io/develop/java>
3. Temporal Activity Execution：<https://docs.temporal.io/activity-execution>
4. Temporal Activity Definition / Idempotency：<https://docs.temporal.io/activity-definition>
5. Temporal Retry Policies：<https://docs.temporal.io/encyclopedia/retry-policies>
6. Temporal Self-hosted Service Guide：<https://docs.temporal.io/self-hosted-guide>
7. Temporal Small Deployment：<https://docs.temporal.io/self-hosted-guide/small-deployment>
8. GitLab REST API：<https://docs.gitlab.com/api/rest/>
9. GitLab Merge Requests API：<https://docs.gitlab.com/api/merge_requests/>
10. GitLab Project Access Tokens：<https://docs.gitlab.com/user/project/settings/project_access_tokens/>
11. GitLab Access Token Scopes：<https://docs.gitlab.com/security/tokens/access_token_scopes/>
12. PostgreSQL Row Security：<https://www.postgresql.org/docs/current/ddl-rowsecurity.html>

---

**文档结束。**

## 19. Vue 前端选型依据

本架构统一采用 Vue 3。选型依据以官方文档为准，具体依赖版本在项目初始化时由 pnpm lockfile 固定：

- Vue + TypeScript 官方指南：<https://vuejs.org/guide/typescript/overview.html>
- Vue 3 工具链与 Vite / `vue-tsc` / Vitest 建议：<https://vuejs.org/guide/scaling-up/tooling>
- Pinia 官方状态管理文档：<https://pinia.vuejs.org/introduction>
- Vue Router 官方文档：<https://router.vuejs.org/guide/>
- TanStack Query Vue 文档：<https://tanstack.com/query/latest/docs/framework/vue/installation>
- Ant Design Vue 官方文档：<https://www.antdv.com/docs/vue/introduce>
- Vue Flow 2 官方文档：<https://vueflow.dev/>；包名为 `@xyflow/vue`，迁移与版本要求见 <https://vueflow.dev/learn/troubleshooting/migrate-to-v2>

版本核查日期：2026-12-21。特别注意 Vue Flow 2 与旧版 `@vue-flow/core` 的包名和 API 有迁移差异，工程初始化必须使用当前官方包名并锁定版本。



---

# V1.2 补充设计：需求到实现的可执行基线

以下章节不替代前述架构与安全约束，而是把需求规格中的 M01–M16、门禁、接口、数据和验收补齐为可以直接排期和建库的基线。实现时若与本补充章节冲突，以更严格的安全约束、最新经评审的 OpenAPI 和数据库迁移为准。

## 20. 模块详细技术设计

### 20.1 模块、领域与实现映射

| 需求模块 | 主要领域/应用边界 | 核心表/对象 | 关键接口域 | 运行时/基础设施 |
|---|---|---|---|---|
| M01 组织权限 | identity、iam | `fc_organization`、`fc_department`、`fc_user`、`fc_role`、`fc_permission`、`fc_user_role`、`fc_project_member` | `/me`、`/organizations`、`/users`、`/roles`、`/projects/{id}/members` | OIDC、RBAC、RLS、审计 |
| M02 项目仓库 | project、gitlab | `fc_project`、`fc_repository`、`fc_project_repository`、`fc_deployment_environment` | `/projects`、`/repositories`、`/environments` | GitLab REST、Git CLI、Secret Manager |
| M03 需求 | requirement | `fc_requirement`、`fc_requirement_version`、`fc_artifact` | `/requirements`、`/requirements/{id}/analyze` | Agent API、对象存储、Artifact |
| M04 产品设计 | design/product-design | `fc_artifact`（页面规格/原型）、`fc_requirement` 关联 | `/requirements/{id}/designs`、`/artifacts` | Agent API、HTML 预览、对象存储 |
| M05 UI 设计 | design/ui | `fc_artifact`（Token/UI/页面） | `/requirements/{id}/ui-designs`、`/artifacts` | Agent API、浏览器截图/预览 |
| M06 技术设计 | architecture | `fc_artifact`（架构/ERD/SQL/OpenAPI）、`fc_development_task`、`fc_task_dependency` | `/requirements/{id}/architecture`、`/tasks` | Agent API、Schema 校验、GitLab |
| M07 Agent | agent、model | `fc_agent_definition`、`fc_agent_version`、`fc_model_config`、`fc_tool_definition` | `/agents`、`/agents/{id}/versions`、`/agents/{id}/evaluate` | API/CLI Adapter、Tool Gateway |
| M08 SOP | workflow | `fc_workflow_definition`、`fc_workflow_version`、`fc_workflow_node`、`fc_workflow_edge` | `/workflows`、`/workflow-versions` | Vue Flow 2、图校验器、Temporal |
| M09 运行时 | run、workflow | `fc_workflow_run`、`fc_node_execution`、`fc_execution_attempt`、`fc_outbox_event`、`fc_idempotency_record` | `/runs`、`/runs/{id}/nodes`、`/runs/{id}/stream` | Temporal Workflow/Activity、Dispatcher、Reconciler |
| M10 AI 开发 | development、executor、gitlab | `fc_development_task`、`fc_task_dependency`、`fc_artifact`、`fc_delivery` | `/tasks`、`/runs`、`/deliveries` | 独立 Worktree、Agent Pod、GitLab CI |
| M11 测试质量 | quality | `fc_quality_rule`、`fc_quality_check`、`fc_test_case`、`fc_test_execution` | `/quality/rules`、`/tests`、`/runs/{id}/quality` | GitLab Pipeline、测试 Job、报告存储 |
| M12 审批 | approval | `fc_approval` | `/approvals/pending`、`/approvals/{id}/decide` | 事务 + Outbox + Temporal Signal |
| M13 交付 | delivery | `fc_delivery`、`fc_deployment_environment`、`fc_approval` | `/deliveries`、`/deliveries/{id}/deploy`、`/release-approval` | GitLab REST、CI/CD Adapter |
| M14 知识 | knowledge | `fc_knowledge_document`、`fc_knowledge_chunk` | `/knowledge/documents`、`/knowledge/search` | 对象存储、解析器、向量/全文索引 |
| M15 模型工具 | model、tool、integration | `fc_model_provider`、`fc_model_config`、`fc_tool_definition` | `/models`、`/tools`、`/integrations/gitlab` | Provider Adapter、Tool Gateway、Secret Manager |
| M16 治理 | audit、notification、analytics | `fc_audit_event`、`fc_model_usage`、`fc_notification` | `/runs/{id}/events`、`/audit-events`、`/notifications`、`/analytics` | Outbox、OTel、Prometheus、日志脱敏 |

### 20.2 多组织、身份和项目上下文

1. 请求进入 API 后，由 OAuth2 Resource Server 校验 JWT，提取 `subject`、`issuer`、组织和用户映射；禁止请求参数覆盖 `organization_id`。
2. 请求进入事务时在同一连接执行 `SELECT set_config('forgecore.org_id', :orgId, true)`；事务结束自动失效。连接池禁止永久 `SET`，生产连接池需验证事务归还后的上下文清理。
3. 应用先做项目授权，再由数据库 RLS 做第二道防线；关联实体写入前验证同组织，防止通过 ID 注入跨组织关系。
4. 权限判断需要同时满足组织角色、项目成员、资源状态和操作类型。审批额外校验门禁类型、项目范围、职责分离和产物版本。
5. 人类身份与服务身份分开建模。Agent 运行使用短期执行身份，权限为发起人权限与 Agent 工具白名单的交集，并叠加运行时预算、仓库、环境和网络策略。
6. 用户禁用、角色撤销和项目成员移除必须使后续认证/授权不再生效；正在运行的 Agent 需要在下一次工具调用前重新校验策略。

### 20.3 Artifact 统一产物服务

首期不为 PRD、页面规格、UI、架构分别复制一套存储逻辑，统一使用 `fc_artifact` + 对象存储 + 类型注册表。每类 Artifact 必须声明 `artifact_key`、`artifact_type`、`content_type`、结构化 Schema、版本规则和预览方式。

建议初始 Artifact 类型：

| `artifact_type` | 用途 | 元数据/内容要求 |
|---|---|---|
| `requirement_prd` | PRD Markdown/JSON | `prd_json`、用户故事、验收标准、待确认问题、来源 |
| `product_page_spec` | 页面规格 JSON | 页面字段、路由、角色、状态、权限、验收 |
| `prototype_html` | 可预览 HTML 原型 | 入口文件、静态资源清单、截图、路由图 |
| `ui_design_system` | UI Token/组件规范 | Token、组件、交互、响应式、无障碍 |
| `ui_page_impl` | 可开发页面实现 | 页面结构、样式、预览 URL、截图 |
| `architecture_md` | 技术架构说明 | 模块边界、依赖、风险和技术决策 |
| `database_schema_sql` | 数据库迁移 | 迁移编号、依赖、回滚/前向修复说明 |
| `openapi_yaml` | REST 契约 | OpenAPI 版本、校验结果、兼容性状态 |
| `erd_mermaid` | ER 图 | Mermaid 源、对应 Schema 版本 |
| `development_tasks` | 任务拆解 | DAG、依赖、验收、仓库、责任 Agent |
| `test_report` | 测试/质量报告 | 测试摘要、阻断项、日志与产物引用 |
| `delivery_report` | 交付归档 | MR、Commit、Pipeline、部署、验收、回滚 |

规则：

- 版本对象只追加不覆盖；新内容必须新 `version_no`。对象 key 使用第 5.5 节路径规范并在上传后校验 SHA-256。
- 下载/预览只能经后端鉴权生成短有效期 Signed URL；URL 不缓存、不写日志。
- 预览器按 `content_type/schema` 选择渲染方式，禁止把不可信 HTML/脚本直接放到平台主源。原型渲染必须使用隔离 iframe 和内容安全策略。
- 产物更新不能改变历史审批和运行的读取结果；运行只固定读取创建时的版本。

### 20.4 Agent、模型与执行器

- `AgentVersion` 创建后不可修改；CLI/API 执行器共享统一 `AgentExecutionRequest` / `AgentResult` 契约，业务 SOP 不直接依赖具体厂商 CLI。
- API Adapter 负责供应商协议、重试、限流、熔断、结构化输出和用量；CLI Adapter 负责隔离 Pod、工作区、临时凭据、超时、取消和日志清理。
- Tool Gateway 是所有工具的强制入口：校验工具版本、Schema、项目/仓库/环境范围、风险级别、是否人工确认、网络出口、速率和结果大小；记录审计与用量。
- 模型路由由服务端策略完成，依据任务类型、数据分类、模型能力、预算和健康状态选择；Agent 配置只声明所需能力，不得绕过路由直接指定未授权 Provider。
- 模型原始请求/响应只按策略保存必要摘要和引用，默认不将完整提示词或业务敏感数据写入审计。

### 20.5 SOP 校验、发布与执行语义

SOP 保存与执行采用以下链路：

1. 起草版本：允许编辑节点/边，所有节点引用必须指向同组织且项目范围匹配的资源。
2. 服务端校验：Start/End 唯一、无孤立节点、无不可达节点、DAG 依赖完整、循环受控、Schema 匹配、版本存在、工具/仓库/环境权限合法、预算与超时为正且不超上限。
3. 发布：状态从 `draft` 变为 `published`，写入校验摘要、发布人、时间、checksum；数据库触发器阻止发布后修改图和版本内容。
4. 运行创建：只接受 `published` 版本，保存完整 `spec_snapshot` 和输入快照，生成唯一 `runId` 与 `temporalWorkflowId`。
5. Temporal Workflow 加载快照，按拓扑执行；节点输出必须经过 Schema 校验并生成不可变 Artifact 引用后才允许推进。
6. 失败按节点策略重试/阻断/等待人工；打回必须经过允许的反馈目标校验，创建新 attempt 并注入反馈快照。

### 20.6 运行、审批和外部副作用的幂等时间线

**创建运行**：API 在事务中校验权限/版本/仓库 → 写 `fc_workflow_run(created/queued)`、`fc_idempotency_record`、`fc_audit_event`、`fc_outbox_event` → 提交后 Dispatcher 调用 Temporal 启动 Workflow → 保存 Temporal ID。重复请求按相同 idempotency key 返回原结果，不能新建第二个 run。

**人工审批**：审批 API 锁定 `fc_approval` → 校验用户、角色、范围和状态 → 写决策、意见、产物快照、`decided_at` 与 Outbox 事件 → 事务提交后 Dispatcher 发 Signal。Workflow 收到 Signal 后通过 Activity 读取并确认审批记录；重复 Signal 使用 `approvalId/decisionVersion` 幂等。

**外部副作用**：Git 分支、Push、MR、Pipeline、部署、Artifact 上传均使用稳定幂等键；先查后写并保存外部 ID。Activity 超时/Worker 崩溃可重试，但不重复创建外部对象。运行投影更新使用状态迁移条件或版本号，禁止无条件覆盖较新状态。

**故障恢复**：Activity 配置 Start-to-Close/Heartbeat/Timeout/Retry；僵尸任务由 lease 与超时回收；Reconciler 定期比对 Temporal 与数据库投影，修正可恢复偏差并记录审计，不擅自重放已完成外部副作用。

### 20.7 开发任务与 GitLab 交付

- 任务 DAG 由技术方案生成，任务执行前解析依赖、仓库、目标分支、基础 Commit、文件冲突域和 Agent 版本。
- 每个任务在独立分支/Worktree/Pod 中执行，输出为 Diff、测试、日志、Artifact 引用和外部副作用 ID。同一技能/文件冲突域默认串行，跨仓库或独立模块可并行。
- Push 前检查 diff 白名单、敏感文件、凭据、生成物、大小与路径；只允许平台机器人推送到非受保护临时分支。
- 创建 MR 时写入需求、任务、运行、SOP/Agent 版本、测试和质量摘要；接收 GitLab Webhook 时校验 token/签名、instance/project/事件类型和 event UUID，先落库去重，再异步更新交付投影。
- 生产部署默认由独立发布系统或受保护 GitLab Environment 执行；ForgeCore 只编排、展示和审计，不持有生产合并/发布默认权限。

### 20.8 审批决策与 API 枚举对齐

基线 OpenAPI 的 `ApprovalDecisionRequest.decision` 为 `approve | reject | request_changes | cancel`。V1.x 必须按以下映射实现，禁止前端自行发明状态：

| 业务动作 | 基线枚举 | 语义与状态 | 备注 |
|---|---|---|---|
| 通过 | `approve` | `approved`，允许流程继续 | 必须校验门禁类型和权限 |
| 打回修改 | `request_changes` | `changes_requested`，生成反馈目标和下一 attempt | 校验目标节点可回退 |
| 拒绝/终止 | `reject` | `rejected`，按节点失败策略结束或阻断 | 不可继续后续节点 |
| 取消审批/运行 | `cancel` | `cancelled` | 只允许授权操作者 |
| 修改后通过 | 扩展或 `approve` + 修改审计 | 先保存新产物版本，再批准新版本 | 不得覆盖旧产物；基线未单独枚举，实施前更新契约 |
| 补充信息 | 扩展 `provide_information` | 生成 `Human Input` 任务并等待输入 | 基线未定义，更新契约后启用 |
| 升级审批 | 扩展 `escalate` | 转交更高权限/多级审批 | 基线未定义，更新契约后启用 |

所有扩展必须同步 OpenAPI、前端 DTO、数据库状态检查、审计和测试；若未更新契约，前端不得展示看似可用但实际无后端支持的动作。

### 20.9 知识库与向量存储

采用 `KnowledgeIndexPort` 隔离存储实现：

- 文档元数据使用 `fc_knowledge_document`，分块使用 `fc_knowledge_chunk`，对象原文存对象存储，数据库保存 URI、checksum、版本、有效期、来源和权限范围。
- **默认候选**：使用 PostgreSQL `pgvector` 扩展，通过独立迁移 V003 为 chunk 增加 embedding 列及索引；不得把向量维度硬编码进 V001 业务表。若企业已有向量服务，则 `embedding_ref` 指向该服务，不新增向量列。
- 检索必须先构造权限过滤条件（组织、项目、文档访问范围、角色、有效期），执行全文+向量混合召回、去重、重排和上下文预算裁剪，输出必须带文档/版本/片段/来源引用。
- 索引重建为异步幂等任务，以文档版本和 checksum 标识；过期文档不得作为事实依据，删除/失效文档需要从在线索引清理。
- 知识检索不得把一个项目的内容注入另一个项目或未授权 Agent 上下文。

### 20.10 数据保留、备份与故障恢复

- 备份对象至少包括 ForgeCore PostgreSQL、Temporal Persistence、MinIO/S3、Secret Manager 配置元数据和 Git 仓库外的平台配置。
- 审计、运行、日志、知识、Artifact 和用户数据分别按企业策略设置保留期；删除采用软删除/归档或受控合规作业，不在普通 API 直接物理删除。
- 备份恢复必须验证 RLS 上下文、Outbox 未发送事件、Temporal Workflow 恢复、审批未决状态和对象存储 checksum。RPO/RTO 目标见 NFR。
- 定期演练：数据库 PITR、Temporal Server 停机恢复、MinIO 对象恢复、Worker 崩溃恢复、Dispatcher 重启、Webhook 重复投递和租户隔离。

## 21. API 契约补全清单与约束

### 21.1 基线检查结果

对附件 `openapi.v1.0.0.baseline.yaml` 的静态检查结果：

- OpenAPI 3.1.0，37 个路径、52 个操作、38 个组件 Schema。
- 没有 `operationId`；不适合直接生成稳定的多语言客户端。
- 仅 `POST /runs`、审批、交付、部署等 10 个操作引用 `IdempotencyKey`；Agent、SOP、模型、工具、知识与多数写接口尚无幂等声明。
- 仅 Webhook 引用 401；大量需要认证的接口未声明统一 401/403/404/422；错误响应声明不完整。
- 仅 1 个 SSE 操作；没有知识检索、文件上传、Artifact 全生命周期、任务查询、测试执行、通知、审计查询、成本统计等接口。
- `/workflow-versions/{versionId}/validate` 未声明权限/错误响应；实现前必须补齐安全响应，不能因校验是“只读”而跳过授权。

### 21.2 必须补充的接口目录

建议在 `/api/v1` 下补充并在实施前由架构评审冻结。下表是能力清单，不是要求一次全部开发；凡是标记 P0 的能力必须在对应工作包开发前形成可测试的 OpenAPI 变更。

| 模块 | 建议接口 | 方法与用途 | P0 约束 |
|---|---|---|---|
| 身份 | `/me`、`/auth/*`、`/organizations`、`/departments`、`/users`、`/roles`、`/permissions`、`/projects/{id}/members` | GET/POST/PATCH/DELETE，身份同步、成员授权 | 服务端权限和 RLS；禁用同步 |
| 项目 | `/projects/{id}/repositories/{repoId}`、`/projects/{id}/environments`、`/projects/{id}/rules` | 校验连接、解绑、环境/规范管理 | 不返回明文凭据 |
| 需求 | `/requirements/{id}/prd`、`/requirements/{id}/versions/{v}/diff`、`/requirements/{id}/attachments` | 获取/编辑/对比/上传 | 版本追加不可变 |
| 产品设计 | `/requirements/{id}/product-design`、`/product-designs/{id}/pages`、`/product-designs/{id}/prototype`、`/product-designs/{id}/comments` | 生成/查询/预览/批注 | 页面 Schema、隔离预览 |
| UI 设计 | `/requirements/{id}/ui-design`、`/ui-designs/{id}/tokens`、`/ui-designs/{id}/pages/{pageId}` | 规范/页面/预览/版本对比 | 可被前端 Agent 消费 |
| 技术设计 | `/requirements/{id}/architecture`、`/requirements/{id}/openapi`、`/requirements/{id}/tasks` | 生成/编辑/校验/任务图 | G04 审核、OpenAPI 校验 |
| Artifact | `/artifacts`、`/artifacts/{id}/versions`、`/artifacts/{id}/content`、`/artifacts/{id}/diff`、`/artifacts/{id}/download-url` | 上传/列表/版本/预览/下载 | 鉴权、checksum、追加式 |
| Agent | `/agents/{id}/evaluate`、`/agents/{id}/skills`、`/agents/{id}/publish` | 评估、技能、版本发布 | 输出 Schema、评估报告 |
| 模型 | `/models/providers/{id}/health`、`/models/configs/{id}/health`、`/models/usage` | 健康、预算、用量 | Secret Ref、限流 |
| 工具 | `/tools/{id}/grants`、`/tools/{id}/invoke`（内部受控） | 授权/调用审计 | Tool Gateway 强制校验 |
| SOP | `/workflows/templates`、`/workflows/{id}/versions/{v}/diff`、`/workflows/{id}/versions/{v}/rollback` | 模板、差异、回滚 | 发布不可变、回滚创建新版本 |
| 开发任务 | `/development-tasks`、`/development-tasks/{id}`、`/development-tasks/{id}/retry`、`/development-tasks/{id}/artifacts` | DAG 查询、执行/重试、产物 | 任务权限、幂等、审计 |
| 运行 | `/runs/{id}/reconcile`、`/runs/{id}/resume` 等命令扩展 | 对账、恢复、取消 | 命令式接口，不直接 PATCH 状态 |
| 审批 | `/approvals/{id}`、`/approvals/{id}/history`、`/approvals/{id}/provide-information`、`/approvals/{id}/escalate` | 详情、信息、升级 | 明确状态机与扩展契约 |
| 质量 | `/projects/{id}/quality/checks`、`/tests/cases`、`/tests/executions`、`/quality/waivers`、`/code-reviews` | 规则、用例、执行、豁免、评审 | 阻断项不可被普通用户覆盖 |
| 交付 | `/deliveries`、`/deliveries/{id}/pipeline`、`/deliveries/{id}/deployments`、`/deliveries/{id}/accept`、`/deliveries/{id}/rollback`、`/deliveries/{id}/report` | 全生命周期 | G07/G08、回滚审计 |
| 知识 | `/knowledge/documents/{id}/content`、`/knowledge/search`、`/knowledge/chunks` | 上传/检索/重建索引 | 权限过滤、来源引用 |
| 治理 | `/notifications`、`/notifications/{id}/read`、`/audit-events`、`/analytics/cost`、`/analytics/throughput` | 通知、审计、成本、效能 | 审计只读、脱敏 |

### 21.3 API 统一契约规范

- 所有操作必须有稳定 `operationId`、标签、摘要、明确参数/请求/响应 Schema、权限说明和 Trace。
- 除 `/health` 与验证 token 的 GitLab Webhook 外，所有接口继承或显式声明 `bearerAuth`；每域至少声明 401、403、404、409、422/400 和 429/503（适用时）。
- 创建资源、状态命令、可重试外部副作用和审批必须声明 `Idempotency-Key`，请求体 hash 纳入幂等记录；相同键不同请求返回 409 `IDEMPOTENCY_CONFLICT`。
- 统一错误响应使用 `application/problem+json`；字段校验必须在服务端重复执行。
- 破坏性契约变化升 `/api/v2`，兼容字段新增保留 `/api/v1`；OpenAPI 兼容检查作为 CI 阻断项。
- SSE 响应必须定义事件类型、心跳、断线重连游标/Last-Event-ID 和错误关闭语义；运行投影应可重新拉取，不能把 SSE 当唯一事实来源。

### 21.4 建议的最小数据库补充验证

在进入编码前、真实 PostgreSQL 16+ 与 Temporal 测试环境中验证：

1. V001、V002 可由迁移账号按序执行并可重复检查；运行账号无表 Owner/BYPASSRLS。
2. 全部 41 张带 `organization_id` 的业务表都受 RLS 策略约束，`fc_organization` 按 id 约束，`fc_permission` 只读字典可查询。
3. 组织上下文在同一事务内生效、跨事务不泄漏；跨组织关联插入和查询都被拒绝或返回空。
4. 已发布 Agent/Workflow 版本、需求版本、Artifact 的 UPDATE/DELETE 被数据库 trigger 拒绝；Workflow 节点/边只在 draft 可改。
5. Outbox 租约抢占、重试、崩溃恢复和重复事件幂等；审批 Signal 重复不会产生第二次决策。
6. Temporal Worker 停机/重启后未完成 Workflow 可恢复，已完成节点不重复执行。


## 22. 工程实现设计

### 22.1 同仓库构建和依赖边界

```text
ForgeCore/
├── backend/
│   ├── forgecore-shared/
│   ├── forgecore-domain/
│   ├── forgecore-application/
│   ├── forgecore-infrastructure-persistence/
│   ├── forgecore-infrastructure-gitlab/
│   ├── forgecore-infrastructure-model/
│   ├── forgecore-infrastructure-executor/
│   ├── forgecore-infrastructure-storage/
│   ├── forgecore-infrastructure-security/
│   ├── forgecore-temporal-workflows/
│   ├── forgecore-temporal-activities/
│   ├── forgecore-app-api/
│   ├── forgecore-app-worker/
│   └── forgecore-app-dispatcher/
├── frontend/
│   ├── apps/console/
│   ├── packages/api-client/       # 仅由 OpenAPI 生成
│   ├── packages/contracts/        # SOP/Agent/Artifact 前端 Schema 引用
│   ├── packages/ui/
│   ├── packages/workflow-canvas/
│   ├── packages/utils/
│   └── e2e/
├── docs/
│   ├── requirements/
│   ├── design/
│   └── reference/
└── infra/                         # P1 起纳入 K8s/Helm/发布脚本
```

后端依赖方向固定为：`app -> application -> domain`；`infrastructure-*` 实现 application/domain 定义的 Port；Temporal Workflow 只依赖稳定接口和纯确定性逻辑；禁止 domain 反向依赖 Spring/Jackson/JDBC/Temporal/GitLab 类型。前端 `apps/console` 只能通过 `packages/api-client` 访问后端，不跨层直接拼 URL 或手写 DTO。

### 22.2 后端事务与错误处理实现模式

- Controller 只做认证上下文、参数解析/校验、调用用例和响应映射，不承载业务事务。
- Command Service 负责权限、状态机、版本追加、数据库事务、审计和 Outbox；Query Service 负责权限过滤后的投影查询，禁止返回 ORM/内部 DAO 对象。
- 组织上下文通过显式事务装饰器/连接包装器设置；每个 JDBC 事务开始即执行 `set_config`，事务结束不保留连接级上下文。
- 幂等服务在用例入口计算请求摘要，若同 scope/key 已存在同 hash 请求则返回已保存响应；不同 hash 返回 409。
- 审计、Outbox 和业务记录同事务写入；事务提交后由监听器或 Dispatcher 异步通知 Temporal/GitLab，禁止提交前发 Signal。
- 统一错误映射：参数/合法性、认证、权限、不可见、状态冲突、幂等冲突、外部不可用、容量耗尽、超时分别使用第 8.5 节错误码；异常日志带 TraceId，不返回内部堆栈。

### 22.3 前端实现模式

- 页面路由和权限元数据集中定义；路由守卫只做导航体验，API 仍执行真实授权。
- 页面级交互使用 Vue Query 管理加载、缓存、失效和重试；写操作成功先使相关查询失效，再展示同步状态。
- SSE 只作为投影通知层：收到事件后合并/失效查询，断线后按运行 ID 重新拉取；不得仅依赖浏览器内存状态。
- 流程设计器拆分图形编辑与领域校验：Vue Flow 负责画布交互，前端 Schema 做即时提示，后端作为发布权威校验。
- 运行详情、审批、交付页面用组件化差异展示产物版本；原型预览必须放入禁止脚本越权和外部凭据访问的隔离 iframe 渲染环境。
- 前端构建产物由 Nginx/静态服务托管，`/api` 反向代理到 API；不引入 SSR，除非后续明确出现公开 SEO 页面需求。

### 22.4 CI/CD 触发与门禁

仓库级 CI 按路径分片，但合并门禁同时要求受影响模块通过：

1. **后端**：Maven Enforcer 锁定 Java 21/BOM/插件版本，编译、单元、集成（Testcontainers）、Flyway、依赖与镜像安全扫描、SBOM；涉及 Workflow 的变更必须运行 Replay 兼容测试。
2. **前端**：`pnpm install --frozen-lockfile`、`vue-tsc --noEmit`、ESLint、Vitest、Playwright（指定流水线）、Vite 生产构建。
3. **契约**：OpenAPI lint、operationId/响应/幂等检查、向后兼容检查、客户端重新生成并检查工作区无未提交差异。
4. **安全**：Secret Scan、静态分析、容器镜像扫描、权限/RLS 集成测试；安全阻断项不得由 PR 作者自行豁免。
5. **文档**：需求变更必须更新追踪矩阵，接口变更必须更新 OpenAPI 和前端生成客户端，数据变更必须提供 Flyway 迁移和验证说明。

分支策略沿用第 13 节：`main` 保护、变更走 MR，发布由标签/流水线与审批控制；前后端可以选择同一 release 版本但必须能独立回滚。

### 22.5 运行配置和部署参数

建议配置分组：`forgecore.auth.*`、`forgecore.database.*`、`forgecore.rls.*`、`forgecore.object-storage.*`、`forgecore.temporal.*`、`forgecore.gitlab.*`、`forgecore.model.*`、`forgecore.executor.*`、`forgecore.security.*`、`forgecore.observability.*`。所有密钥只通过 Secret Manager 引用，不进入 Git、镜像或环境明文。

部署时按第 9 节拓扑分离控制面（Web/API/Workflow Worker/Dispatcher）和执行面（Activity Worker/Agent/Test Job）。API 不执行长耗时任务；执行 Job 使用独立 ServiceAccount、NetworkPolicy、ResourceQuota 和临时目录。数据库迁移由独立迁移账号/Job 执行，应用账号仅拥有运行权限。

## 23. 关键端到端流程的实现顺序

### 23.1 需求到可开发资产

1. 创建需求（幂等）并保存 raw input/附件引用；系统记录版本 1、审计和 outbox。
2. 发起需求分析，运行绑定指定 SOP/Agent 版本，Agent 通过 Tool Gateway 读取授权上下文和知识。
3. 分析 Activity 输出结构化 PRD、用户故事、验收标准、待确认问题与来源引用；输出写入不可变 `fc_requirement_version` 和对象存储。
4. 需求负责人通过 G01；后端更新审批事实与 outbox，Workflow 收到 Signal 后继续。
5. 产品、UI、架构 Agent 分别生成类型化 Artifact；每个门禁 G02/G03/G04 只对指定版本决策。
6. G04 通过后生成任务 DAG，解析仓库、依赖、文件冲突域和 Agent 版本，进入开发调度。

### 23.2 并行开发、集成和交付

1. 每个开发任务创建独立工作区/分支，固定基准 Commit；前端根据 OpenAPI 生成客户端，后端实现契约并使用迁移脚本。
2. Activity 完成输出时校验 Schema、Diff、文件敏感规则、测试结果和预算；成功产物写入 Artifact，节点投影只有在校验通过后变为 `succeeded`。
3. 冲突检测以仓库+文件/模块范围加锁；不同任务可并行，冲突任务交由集成 Agent 或人工处理。
4. 集成后触发 GitLab Pipeline；Webhook 或轮询更新 pipeline/MR 状态，重复事件按 event UUID 幂等。
5. G05 质量规则按阻断/警告/豁免判断；G06 由独立测试/评审角色确认；不满足时打回目标节点并生成新 attempt。
6. 通过后创建 MR，进入测试环境部署和 G07 UAT，再经 G08 才允许生产发布或由现有 DevOps 系统接管。
7. 最终交付报告汇总需求、SOP/Agent/模型版本、Commit、测试、部署、审批和回滚信息。

## 24. 验证矩阵与实现退出条件

| 编号 | 验证范围 | 最低验证方式 | 通过证据 |
|---|---|---|---|
| VER-01 | Flyway V001/V002 与 RLS | 真实 PostgreSQL 16+ 迁移、运行账号权限与跨组织读写 | 迁移日志、隔离用例 |
| VER-02 | 身份与项目授权 | OIDC/JWT、项目成员、越权 API、禁用同步 | 权限测试报告 |
| VER-03 | SOP 图与版本 | 非法图、循环、未连接、未授权引用、发布后修改 | 图校验与不可变性测试 |
| VER-04 | Temporal 恢复 | Worker/Server 重启、超时、重试、历史 Replay | 故障注入记录 |
| VER-05 | 幂等与 Outbox | 重复请求、重复 Signal、重复 Webhook、Dispatcher 崩溃 | 外部对象只创建一次的证据 |
| VER-06 | Agent 安全 | 工具越权、命令白名单、路径穿越、提示词注入、密钥扫描 | 负向安全测试报告 |
| VER-07 | Artifact 生命周期 | 版本、checksum、鉴权下载、预览、对比、不可变 | 产物集成测试 |
| VER-08 | GitLab 交付 | 分支、Push、MR、Pipeline、Webhook、受限权限 | 测试项目端到端证据 |
| VER-09 | 质量门禁 | 构建/测试失败、阻断/警告/豁免、独立评审 | 质量报告与审计 |
| VER-10 | 交付与回滚 | 测试环境部署、G07、G08、失败回滚 | 交付演练记录 |
| VER-11 | 知识权限 | 跨项目检索拒绝、来源引用、有效期、重建索引 | 检索安全用例 |
| VER-12 | 观测与成本 | Trace 串联、模型用量、预算超限、告警 | 监控截图/查询结果 |
| VER-13 | 备份恢复 | PG、Temporal DB、对象存储、密钥配置演练 | RPO/RTO 演练报告 |
| VER-14 | 三场景 UAT | 新建产品、功能迭代、缺陷修复 | 真实/脱敏项目验收记录 |

实现退出条件：所有 P0 模块具备 API 契约、数据库迁移/验证、权限和审计、自动化测试与可观测性；所有高风险负向用例被阻断或进入人工处理；未经真实 staging 验证的迁移、Temporal 恢复和发布回滚不得进入生产。

## 25. 前置决策、风险与未完成项

### 25.1 编码前必须关闭的契约缺口

1. 更新 OpenAPI：补全第 21 节 P0 路径，给所有操作添加 operationId、统一错误响应、认证/权限和幂等声明；生成客户端后做兼容测试。
2. 明确 Artifact 类型注册表、JSON Schema、预览/对比协议和第 20.3 节元数据约定。
3. 选择知识向量后端（pgvector 或企业向量服务），把决定落实为迁移或端口配置；在此之前保留 `KnowledgeIndexPort`，不得直接把向量实现耦合进业务服务。
4. 确认审批扩展枚举是否纳入 V1.x；如果纳入，更新 OpenAPI、数据库约束、前端动作和测试，未纳入则前端隐藏扩展动作。
5. 确认企业 OIDC、GitLab、Secret Manager、对象存储、发布系统和数据保留参数，并完成 staging 环境准备。

### 25.2 主要风险和控制

| 风险 | 影响 | 控制 |
|---|---|---|
| AI 输出格式不稳定 | 下游节点无法消费 | Schema 校验、有限修复重试、输出登记为 Artifact |
| 长流程 Worker/外部故障 | 状态卡住或重复副作用 | Temporal 持久化、Activity 幂等、Outbox/Reconciler |
| 多 Agent 文件冲突 | 合并失败或覆盖 | 任务 DAG、冲突域锁、独立 Worktree、集成阶段 |
| 越权与密钥泄露 | 代码/数据安全事故 | RBAC、RLS、Secret Ref、隔离 Pod、Tool Gateway、红队测试 |
| GitLab 规则被绕过 | AI 直接改受保护分支 | 机器人最低角色、Protected Branch/MR、独立发布审批 |
| 知识污染或过期 | 错误上下文进入生成 | 来源引用、有效期、版本、权限过滤和检索评测 |
| 成本失控 | 长时间/大规模模型调用 | 席位/运行/节点 Token 与费用预算、限流、熔断和告警 |
| 文档/实现偏离 | 接口和任务返工 | 需求追踪矩阵、OpenAPI CI、版本化迁移和阶段评审 |

## 26. 源基线静态核查记录

本次文档整理对交付包做了以下静态核查；这些核查不等于生产验证：

| 检查项 | 结果 | 说明 |
|---|---|---|
| 仓库最新代码 | `main` 已在 `142a359`，pull 时无更新 | 初始仓库无业务实现，文档作为首批基线 |
| V001 表数量 | 43 张核心表 | 包含组织、项目、AI 平台、SOP、运行、审批、质量、交付、知识、治理 |
| 带 `organization_id` 的业务表 | 41 张 | 见 `fc_permission` 全局字典、`fc_organization` 以 id 自隔离 |
| V002 RLS 覆盖 | 41 张组织业务表 + `fc_organization` | 逐表比对未发现组织列缺漏；仍需真实数据库执行验证 |
| OpenAPI 路径/操作/Schema | 37 / 52 / 38 | 仅有基线接口，不覆盖全部 P0 产品能力 |
| OpenAPI `operationId` | 0 | 代码生成和追踪前必须补齐 |
| OpenAPI Idempotency-Key 引用 | 10 处 | 需覆盖全部创建/状态命令/副作用接口 |
| OpenAPI 401/403/404/409/422 引用 | 分别 1 / 1 / 3 / 5 / 2 | 错误响应声明不完整，需统一契约整改 |
| 真实数据库/Temporal/GitLab 测试 | 尚未执行 | 需在 staging 按第 24 节验证并留证据 |

## 27. 需求—设计—验证追踪矩阵

| 需求域 | 本设计位置 | 数据/接口基线 | 验证编号 |
|---|---|---|---|
| M01 组织权限、项目边界 | §0.1、§5.3、§10、§20.1–20.2、§21.2 | `fc_organization`/`fc_user`/`fc_role`/RLS；身份和成员 API 待补 | VER-01, VER-02 |
| M02 项目仓库、环境 | §4、§5.5、§6、§20.1、§22.1 | `fc_project`/`fc_repository`/GitLab Adapter | VER-07, VER-08 |
| M03 需求与 PRD | §3、§5.2、§20.3、§23.1 | `fc_requirement`/`fc_requirement_version`/需求 API | VER-07, VER-14 |
| M04 产品设计与原型 | §20.3、§20.6、§21.2 | `fc_artifact` 类型化产物；设计 API 待补 | VER-07, VER-13 |
| M05 UI 设计与规范 | §20.3、§21.2、§22.3 | `fc_artifact`、隔离预览；UI API 待补 | VER-07, VER-14 |
| M06 架构、DDL、OpenAPI、任务 | §5、§20.1、§20.3、§23.1 | `fc_development_task`/依赖、Artifact、OpenAPI | VER-03, VER-08 |
| M07 Agent 岗位与评估 | §3、§20.4、§20.8 | `fc_agent_definition`/`fc_agent_version`；评估 API 待补 | VER-04, VER-06 |
| M08 SOP 编排与发布 | §2.7–2.8、§20.5、§21.2 | `fc_workflow_*`、Vue Flow 2、校验器 | VER-03 |
| M09 运行、调度、恢复 | §2、§20.6、§23.2 | `fc_workflow_run`/`fc_node_execution`/`fc_execution_attempt`/Outbox | VER-04, VER-05 |
| M10 前后端 AI 开发 | §3、§4.3、§20.7、§23.2 | `fc_development_task`、Executor、GitLab | VER-05, VER-08, VER-14 |
| M11 测试与质量 | §11、§20.8、§24 | `fc_quality_rule/check`、`fc_test_case/execution` | VER-09 |
| M12 人工审批 | §2.4、§8.4、§20.6、§20.8 | `fc_approval`、审批 Signal、审批 API | VER-05, VER-09 |
| M13 交付、部署、回滚 | §4.3、§20.7、§23.2 | `fc_delivery`/`fc_deployment_environment`、部署/发布 API | VER-08, VER-10 |
| M14 知识库 | §5.2、§20.9、§21.2 | `fc_knowledge_document/chunk`、Index Port | VER-11 |
| M15 模型、工具、密钥 | §3.3–3.5、§4、§10.2–10.3、§20.4 | `fc_model_*`/`fc_tool_definition`/Secret Ref | VER-06, VER-12 |
| M16 日志、审计、成本 | §5.6、§9.8、§14、§20.6、§22.4 | `fc_audit_event`/`fc_model_usage`/`fc_notification` | VER-05, VER-12 |

---

**文档结束：本设计文档与 `docs/requirements/ForgeCore_Product_Requirements_v1.2.md`、基线 OpenAPI 与数据库迁移共同构成 ForgeCore V1.2 文档基线。**
