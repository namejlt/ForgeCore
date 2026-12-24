# LoopForge 架构分析与 ForgeCore 对齐设计

> **历史分析说明**：本文是 2026-12-22 的 LoopForge 对齐背景与交互设计分析，部分“本次落地”和“后续方向”描述已随 2026-12-24 实现变化。当前功能与契约以 `docs/implementation/Implementation_Status.md`、`docs/README.md` 和 OpenAPI/Flyway 为准。

**日期**：2026-12-22
**参考源码**：`D:\code\github\Tencent\LoopForge`
**目标**：以 LoopForge 的工作台、流程画布、任务编排和真实 CLI 执行链路为参照，将 ForgeCore 从“治理与审批平台”补齐为可在本地真实交付项目的 AI Agent 研发工作台。

## 1. 结论先行

LoopForge 的核心不是单个聊天框或流程图，而是一条完整闭环：

1. **对话工作台**承接用户意图，允许选择项目、执行器、模型、审批模式和工作区。
2. **需求/任务**把对话沉淀为可追踪的交付对象，而不是一次性消息。
3. **LOOP 流程画布**把角色、脚本、审批、子流程、条件路由和产物契约编排成可发布的 DAG。
4. **运行引擎**以快照、租约、节点尝试、工作区、审批、返工和事件证据执行流程。
5. **真实 Agent CLI**（Codex、DeepSeek Harness 等）在隔离 HOME 和受控工作区中执行，输出 JSONL 事件、usage 和产物。
6. **本地 Git / 远程 Git**把执行结果落到分支、提交、推送和 MR/PR，并保留可审计证据。

ForgeCore 原有优势在组织、权限、审批、质量门禁、交付、知识库和审计；本次改造的重点是把 LoopForge 的“对话建任务 → 画布编排 → 真实运行 → 本地交付”主链路接到这些治理能力上，并保持统一视觉语言。

## 2. LoopForge 总体架构

LoopForge 是 Go 模块化单体 + 独立 Runner + 内嵌 Web 的架构，参见 `docs/architecture.md`：

| 层 | 目录 | 职责 |
|---|---|---|
| 控制面 | `cmd/agentflow` | API、Worker 或组合进程 |
| 执行面 | `cmd/agentflow-runner` | 个人/共享执行机器、CLI 执行、工作区与沙箱 |
| 协议面 | `cmd/agentflow-mcp`、`cmd/agentflow-gate-mcp` | 公共 MCP 与结构化 gate 结果 |
| 引擎 | `internal/engine` | LOOP 图、调度、租约、沙箱生命周期、并行分支、恢复和交付 |
| 持久化 | `internal/repo` | 按业务域拆分的 MySQL Repository |
| API | `internal/httpapi` | HTTP/MCP Handler，按业务域拆分 |
| 运行时 | `internal/runtime`、`internal/runner` | 执行器协议、凭据、隔离、产物、Git、工作区 |
| 前端 | `web` | 内嵌工作台、流程设计器、运行记录、审批、知识库、设置 |
| 外部集成 | `internal/tracker`、`internal/gitegress`、`internal/gitwork` | 需求/PR/Git 适配 |

LoopForge 没有为公开版另建一套引擎或内存存储，而是复用同一套用户、Token、仓库、运行和交付契约；这一点对 ForgeCore 的启示是：**UI 改造和本地 CLI 接入必须复用既有运行/审计模型，不能做一套旁路 Demo**。

## 3. LoopForge 的交互设计

### 3.1 壳层与视觉系统

`design.md` 明确了以下约束：

- 56px 全局图标栏 + 桌面默认 304px 二级侧栏 + 主内容区。
- 主表面、图标栏、文字、分隔线、选中态全部使用 CSS 变量，浅色/深色共用同一布局。
- 侧栏卡片使用 14px 上下留白、16px 圆角、细边框；首页输入区最大 768px。
- 产物抽屉默认 440px，窄工作区改为覆盖面板。
- 悬停只改变颜色/覆盖层/图标内部，不移动按钮和列表行；动效遵循 `prefers-reduced-motion`。
- 模型菜单 240px 宽、12px 圆角、最大高度 420px。

这套语言同时用于工作台、流程设计、运行详情、审批、知识库和设置，保证“工具感”一致，而不是各页面各自设计。

### 3.2 对话工作台

LoopForge 工作台（`web/app/workbench.js`、`web/app/composer.js`）不是普通聊天页，具备：

- Main Bot 对话、会话侧栏、历史会话和新建会话。
- 项目、仓库、执行器、模型、审批模式和运行环境选择。
- `@` 引用角色、技能、需求、LOOP 和仓库，让对话能引用真实上下文。
- 需求创建/编辑时选择 LOOP，并展示流程步骤、声明产物和运行前检查。
- 产物抽屉、附件、预览、下载、工作区打开和终端/浏览器能力。
- 对话和 LOOP 共用角色、执行器和交付追踪；Main Bot 可以创建需求、派发运行、控制或接管 LOOP。

因此“对话”是入口，“任务/需求”是交付载体，“运行”是执行实例，三者不是互相替代关系。

### 3.3 任务/需求到运行

LoopForge 的需求列表和需求详情承担交付追踪：

- 需求包含标题、描述、项目、流程绑定、状态、当前版本、运行记录、产物和审批。
- 从对话创建的需求会保留对话上下文，并可绑定到指定 LOOP。
- 运行记录展示节点状态、重试、审批、token/成本、产物、Git 分支/提交和事件时间线。
- 审批页把等待人工决策的节点集中呈现，支持通过、拒绝、补充信息、重试、暂停/恢复等动作。

## 4. LoopForge 流程画布设计

LoopForge 流程设计器由 `web/app/flows.js`、`flow-canvas.css`、`flow-palette.js`、`flow-viewport.js` 等组成，关键特征：

1. **画布结构**：左侧节点 Palette、中间点阵画布、右侧属性 Inspector、底部缩放/适配/撤销重做工具条、右下角 MiniMap。
2. **节点视觉**：自定义节点卡片，带彩色左侧边条、图标/角色、节点名称、类型/标签、状态、输入输出端口；选中态、运行态、失败态使用稳定语义色。
3. **连线与路由**：贝塞尔连线，支持条件标签、默认分支、失败打回目标；属性面板可配置路由标签或 JSON artifact/JSON Pointer 条件。
4. **节点配置**：Agent 节点绑定角色/执行器/提示词/输出契约；Script/Command 节点配置脚本语言和内容；Approval 节点配置审批人/动作；SOP 节点引用子流程。
5. **高级执行配置**：最大尝试次数、最大返工轮数、返工策略（只修失败项/整步重做）、工作区重建脚本、join 规则等。
6. **设计器辅助**：流程切换/搜索、配置检查、模板创建、AI 编排入口、只读模式、画布缩放与适配。
7. **发布语义**：草稿、发布版本、历史版本、回滚和运行快照相互分离；运行绑定不可变版本，而不是直接读取当前画布。

## 5. LoopForge 编排与执行语义

### 5.1 节点类型与图校验

`internal/engine/workflow_graph.go` 校验节点类型：`agent`、`approval`、`sop`、`script`、`command`。Agent/Approval 需要角色或审批配置，SOP 需要合法的子流程引用并防止自引用，脚本节点需要语言与内容，且对图结构、边和条件进行校验。

### 5.2 条件路由、跳过与汇合

`internal/engine/workflow_routing.go` 和 `docs/sop-conditional-routing.md` 定义了：

- Route label：Agent 提交 `route`（字符串或数组），脚本写入 `LOOPFORGE_ROUTE_FILE`。
- JSON artifact：按 artifact 名、JSON Pointer、JSON 标量比较。
- 多条条件可同时匹配；无条件边继续执行；默认边仅在没有条件命中时选中。
- 未选中的分支标记为 `skipped`，不会执行。
- join 规则支持 `all_success` 与 `none_failed_min_one_success`；设计器会对不合适的 join 给出警告。
- 重试或打回上游会重新评估条件；旧分支结果保留在历史中但标记为 stale，不进入下游 artifact 输入。
- 路由决策写入 `route.decided` 事件，角色配置指纹在运行开始时冻结，重放时校验，避免运行中改角色导致不可复现。

### 5.3 运行生命周期

`internal/engine` 包含运行启动、租约、调度、节点执行、暂停/恢复/取消、恢复、工作区重建、并行分支和交付等模块。其设计重点：

- 运行拥有不可变 spec/snapshot，节点执行有独立 attempt、输入输出快照、错误和重试记录。
- 执行机器通过 lease 领取任务，支持心跳、过期恢复和重复投递保护。
- 同一 run 的工作区可复用，支持 checkpoint/restore 和分支重建。
- 审批、等待人工输入、阻塞和失败是不同状态，恢复时能定位到具体节点/attempt。
- 每个关键动作写运行事件和审计事件，供 UI 时间线和排障使用。

## 6. Agent CLI 与运行环境

### 6.1 CLI 适配

LoopForge 在 `internal/runtime` 中为 Codex、DeepSeek Harness 等提供独立 Provider 和协议适配：

- Codex：`codex exec --json`，通过 `-c` 注入配置，独立 `CODEX_HOME`，支持 resume session、model/reasoning effort、MCP 配置和 JSONL 事件解析，参见 `provider_codex.go`。
- DeepSeek Harness：`dsh` 命令、独立 `DSH_HOME`、模型/BaseURL 配置、MCP 插件注入、session/usage/工具事件解析，参见 `agent_cli.go`。
- 统一协议层把不同 CLI 的流式输出归一化为文本、工具调用、usage、session 和终态事件。
- 凭据按执行器/用户/项目绑定注入，进程环境隔离，避免把宿主登录态或密钥泄露给无关任务。

### 6.2 工作区、沙箱与 Git

`docs/conversation-workspaces.md` 和 `internal/runtime`/`runner` 展示了工作区模型：

- 工作区是运行环境而不是一次 checkout；可按项目/会话/运行绑定，支持 Docker 或 native sandbox。
- 同一 run 复用工作区，支持 checkpoint、restore、重建和并发占用控制。
- Git 凭据按当前执行用户注入，HTTPS 使用 askpass、SSH 使用受控 key，设置 `GIT_TERMINAL_PROMPT=0`。
- Agent 在受控工作区中自行 clone/checkout/commit/push/merge/开 PR；平台负责边界、审计和交付记录。
- 本地 Git 项目与远程仓库共享同一套仓库/分支/提交/推送语义。

## 7. ForgeCore 对齐方案与本次落地

| LoopForge 能力 | ForgeCore 本次落地 | 关键文件 |
|---|---|---|
| 56px Rail + 304px Sidebar + 浅/深主题 | 重写应用壳层、设计令牌和登录页 | `frontend/apps/console/src/App.vue`、`styles.css`、`LoginView.vue` |
| 对话工作台、会话列表、执行器/模型选择 | 新 Workbench，真实调用 Codex/dsh CLI，支持对话建任务和启动运行 | `WorkbenchView.vue`、`AssistantService.java`、`AssistantController.java` |
| 需求/任务承载交付 | 会话可创建 Requirement，并绑定流程运行 | `AssistantService.java`、`V008__loopforge_workspace.sql` |
| 流程画布、Palette、Inspector、MiniMap | LoopForge 风格 Studio，支持节点/边编辑、缩放、适配、撤销重做、校验、模板创建、发布 | `WorkflowsView.vue`、`FlowNode.vue`、`FlowEdge.vue` |
| 本地/远程 Git | 支持 `provider=local` 绑定、初始化本地 Git、工作区 clone/复用、执行后提交并更新本地默认分支 | `LocalGitService.java`、`RepositoryService.java`、`GitWorkspaceService.java` |
| Agent 真实执行 | Agent 节点注入需求/PRD/上游输出/反馈，调用真实 CLI，记录 usage/artifact | `AgentExecutionService.java`、`CodexCliProvider.java` |
| Script/Test/Build 真实执行 | TEST/BUILD/QUALITY/GIT 等节点执行真实命令并记录证据 | `AgentExecutionService.java`、`GitWorkspaceService.java` |
| 条件路由/跳过/审批/返工/恢复 | 本地 DAG 执行器补齐条件边、跳过传播、多 attempt、审批/返工/阻塞恢复 | `LocalWorkflowStarter.java` |
| 运行详情/事件时间线 | Runs 双栏详情、节点输出/错误、Git 提交、事件时间线、暂停/恢复/取消/对账 | `RunsView.vue`、`RunService.java` |
| 模板一键生成已发布流程 | `LOCAL-01` AI 本地交付模板：分析 Agent → 编码 Agent → 测试 → 完成 | `WorkflowService.java`、`WorkflowController.java` |

### 7.1 本次新增数据模型

`V008__loopforge_workspace.sql` 新增/调整：

- `fc_repository.provider` 支持 `local`，新增 `local_path`，本地仓库允许无 `credential_secret_ref`。
- `fc_conversation_session`、`fc_conversation_message`：会话与消息，带组织 RLS。
- `fc_requirement.conversation_session_id`：需求关联对话上下文。

### 7.2 真实运行链路

1. 用户在 Workbench 选择项目和执行器，通过对话明确需求与验收标准。
2. 点击“从对话创建任务”，调用真实 CLI 整理任务 JSON，失败时回退到规则提取；创建 Requirement。
3. 选择已发布的本地交付流程，启动 Run；Run 绑定不可变流程版本和需求。
4. 分析节点调用真实 CLI 生成 PRD/验收标准；编码节点复用同一 run 工作区，注入 PRD 与上游输出，真实修改文件。
5. 测试/构建节点执行真实命令；Git 节点提交到运行分支并 ff-only 更新本地默认分支；质量/测试证据写入运行结果。
6. 运行详情展示节点、输出、错误、Git 信息和事件；运行完成后可在本地仓库独立验证项目与提交。

## 8. 当前实现边界（2026-12-24 更新）

LoopForge 对齐分析中提出的本地对话工作台、画布、本地 Git、真实 CLI、审批返工、并行 DAG、模板目录与定时计划已完成本地闭环验证。当前边界为：

- DAG 多出边并行分支、条件汇合、节点重试和按节点级联重跑已实现；显式 `PARALLEL/JOIN/LOOP/SUBFLOW/CONDITION/DEPLOY` 节点类型未开放，发布校验会拒绝。
- 本地 `process` 模式执行环境已白名单化；Docker 沙箱层已实现并通过参数/路径测试，但开发机无 Docker，需目标环境实机验收。
- K8s Runner 已支持共享 PVC 工作区、独立 HOME/临时盘和资源配置；真实集群验收仍待 staging。
- 个人/共享出站 Runner 守护进程尚未实现；当前不宣称支持个人机 Runner。
- 复杂循环、子流程递归、技能/MCP 服务器完整目录、Agent 演化/市场等继续延期，不作为当前已完成能力。
- 当前实现与 API 契约以 `docs/implementation/Implementation_Status.md`、OpenAPI V1.5 和 Flyway V001–V011 为准。
## 9. 参考源码索引

- LoopForge 视觉规范：`design.md`
- LoopForge 架构：`docs/architecture.md`
- 对话工作区：`docs/conversation-workspaces.md`
- 原生 CLI：`docs/conversation-native-cli.md`
- 条件路由：`docs/sop-conditional-routing.md`
- 流程画布：`web/app/flows.js`、`flow-canvas.css`、`flow-palette.js`
- 工作台：`web/app/workbench.js`、`composer.js`
- 引擎：`internal/engine/workflow_graph.go`、`workflow_routing.go`、`run_state.go`
- 运行时：`internal/runtime/provider_codex.go`、`agent_cli.go`
- 执行机：`internal/runner`
- 数据迁移：`migrations/`
