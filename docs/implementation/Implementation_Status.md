# ForgeCore V1.5 实施状态

**日期**：2026-12-22
**范围**：产品需求 V1.2 + 技术设计 V1.2 的可执行核心实现；最新契约为 OpenAPI V1.5。

## 已实现范围

| 范围 | 实现 |
|---|---|
| 身份与组织 | 本地 Argon2id、RS256 Access JWT、Refresh Cookie 原子轮换/撤销、账号失败锁定、管理员 Bootstrap；组织/部门/用户/角色/权限、用户禁用即撤销 Refresh Token、项目成员与项目角色 |
| 项目与仓库 | 项目创建/详情/编辑/暂停/激活/归档、技术栈/构建配置/开发规范、默认质量规则；多 GitLab 仓库绑定、连通性检查/解绑、仓库凭据引用；部署环境 |
| 需求与产物 | 五类需求、版本追加、分析运行、AI PRD 结果写入新版本、版本对比、终止、附件对象存储；12 类 Artifact Schema 校验、版本化、预览、对比、签名下载 URL、任务产物查询；通用实体批注 API |
| Agent 与模型 | Provider/Model/Tool 目录、模型配置健康检查、Agent 版本发布、冒烟评估、输出 JSON Schema 校验、Tool Gateway 授权/白名单/工具定义审计、模型路由与用量记录；Codex CLI Runner |
| SOP 与运行 | Vue Flow 2 设计器、节点编辑、图校验、SOP-01–04 模板、条件边持久化与路由、草稿/发布/回滚、不可变快照；Temporal Workflow/Activity、DAG 拓扑、暂停/恢复/取消、打回返工、反馈注入、审批信号幂等、Outbox、运行 SSE、投影对账 |
| 审批 | 七种动作、补充信息往返、升级、超时升级通知（不自动放行）、项目角色/指定审批人校验、审批详情/历史、G01 与需求状态联动 |
| 质量与评审 | 默认阻断质量规则、规则/检查/限时豁免、测试用例与执行记录、质量报告、独立代码评审（实现人/评审人分离） |
| 交付与发布 | GitLab MR/Pipeline/Webhook 去重、Pipeline 触发、G07/G08 门禁、测试/生产部署记录、验收、回滚、交付报告 |
| 知识库 | 上传/原文下载、分块、全文检索、可选 pgvector 向量检索、Embedding Provider SPI、访问范围过滤、有效期、过期清理、重建索引 |
| 治理 | 通知、追加式审计、模型用量记录、成本/吞吐分析、SSE 运行投影、模型供应商配置健康 |
| 前端 | 14 个业务页面；Vue Flow SOP 设计器、需求附件/版本对比、项目配置/仓库检查、审批七动作、产物预览/对比、质量/交付/知识/审计页面；幂等请求与 401 刷新重试 |

## 自动化验证结果

### 后端

执行：

```cmd
set JAVA_HOME=D:\sys\jdk21
set PATH=D:\sys\jdk21\bin;D:\sys\maven\bin;%PATH%
mvn -s D:\download\forgecore-maven-settings.xml -f backend/pom.xml clean test
```

结果：**47 个测试（46 通过、1 个可选真实 DSH 测试默认跳过）**，0 failures / 0 errors：

- `forgecore-domain`：17 个测试，覆盖审批策略、Artifact/JSON Schema、知识分块、质量门禁、运行状态机、任务 DAG、SOP 图校验。
- `forgecore-cli-runner`：14 个测试，覆盖 Codex 与 DeepSeek Harness CLI 配置、JSONL 解析、结果聚合与错误归一化；其中 1 个真实 DSH 可选测试默认跳过。
- `forgecore-app`：16 个测试，其中：
  - `DatabaseMigrationIntegrationTest`：真实嵌入式 PostgreSQL 16.16 执行 V001/V002/V003/V004/V005/V006/V007；V004 在无 pgvector 时验证文本模式降级，使用非 Owner、非 BYPASSRLS 运行账号验证 RLS（含需求附件与批注表）。
  - `CoreFlowIntegrationTest`：真实 PostgreSQL + 文件对象存储 + 本地 Git 仓库，覆盖项目/组织/目录/Agent/SOP/需求/附件/产物/多仓库/审批超时/补充信息/代码评审/交付/Webhook/Pipeline/部署/回滚/报告/知识过期/治理/成本/用量/项目权限，并新增取消运行时清理待处理审批与节点执行的回归断言。
  - `IdempotencyFilterIntegrationTest`：真实数据库验证 JSON 写请求幂等重放、哈希冲突、失败重试和长 URI scope。
  - `OutboxDispatcherIntegrationTest`：验证 varchar 类型的 aggregate_id 可被领取并启动 Run。
  - `SopRunWorkflowImplTest`：Temporal 测试运行时验证打回回退和条件分支路由。
  - 新增 Tool Gateway、SOP 模板、工作流版本对比/回滚、运行投影对账、运行 SSE、组织/部门/用户管理、标注与需求附件测试断言。
  - GitLab HTTP、SecretResolver、S3/FS 存储、CLI Runner 清单、认证等单元测试。

### 前端

```cmd
cd frontend/apps/console
pnpm generate:api
pnpm typecheck
pnpm test
pnpm build
```

结果：类型检查通过；Vitest **7 个测试通过**（含登录提交、空响应 API 兼容、幂等头与状态标签测试）；Vite 生产构建通过；Node 26 下通过测试初始化文件兼容 localStorage 与 matchMedia。

## 目标环境待验证项

以下路径已实现代码和自动化替代验证，但当前开发机没有目标基础设施，不能声称已完成生产验收：

- **V004 pgvector**：V004 已在无 pgvector 的 PostgreSQL 16.16 上以文本模式通过条件迁移；向量列创建与检索仍需在带 pgvector 的 PostgreSQL 16 镜像中验证。
- **真实 Temporal 集群**：测试运行时已验证工作流逻辑；需验证 Worker 重启、Activity 重试、历史 Replay、Outbox 持久化和真实持久化存储。
- **真实 GitLab**：REST/Webhook 已通过本地 HTTP 与真实数据库验证；需验证企业 GitLab 实例的 Project Access Token 权限、MR、Pipeline 和 Webhook 签名/Token。
- **真实 Kubernetes**：Job 清单安全字段已测试；需验证 InCluster API、Runner ServiceAccount/RBAC、Pod 日志和网络白名单。
- **真实 MinIO/S3**：Filesystem 已实测；需验证目标 MinIO/S3 endpoint、桶权限、生命周期和签名 URL。
- **发布系统与 Secret Manager**：Webhook 发布适配器、`env:`/`file:` 已实现；`vault:`/`k8s:` 需企业 Secret 适配器，生产发布/回滚需在目标 DevOps 演练。

## 受控差异

- 首期使用本地账号过渡，OIDC/SSO 保留接入边界；不在本次本地环境配置企业 IdP。
- Agent 已认证 Codex CLI 与 DeepSeek Harness CLI；其他模型/工具通过 Provider/Tool SPI 扩展。
- 高复杂度循环、子流程和大规模并行按 PRD 3.2 暂不启用；当前支持 DAG、条件边路由、暂停/恢复/取消和审批回退。
- 生产发布由 GitLab/现有 DevOps 系统执行；ForgeCore 负责门禁、审批、MR、状态投影与审计，不持有默认生产合并权限。

## 2026-12-22 本地运行与 DeepSeek Harness 增量

- 新增 `DeepSeekHarnessCliProvider`、`DeepSeekHarnessJsonlParser` 与 `CliResultCollector`：支持 `deepseek-harness` 规范名与 `dsh` 别名、独立 DSH_HOME、模型 Patch、stdin 任务输入、session、usage 汇总、tool 事件解析与错误归一化。
- 修复 DSH 进程退出码为 0 但 `final.reason.kind` 为错误时被误判成功的问题。
- 新增 `LocalWorkflowStarter` 与 `application-local.yml`：本地模式不依赖 Temporal Server，通过 Outbox 执行 DAG、人工门禁、审批回传、暂停/恢复/取消。
- 新增 `CredentialBindingController` 与 `CredentialBindingService`：仅保存 SecretRef，支持 env、file、vault、k8s 方案。
- 修复 Spring Boot 4 模块化后 Flyway 未自动执行的问题，增加 `spring-boot-starter-flyway`；启动时自动执行 V001–V007。
- 修复长 URI 幂等 scope 截断 64 位 SHA-256 导致 500 的问题。
- 修复 Outbox `aggregate_id` 为 varchar 时按 UUID 强转失败的问题。
- 修复 Node 26 下 Vitest jsdom localStorage 与 Node 内置实现冲突的问题。
- 真实端到端验证：本地 PostgreSQL 16.16、local profile、DeepSeek Harness CLI、本地 OpenAI 兼容网关、2 次模型调用、21056 total tokens、分析 PRD、G01/G05/G06、真实 Git 推送分支、7 个 `node:test` 用例通过、2 个 Artifact、Requirement Version 2、质量门禁 `PASS`、Run `completed`。
- 可选真实集成测试 `DeepSeekHarnessLiveIntegrationTest` 在 `FORGECORE_DSH_LIVE_TEST=true` 时运行并通过 1 项；默认全量测试会跳过该项。
- 本地运行与配置说明见 `docs/operations/Local_Runbook.md`。

## 2026-12-22 真实浏览器验证与缺陷修复

在 local profile、本地 PostgreSQL 16.16、DeepSeek Harness CLI、本地模型网关和真实 Chrome（Playwright Core）下完成完整浏览器验收：

- 修复登录按钮点击无反应：登录表单补充 `:model="form"`，新增 `LoginView.spec.ts` 验证登录请求与路由跳转。
- 修复多部分上传 500：`MultipartIdempotencyService.scope` 不再错误截取 64 位摘要；新增 64 位 `multipartHash`，避免 129 字符摘要超过 `varchar(128)`；需求附件、产物、知识库上传均通过真实浏览器验证。
- 修复退出登录：`apiFetch` 支持 200/204 空响应体；前端登出先清理本地认证再跳转，并避免退出过程中重新挂载受保护页面触发 401。
- 修复取消运行后审批残留：`RunService` 取消运行时关闭待处理/升级/待补充审批，并结束等待中的节点执行；集成测试与真实浏览器均验证无残留审批。
- 修复冒烟评估凭据解析：`AgentEvaluationService` 在无显式 SecretRef 时回退到项目级 `agent_cli` 绑定；修复 `expires_at ^> now()` SQL 拼写；真实浏览器点击“冒烟评估”返回 `successRate=1`。
- 修复工作流与项目过滤：需求分析、手动发起运行仅展示当前项目工作流并重置关联选择。
- Agent 版本列表展示版本 ID，便于 SOP 节点绑定；测试环境补充 localStorage 与 matchMedia 兼容。
- 真实浏览器验证通过：13 个主要页面巡检无 page error / console error；完整 DeepSeek Harness 需求开发闭环（分析与开发 Agent、G01/G05/QUALITY_GATE/G06、真实 Git 分支与 7 项 `npm test`、PRD/Test Report Artifact、Requirement Version 2、质量 PASS、Run completed）；Agent 冒烟评估；需求版本对比；质量豁免 BLOCK→PASS；运行暂停/恢复；审批补充信息/拒绝→blocked→恢复→新审批→通过；取消无残留审批；代码评审三种结论；项目暂停/激活；需求附件上传/删除；退出登录。
- 自动化回归：后端 **47 tests（46 通过、1 个可选真实 DSH 测试默认跳过），0 failures / 0 errors**；前端 **7 tests 通过**，`typecheck` 与 `vite build` 通过。

## 2026-12-22 LoopForge 风格工作台与真实本地交付

### 已实现

- 前端壳层重做为 LoopForge 风格：56px 图标栏、304px 二级侧栏、浅/深主题、统一卡片/按钮/表单/状态样式；新增对话工作台、LoopForge 风格流程 Studio（Palette、节点卡片、贝塞尔边、Inspector、MiniMap、缩放/适配/撤销重做、配置检查、模板创建、发布）、本地 Git 项目卡片与运行详情双栏。
- 后端新增 V008 迁移：会话/消息表、需求会话关联、本地仓库 provider/local_path 支持。
- 本地 Git 支持：项目创建/仓库绑定可初始化本地 Git；运行工作区克隆、复用、执行命令、提交、推送回本地 origin，并在默认分支干净时以 ff-only 更新。
- 新增 Assistant API 与真实 CLI 对话：Codex CLI 与 DeepSeek Harness 均通过统一 Runner 执行，可对话创建 Requirement 并从会话启动 Run。
- 新增 LOCAL-01“AI 本地交付流程”模板：需求分析 Agent → 编码实现 Agent → 运行测试 → 完成；从模板创建时自动生成并发布角色版本、绑定节点、补齐工具定义。
- Agent 节点注入需求/PRD/上游输出/反馈，支持 Artifact 与用量记录；SCRIPT/TEST/BUILD/QUALITY/GIT 节点真实执行命令并写入证据；支持条件边、跳过传播、多 attempt、审批/返工/阻塞恢复。
- Codex CLI 支持 Windows 下通过 stdin 传入系统提示词与任务，新增节点级 networkAccess 配置（映射为 sandbox_workspace_write.network_access=true）；运行节点 JSONB 输出改为文本返回，运行页兼容 JSONB wrapper 解析。

### 真实本地交付验证

使用真实 Chrome（Playwright）+ 真实 Codex CLI / DeepSeek Harness + 本地 PostgreSQL 完成“新建纯静态个人博客站点”闭环：

- 对话工作台：Codex 与 DeepSeek Harness 均真实返回；会话记录中同时存在 provider=codex 与 provider=deepseek-harness。
- 任务创建：从对话提取并创建 Requirement（LOCAL-BLOG-SITE-MVP-321447）。
- 流程画布：LOCAL-01 模板创建并发布，Studio 真实渲染节点/连线/Inspector。
- Run：`92b20a56-b292-4848-885d-bf3f013b2509`，状态 `completed`；analyze、implement、verify 三个节点均 succeeded；verify 节点真实执行 `npm test`。
- 本地 Git：`D:/code/local-projects/forgecore-blog-321447`，分支 `main`，提交 `34804aa feat: ForgeCore run 92b20a56`，工作区干净。
- 生成项目独立验证：`npm test` 24 项通过、`npm run build` 生成 15 个静态页面、`npm run test:e2e` 8 项 Playwright E2E 通过；另用真实 Chrome 通过本地静态服务访问首页、详情、标签筛选，并在 375/768/1280 视口确认无横向溢出、无 page/console error。
- ForgeCore Run UI 真实验证：运行详情显示“已完成”、3 个节点真实输出与 Git 提交 `34804aa49 · 已推送`，无 page/console error；证据保存于 `.forgecore-data/forgecore-run-ui-result.json`、`generated-blog-browser-result.json` 与相关截图。
- 自动化回归：后端全量 Maven 测试通过（0 failures / 0 errors，1 个可选真实 DSH 测试默认跳过）；前端 `pnpm typecheck`、7 项 Vitest、`pnpm build` 全部通过。

## 2026-12-22 四项 LoopForge 交互修复

- 对话与运行 Markdown：新增安全的轻量 Markdown 渲染器与 `MarkdownContent` 组件，支持标题、列表、任务列表、粗体/斜体、行内代码、代码块、引用、表格与链接；工作台消息、任务描述、运行节点摘要和审批依据统一渲染，运行分析节点的 PRD JSON 会自动提取 `prdMarkdown` 展示。
- 运行进度一致性：运行时会为 start/end/quality_gate 等确定性节点写入节点执行记录，条件跳过节点写入 skipped；新增 V009 数据修复迁移，回填历史已完成运行缺失的控制/质量节点、修正残余 running 节点并关闭终态运行的陈旧审批。已完成运行节点进度与流程定义一致，UI 增加状态/节点不一致保护提示。
- 单栏伸缩侧边栏：移除旧 56px 图标栏与 304px 二级侧栏并存结构，统一为单个可折叠侧栏；折叠时只保留图标与图标提示，展开时显示图标和完整菜单，状态持久化到 localStorage。
- 审批上下文：审批 API 详情补充 run、project、requirement（含 PRD/验收标准）、workflow 快照、节点执行、待审产物、审批历史和 decisionPayload；审批页重做为 LoopForge 风格双栏工作台，支持查看流程节点进度、任务内容、上游输出、PRD、产物原文、历史并在同一页面完成决策，审批表单固定在底部且内容区独立滚动。
- 真实验证：后端 Maven 全量测试通过；前端 typecheck、10 项 Vitest、生产构建通过；真实 Chrome 验证四项修复均通过，页面异常与控制台错误为 0，证据见 `.forgecore-data/four-fixes-browser-result.json` 与 `.forgecore-data/fix-0*.png`。

## 2026-12-23 待确认同步与本地恢复补完

- “待我确认”红点改为由真实待办数量驱动：登录后、路由切换、15 秒轮询以及审批操作后同步刷新；待办为空时红点立即消失，登出时归零。后端 pending 查询同时过滤已完成、失败、取消和终止运行的陈旧审批。
- 修复审批通过后本地运行永久阻塞：根因是 API 重启丢失 `LocalWorkflowStarter` 内存控制对象，Outbox 的审批信号找不到控制对象后被忽略。新增节点投影恢复状态、无控制对象时自动恢复执行、启动时 `LocalRunRecovery` 扫描孤儿运行，并自动跳过已成功/已跳过节点。
- 流程工作台补齐多本地仓库选择并随会话运行传给后端；工作流校验新增 `maxAttempts` / `joinRule` 合法性检查与条件汇合默认规则的明确警告；远程 Runner 补齐节点 `networkAccess` 元数据向 Codex CLI 环境的传递。
- 顶部全局搜索由占位改为真实索引：可在项目、需求、流程、运行之间搜索并定位目标，目标页支持 URL 参数高亮或打开对应画布/详情；索引 30 秒刷新。
- 自动化回归：后端全量 Maven 测试通过（0 failures / 0 errors，1 个可选真实 DSH 测试默认跳过）；前端 typecheck、10 项 Vitest、生产构建通过。真实 Chrome 验证侧栏伸缩、红点归零恢复、全局搜索定位、流程 Inspector、5/5 运行详情、Markdown 和审批上下文，页面异常与控制台错误为 0，证据见 `.forgecore-data/loopforge-update-browser-result.json` 与 `.forgecore-data/update-0*.png`。
- 实跑回归：`5e343206-0f99-453e-9a26-60ef1d9da0e5` 在审批恢复后进入真实 Codex CLI 执行 `implement` 节点，持续生成完整项目代码、单元测试、仿真测试、E2E 与性能脚本；最终命中该历史流程配置的 `timeoutSeconds=1800` 而进入 `blocked`，证明阻塞不再是审批信号丢失。Agent 超时诊断已归一化为 `CLI_TIMEOUT`，节点输出会明确显示 `Agent CLI timed out after ... seconds`，不再只展示 MCP 警告。
