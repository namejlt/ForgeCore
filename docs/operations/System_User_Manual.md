# ForgeCore 系统使用手册

**更新日期**：2026-12-22 
**适用版本**：ForgeCore V1.5 
**适用对象**：产品、研发、测试、项目管理与平台管理员

## 1. 访问地址与登录信息

本地联调环境：

- 系统前端：`http://127.0.0.1:5173`
- 后端 API：`http://127.0.0.1:8080/api/v1`
- 健康检查：`http://127.0.0.1:8080/api/v1/health`

本地演示管理员账号：

- 组织编码：`FORGECORE`
- 用户名：`admin`
- 密码：`LocalAdmin123!`

该账号仅用于本地演示。生产环境必须使用企业身份体系或修改后的管理员凭据，并启用 HTTPS 与安全 Cookie。

登录步骤：

1. 打开前端地址。
2. 在登录页输入组织编码、用户名与密码。
3. 登录成功后进入工作台。
4. 右上角可查看当前用户并退出登录。

## 2. 角色与权限说明

平台管理员角色 `ADMIN` 可管理组织级目录、模型、工具、全部项目与审批；项目成员按项目角色控制操作范围：

- `owner`：项目负责人，可管理项目、仓库、流程和审批。
- `manager`：项目经理，可管理项目与流程，并参与业务、质量与发布审批。
- `product`：产品角色，可处理需求、产品与设计类审批。
- `developer`：开发角色，可处理开发、质量与评审相关操作。
- `tester`：测试角色，可处理质量、测试与评审相关操作。
- `operator`：交付运维角色，可处理部署与发布审批。
- `viewer`：只读查看为主，可查看项目与运行信息。

独立代码评审要求评审人必须是实现人之外的项目成员。

## 3. 主界面模块

登录后左侧导航包含：

- 工作台：项目数、运行数、待审批数概览。
- 项目：项目创建、编辑、技术栈、开发规范、仓库绑定、暂停与归档。
- 需求：需求创建、需求分析、附件、版本与版本差异。
- 产物：PRD、架构、测试报告、交付报告等产物查看与版本对比。
- Agent：Agent 定义、不可变版本、模型绑定、执行配置、发布与冒烟评估。
- SOP 编排：可视化流程设计、节点配置、连线、校验与发布。
- 运行：流程运行列表、发起运行、运行详情、节点执行、审计事件、暂停/恢复/取消。
- 审批：待审批列表、7 种审批动作、补充信息、返工目标与升级。
- 质量：质量门禁报告、质量检查记录、测试摘要与豁免。
- 评审：独立代码评审发起与结论提交。
- 交付：交付单、环境、部署、发布验收与回滚。
- 知识库：文档上传、全文检索、重建索引与过期管理。
- 审计与分析：追加式审计、模型成本明细、运行吞吐与平均耗时。

## 4. 项目管理与仓库配置

### 4.1 新建项目

1. 进入“项目”页面，点击“新建项目”。
2. 填写项目标识、名称、默认分支与描述。
3. 创建成功后，系统自动将当前用户加入项目成员并生成默认质量规则。
4. 点击“编辑”可维护开发规范、技术栈 JSON、构建配置 JSON 与项目设置。
5. 开发规范会作为 Agent 的项目上下文参与执行。

### 4.2 绑定代码仓库

1. 在项目行点击“仓库”。
2. 填写 GitLab 实例 URL、GitLab 项目 ID、命名空间、项目路径、Clone URL、Web URL。
3. 填写凭据 SecretRef，例如 `env:FORGECORE_GIT_TOKEN`，禁止填写明文 Token。
4. 选择仓库角色：`primary`、`frontend`、`backend`、`shared` 或 `infra`。
5. 保存后可点击“检查连通性”，查看仓库状态。
6. 本地 bare 仓库可直接填写本地路径作为 Clone URL。

### 4.3 项目状态

- `active`：可正常发起需求与运行。
- `paused`：暂停新工作，保留历史数据。
- `archived`：归档项目，不再作为日常操作对象。

## 5. 需求管理与需求分析

### 5.1 创建需求

1. 进入“需求”页面，选择项目。
2. 点击新建需求，填写需求标识、标题、类型、优先级与需求描述。
3. 需求类型支持产品、功能、缺陷、技术债与变更。
4. 优先级支持 critical、high、medium、low。
5. 需求描述中建议写清业务规则、输入输出、异常处理、验收标准与测试要求。

### 5.2 启动 AI 需求分析

1. 在需求行点击“分析”。
2. 选择已发布的工作流版本。
3. 分析 Profile 默认使用 `standard_prd_analysis`。
4. 提交后系统创建 Run 并返回运行 ID。
5. 分析 Agent 完成后，系统生成 PRD 与需求版本 2，并进入 G01 人工门禁。
6. 在“审批”页面处理 G01 后，需求状态与后续流程继续推进。

### 5.3 需求附件与版本对比

- 需求附件支持上传并存储到对象存储。
- 需求版本会保留原始输入、PRD Markdown、PRD JSON、用户故事、验收标准、待确认问题与质量摘要。
- 在需求详情中可对比不同版本，查看字段变化与校验和差异。

## 6. Agent 与模型配置

### 6.1 新建 Agent

1. 进入“Agent”页面，点击“新建 Agent”。
2. 选择项目，填写 Agent 标识、名称、角色类型与说明。
3. 点击“版本与发布”进入版本管理。
4. 选择执行器与模型配置，填写系统提示词。
5. 在“执行配置 JSON”中填写执行器类型与沙箱参数。
6. 点击创建草稿版本，确认无误后点击“发布”。
7. 可点击“冒烟评估”进行最小执行验证。

### 6.2 DeepSeek Harness 执行配置

页面默认执行配置为 Codex；使用 DeepSeek Harness 时，将执行配置 JSON 改为：

```json
{
 "cliKind": "deepseek-harness",
 "sandboxMode": "workspace-write",
 "effort": "high"
}
```

说明：

- `cliKind` 推荐使用 `deepseek-harness`，后端同时兼容 `dsh` 别名。
- `sandboxMode` 支持 `read-only` 与 `workspace-write`；分析类 Agent 建议使用 `read-only`。
- `effort` 可选 `low`、`medium`、`high`、`max`。
- Agent 凭据绑定使用 `providerKind=deepseek-harness` 与 `secretRef=env:FORGECORE_DEEPSEEK_API_KEY`。
- 模型 Provider、模型配置、工具定义与凭据绑定属于平台目录能力，本地可通过 API 完成配置，具体请求见 `docs/operations/Local_Runbook.md`。

### 6.3 Codex 执行配置

```json
{
 "cliKind": "codex",
 "codexSandboxMode": "workspace-write",
 "effort": "high"
}
```

Codex 凭据绑定使用 `providerKind=codex` 与 `secretRef=env:FORGECORE_CODEX_API_KEY`。

## 7. SOP 工作流编排

### 7.1 创建工作流

1. 进入“SOP 编排”，点击新建工作流。
2. 选择项目，填写工作流标识、名称、类别与说明。
3. 类别支持 `product_delivery`、`feature_iteration`、`bugfix`、`refactor`、`maintenance`、`custom`。
4. 打开设计器，可在画布上添加节点并连线。

### 7.2 节点类型

- `START`：唯一开始节点。
- `END`：唯一结束节点。
- `AGENT`：绑定已发布 Agent 版本，执行 AI 任务并生成产物。
- `HUMAN_GATE`：人工门禁，配置 `approvalCode` 与 `approvalType`。
- `QUALITY_GATE`：读取运行质量报告，执行质量门禁判断。
- 其他类型包括脚本、Git、构建、测试、部署、条件、并行、汇合、循环与子流程；当前本地推荐使用 DAG 线性流程。

### 7.3 节点配置建议

Agent 节点：

- `agentVersionId`：绑定已发布版本。
- `timeoutSeconds`：节点超时时间，建议 600 到 1800 秒。
- `maxTokens`：节点预算。
- `config.taskPrompt`：该节点的具体任务指令。
- `config.outputArtifactType`：例如 `requirement_prd` 或 `test_report`。
- `config.artifactKey` 与 `config.artifactName`：产物键与名称。

人工门禁节点：

- `config.approvalCode`：例如 G01、G05、G06。
- `config.approvalType`：business、architecture、quality、release 等。

### 7.4 校验与发布

1. 保存工作流版本。
2. 执行图校验。校验要求：唯一 START、唯一 END、所有节点从 START 可达、所有节点可到达 END、无环。
3. 校验通过后点击发布。
4. 只有已发布版本才能用于需求分析或手动发起运行。

## 8. 运行与监控

### 8.1 发起运行

1. 进入“运行”页面，点击“发起运行”。
2. 选择项目、SOP 工作流与已发布版本。
3. 可关联需求与目标仓库，填写运行名称和任务摘要。
4. 提交后 Outbox 自动驱动本地工作流执行。

### 8.2 运行详情

在运行列表点击“详情”可查看：

- 当前状态、当前节点、工作流版本、Temporal/本地运行标识。
- 节点执行列表、状态、重试次数与输出快照。
- Token 与成本统计。
- 审计事件流。

### 8.3 运行控制

- 暂停：仅运行中状态可用。
- 恢复：暂停或阻塞状态可用。
- 取消：未完成运行可用。

常见运行状态：`queued`、`running`、`waiting_approval`、`paused`、`blocked`、`completed`、`failed`、`cancelled`。

## 9. 审批中心

进入“审批”页面可查看当前待处理门禁。点击“处理审批”选择动作：

- `approve`：通过。
- `approve_with_changes`：修改后通过，需要填写当前运行下的产物版本 ID。
- `request_changes`：打回修改，需要填写返工目标节点 Key 与反馈。
- `provide_information`：要求补充信息，后续由请求方提交补充内容。
- `escalate`：升级审批，可指定目标审批人与升级原因。
- `reject`：拒绝。
- `cancel`：取消。

当门禁状态为 `information_required` 时，审批人可点击“提交补充信息”，提交后审批重新激活。

审批动作会写入追加式审计记录，并推进或阻塞对应运行。

## 10. 质量中心

1. 进入“质量”页面，选择项目与运行。
2. 点击“查询报告”查看门禁结果、阻断项、豁免项与检查列表。
3. 点击“记录质量检查”填写检查编码、结果、是否阻断与摘要。
4. 对失败、错误或警告检查可申请限时豁免，填写豁免原因与 ISO 截止时间。
5. 所有阻断失败均未豁免时，质量门禁决策为 `BLOCK`；非阻断问题为 `WARN`；全部通过为 `PASS`。
6. 页面同时展示测试执行摘要。

## 11. 产物中心

进入“产物”页面可按项目筛选，查看 PRD、架构文档、测试报告、交付报告等产物。支持：

- 查看产物详情与版本列表。
- 查看文本内容预览。
- 对比两个版本的差异，二进制产物不做文本行对比。
- 按产物类型、产物键筛选。

## 12. 独立代码评审

1. 进入“评审”页面，选择项目。
2. 点击“发起评审”，填写实现人用户 ID、评审人用户 ID，可选关联运行与任务。
3. 评审人必须与实现人不同。
4. 评审人可提交通过、要求修改或拒绝，并填写评审意见。

## 13. 交付与发布

1. 进入“交付”页面，选择项目。
2. 可先创建交付环境，例如 development、test、staging、production。
3. 点击创建交付，选择运行、仓库、源分支、目标分支与标题。
4. 创建后可执行部署、发布审批、验收与回滚操作。
5. 交付详情可查看 MR、Pipeline、部署记录、发布版本与部署引用。

本地环境中，真实 GitLab MR、Pipeline 与发布系统适配器需要目标环境配置；本地 bare 仓库适合验证提交与分支推送。

## 14. 知识库

1. 进入“知识库”页面，选择项目。
2. 点击“上传文档”，填写标题、可选来源 URI 与有效期，选择文件上传。
3. 上传后系统自动分块并建立索引。
4. 在“知识检索”输入问题或关键词，查看命中片段、文档版本与匹配分数。
5. 在文档列表点击“重建索引”可重新分块索引。

无 pgvector 扩展时使用全文检索；配置 pgvector 后可启用向量检索能力。

## 15. 审计、成本与效能

进入“审计与分析”页面可查看：

- 模型总成本与提供方成本明细。
- 调用次数、输入 Token、输出 Token。
- 运行状态分布与平均完成耗时。
- 最近 100 条追加式审计事件。

本地真实 DeepSeek Harness 运行会记录 `providerCode=deepseek-harness` 的模型调用与 token 用量。

## 16. 推荐的标准需求开发流程

1. 创建项目，维护技术栈与开发规范。
2. 绑定 primary 仓库并配置 SecretRef。
3. 配置模型 Provider、Model Config、工具定义与 Agent CLI 凭据绑定。
4. 创建分析 Agent 与开发 Agent，分别发布只读与 workspace-write 版本。
5. 创建 SOP：START、分析 Agent、G01、开发 Agent、G05、QUALITY_GATE、G06、END。
6. 为分析节点配置 `requirement_prd` 产物，为开发节点配置 `test_report` 产物。
7. 校验并发布 SOP 版本。
8. 创建需求，写清验收标准与测试要求。
9. 在需求页启动分析，选择已发布 SOP 版本。
10. 在审批页处理 G01，等待开发 Agent 完成并推送分支。
11. 本地或流水线执行测试，在质量页记录通过的检查与测试执行。
12. 处理 G05，确认质量门禁为 PASS。
13. 处理 G06，等待 Run 变为 completed。
14. 在产物页查看 PRD 与测试报告，在运行详情和审计页核对节点、Token、成本与事件。

## 17. 常见问题

### 17.1 无法登录

检查组织编码、用户名、密码是否正确，以及后端健康检查是否返回 UP。

### 17.2 页面提示未授权或 401

Access Token 过期后前端会尝试刷新；刷新失败时请重新登录。

### 17.3 需求分析或开发节点失败

依次检查：

- API 进程是否继承了 `FORGECORE_DEEPSEEK_API_KEY`。
- 凭据绑定 SecretRef 是否正确。
- 模型 Provider 的 Base URL 是否可访问。
- `dsh` 是否在 API 进程 PATH 中。
- 运行详情中的节点错误与审计事件。

### 17.4 Run 一直处于 queued

检查 Outbox 是否启用、数据库连接是否正常、`fc_outbox_event` 是否有失败事件。本地模式应启用 `forgecore.outbox.enabled` 与 `forgecore.local-runtime.enabled`。

### 17.5 质量门禁为 BLOCK

在质量页查看阻断失败项，修复后重新记录通过检查，或由有权限用户申请限时豁免。

### 17.6 本地没有 pgvector

V004 会自动跳过向量列并保留全文索引。需要验证向量检索时，请使用带 pgvector 的 PostgreSQL 16 镜像。

## 18. 安全与数据说明

- 禁止在页面、项目配置、Agent 配置或文档中填写明文 API Key 与 Git Token。
- 统一使用 SecretRef，例如 `env:FORGECORE_DEEPSEEK_API_KEY`。
- 本地演示管理员密码仅用于本机验证，不得用于生产环境。
- `.forgecore-data/` 为本地运行数据目录，已加入 `.gitignore`，包含本地数据库、工作区、Artifact、演示仓库与运行结果。
- 本地联调手册见 `docs/operations/Local_Runbook.md`。

