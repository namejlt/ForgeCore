# ForgeCore 闭环优化实施记录（2026-12-24）

## 1. 目标与结论

本轮以“真实执行语义、执行安全边界、失败恢复、模板运营、并行编排、无人值守触发”为主线补齐 ForgeCore。完成后：

- 未实现的节点类型不再静默成功，发布前被 `WorkflowGraphValidator` 拒绝。
- 本地与 Temporal 运行时共用条件表达式、汇合规则和节点重试语义。
- 图不再局限于线性顺序：就绪分支并发执行，汇合节点按 `joinRule` 判断，审批退回按图后代精确重置。
- 子进程不再继承控制面密钥；新增可选的 Docker 平台沙箱；K8s Runner 具备共享 PVC 工作区与独立 HOME 的端到端路径。
- 支持失败/阻塞运行从指定节点级联重跑。
- 流程模板升级为数据库资产，支持不可变版本、预检、导入导出、从已有流程保存。
- 新增 Cron 定时计划、启停、立即触发、租约领取和 Outbox 运行创建。
- 节点/Agent 的 Token 与费用预算进入执行期硬拦截。

## 2. 实施步骤

### 2.1 统一图语义

新增 `WorkflowSemantics`：

- 统一 `==` / `!=`、嵌套字段、布尔、数字、字符串条件求值。
- 统一 `all_success` / `none_failed_min_one_success` 汇合规则；被跳过分支不阻断汇合。
- `WorkflowGraphValidator` 仅允许运行时真实支持的节点类型。
- LocalWorkflowStarter 与 SopRunWorkflowImpl 都使用该语义，避免运行时漂移。

### 2.2 真实并行 DAG 与恢复

- 本地调度器按“入边全部解决 → 条件成立 → 提交节点任务”动态调度；独立分支在线程池并发执行。
- Temporal 调度器将同层就绪的非审批节点通过 `Async.function` 并发执行，再统一收集结果。
- 审批退回只重置目标节点及其图后代，独立分支结果保留。
- 新增 `resetNodeExecutions` Activity，保证内存重跑与数据库节点投影一致。
- 新增 `POST /api/v1/runs/{runId}/retry`；支持 `fromNodeKey` 与 `cascade`，并从 `/runs` 页面触发。

### 2.3 执行环境与沙箱

- 新增 `ProcessEnvironment`：子进程环境白名单化，只保留操作系统必需变量与当前节点显式注入的变量。
- `CliProcessRunner`、Git 命令和脚本节点不再继承数据库、对象存储、模型 API 等控制面环境变量。
- 新增 `SandboxSupport`：`process` 与 `docker` 两种模式；Docker 模式使用只读根文件系统、`cap-drop=ALL`、`no-new-privileges`、CPU/内存/PID 限制、独立临时盘、默认拒绝网络和挂载路径映射。
- 本地 CLI 使用独立 HOME；脚本命令使用临时 HOME。
- K8s Runner 支持 `persistentVolumeClaim + subPath` 共享工作区、独立 `/tmp` 与 HOME、可配置 CPU/内存请求与限制、按节点超时设置 Job deadline。

### 2.4 模板目录

迁移 `V010__workflow_template_catalog.sql` 新增模板和模板版本表，并启用 RLS、发布后不可变和防删除触发器。

- 内置 SOP-01～04、LOCAL-01 首次访问时按组织落库。
- 模板版本状态：`draft → published → deprecated`；发布版本不可修改内容。
- 提供预检：图与节点能力、Agent 蓝图、工具定义、项目仓库、CLI 凭据和模型配置提醒。
- 支持模板导出、导入、从已有流程版本保存为模板、按已发布模板版本实例化。
- 前端新增“流程模板库”页面；流程 Studio 新增“存为模板”。

### 2.5 Cron 定时计划

迁移 `V011__run_schedules.sql` 新增 `fc_run_schedule` 并启用 RLS。

- 支持 5 位/6 位 Cron、时区、已发布版本、项目、可选需求和运行输入。
- `RunSchedulePoller` 通过 `FOR UPDATE SKIP LOCKED` 领取到期计划，推进 `next_run_at`，写入 `RunCreated` Outbox 事件。
- 支持启停、立即触发、删除；历史运行独立保留。
- 前端新增“定时计划”页面。

### 2.6 预算与接口文档

- Agent 执行在产生用量后检查节点/版本 Token 与费用预算，超限时不提交 Git、不生成产物并将节点标记失败。
- OpenAPI 增补运行重跑、模板、定时计划路径。
- README、本地运行手册和本实施记录同步更新。

## 3. 自动化验证

- 后端全量 Maven：65 tests，0 failures，0 errors，1 个可选真实 DSH 测试默认跳过。
- 前端：Vitest 19 tests 全部通过；`vue-tsc --noEmit` 通过；Vite 生产构建通过。
- 新增/覆盖测试：
  - `WorkflowSemanticsTest`、`WorkflowGraphValidatorTest`
  - `LocalWorkflowStarterTest`（真实并发分支）
  - `SopRunWorkflowImplTest`（Temporal 并发/重试/路由）
  - `ProcessEnvironmentTest`、`SandboxSupportTest`
  - `RunnerJobManifestFactoryTest`
  - `RunRetryIntegrationTest`
  - `WorkflowTemplateIntegrationTest`
  - `RunScheduleIntegrationTest`
  - `DatabaseMigrationIntegrationTest`（V001～V011）

## 4. 真实运行验证

环境：真实 PostgreSQL 16.16（端口 55432）、本地 profile API（8080）、Vite 控制台（5173）、真实 Git 本地仓库、真实 Node 子进程、真实 Chrome。

结果证据：

- `.forgecore-data/runtime-optimization-result.json`
- `.forgecore-data/runtime-ui-result.json`
- `.forgecore-data/optimization-templates.png`
- `.forgecore-data/optimization-schedules.png`

验证内容：

1. 两个 1.2 秒命令节点并行执行：节点耗时 1344ms / 1376ms，整次运行墙钟 1960ms，显著低于串行和。
2. 真实 `flaky.js` 首次失败将运行置为 `blocked`；调用按节点重跑后复用工作区恢复并完成，事件链包含 `run.retry`。
3. 模板目录返回内置与自定义模板；LOCAL-01 预检通过、实例化发布、导出后以新标识导入成功；已有流程保存为模板成功。
4. 定时计划以 5 位 Cron 创建并规范化为 6 位，立即触发得到运行，运行完成，随后停用并删除。
5. 真实 Chrome 验证模板库、模板预检抽屉、定时计划创建弹窗、流程 Studio“存为模板”按钮和运行页；页面错误、控制台错误、失败 HTTP 均为 0。

## 5. 尚需后续演进的边界

- 个人/共享出站 Runner 守护进程尚未实现；当前远程执行以 K8s Job + 共享工作区为主。
- Docker 沙箱已完成命令构造、安全参数和路径映射单测；当前开发机未安装 Docker，因此本轮未在本机启动容器实跑。
- 当前环境没有可用的 K8s 集群，K8s Runner 以 Manifest 和共享工作区测试验证，仍需 staging 集群验收。
- 复杂 LOOP 循环、子流程递归、技能库/MCP 服务器目录管理和 Agent 演化回放仍属于后续阶段。
