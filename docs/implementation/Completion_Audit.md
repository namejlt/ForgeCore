# ForgeCore 完成度审计（V1.5）

**审计日期**：2026-12-22
**结论**：本地可开发、可测试的 V1.5 核心平台已完成并通过自动化回归；已使用真实 Chrome 完成登录、13 个主要页面巡检、完整 DeepSeek Harness 需求开发端到端流程、运行控制与审批、质量豁免、代码评审等真实浏览器验证。目标环境连接器需要 staging 验收，受控范围外的能力已在 PRD 3.2 明确暂缓。

## 需求矩阵

| 模块 | 当前证据 | 状态 |
|---|---|---|
| M01 组织、用户与权限 | 本地认证、账号失败锁定、Refresh 轮换、组织/部门/用户/角色/成员、项目角色校验、禁用撤销 Token；`CoreFlowIntegrationTest` 与 `DatabaseMigrationIntegrationTest` | 核心完成；OIDC 接入为后续边界 |
| M02 项目与仓库 | 项目 CRUD/生命周期/技术规范、多仓库绑定、连通性检查/解绑、环境；CoreFlow 覆盖 | 核心完成；真实 GitLab 连通性需目标环境 |
| M03 需求与 AI 分析 | 版本化需求、分析运行、PRD 落新版本、版本对比、终止、附件、通用批注、G01 状态联动；CoreFlow 覆盖 | 核心完成；DeepSeek Harness 真实分析与 PRD 写入已本地验证；生产模型质量仍需评估 |
| M04 产品设计与原型 | 结构化页面/原型 Artifact 类型、Schema 校验、对象存储、预览/版本/批注；Artifact 页面与通用 Annotation API | 结构化 Artifact 完成；高级设计编辑器不在首期范围 |
| M05 UI 设计资产 | `ui_design_system`/`ui_page_impl` Artifact、HTML/JSON 预览、版本与访问权限 | 结构化资产完成；Figma 替代型工具明确不建设 |
| M06 架构与开发任务 | 架构/数据库/OpenAPI/ERD/任务 Artifact 类型，任务 DAG 校验、任务产物查询、GitLab MR | 核心完成；DeepSeek Harness 已在本地真实仓库实现并推送；目标仓库质量仍需验收 |
| M07 Agent 与模型 | 不可变 Agent 版本、发布、项目级凭据冒烟评估、输出 Schema 校验、Tool Gateway 授权/白名单/工具定义审计、确定性模型路由与用量成本；Temporal/CLI 测试 | 核心完成；DeepSeek Harness 冒烟评估与完整执行已由浏览器实测；企业 Secret/模型供应商连通待 staging |
| M08 SOP 设计器 | Vue Flow 2 画布、节点配置、条件边、图校验、SOP-01–04 模板、草稿/发布/回滚、版本详情、不可变快照；前端 build 与工作流测试 | 核心完成；循环/子流程/大规模并行按 PRD 3.2 暂缓 |
| M09 运行与恢复 | Temporal Workflow/Activity、拓扑排序、条件路由、暂停/恢复/取消、审批回退、取消清理待办审批、Outbox、运行 SSE、投影对账；Temporal 测试运行时 | 核心完成；LocalWorkflowStarter 暂停/恢复/取消与阻塞恢复已由浏览器实测；真实 Temporal 持久化恢复待 staging |
| M10 前后端开发 | Codex CLI Java Runner、多仓库工作区、Git 提交/推送、Diff、Artifact、独立代码评审；CoreFlow 真实本地 Git | 核心完成；真实 DeepSeek Harness 本地已验证；真实 Codex/K8s 隔离待目标环境 |
| M11 质量门禁 | 默认阻断规则、质量检查、限时豁免、测试用例/执行、门禁报告、质量页面 | 核心完成；本地 npm test、BLOCK→豁免→PASS 闭环已由浏览器实测；企业 CI 真实执行器待接入 |
| M12 审批 | 七动作、补充信息往返、拒绝后阻塞与恢复生成新审批、升级/超时升级、项目角色/指定审批人、详情/历史、幂等 Outbox；CoreFlow/Temporal/浏览器验证 | 核心完成；企业通知渠道待接入 |
| M13 交付与发布 | MR/Pipeline/Webhook、Pipeline 触发、G07/G08、部署/验收/回滚、交付报告、交付页面 | 核心完成；真实 GitLab/发布系统演练待 staging |
| M14 知识库 | 上传/原文下载、分块、全文、向量 SPI、访问范围、有效期/过期清理、重建索引；CoreFlow 覆盖文本与过期 | 核心完成；V004 无 pgvector 文本降级已实测；向量检索待 PostgreSQL 扩展环境 |
| M15 模型、工具与安全 | 模型/工具目录、Tool Gateway 授权审计、SecretRef 校验、GitLab REST/Webhook 去重、模型健康、工具白名单；无明文密钥 | 核心完成；Vault/K8s Secret 适配与真实 SSH/API 访问待企业环境 |
| M16 可治理与可观测 | 追加式审计、通知、成本/吞吐、模型用量、模型健康、SSE；Actuator 健康检查 | 核心完成；OTel/告警/备份恢复为运维环境交付项 |

## 自动化回归证据

- 后端 clean test：**47 tests（46 通过、1 个可选真实 DSH 测试默认跳过），0 failures，0 errors**。
- 前端：**7 tests，typecheck pass，production build pass**。
- 数据库：真实 PostgreSQL 16.16 迁移、RLS、非特权运行账号验证；V004 在无 pgvector 时验证文本模式降级，向量列仍需带 vector 扩展环境验收。
- 工作流：Temporal 测试运行时验证审批回退和条件边分支。
- 存储与 Git：真实文件系统对象存储、临时本地 Git 仓库、多仓库工作区、提交/推送验证；已完成 DeepSeek Harness 真实需求开发端到端流程。

## 真实浏览器回归（2026-12-22）

使用真实 Chrome + Playwright Core 验证并通过：

- 13 个主要页面巡检（工作台、项目、需求、产物、Agent、SOP、运行、审批、质量、评审、交付、知识库、审计）无 page error / console error。
- 登录按钮真实点击触发登录请求并进入工作台；退出登录返回登录页且清除本地 Token，无 401 控制台错误。
- 完整 DeepSeek Harness 需求开发闭环：浏览器触发需求分析、G01、开发 Agent、真实 Git 分支推送、重新克隆执行 7 项 `npm test`、质量记录、G05、QUALITY_GATE、G06，Run 最终 `completed`。
- Agent 冒烟评估使用项目级凭据绑定返回 successRate=1；需求版本对比显示字段变化与校验和。
- 运行控制：暂停、恢复、取消可用；取消后无残留待处理审批。
- 审批动作：`provide_information` → 补充信息重新激活 → `reject` 阻塞运行 → 运行页恢复 → 新审批 → `approve` 完成。
- 质量豁免：阻断失败使报告 `BLOCK`，申请豁免后恢复 `PASS`。
- 独立代码评审：`changes_requested`、`rejected`、`approved` 三种结论均成功；项目暂停/激活、需求附件上传/删除成功。

本次浏览器验收发现并修复的问题：登录表单缺少 `:model`、多部分上传摘要超长与 scope 截断、登出空响应处理与 401 重挂载、取消运行遗留审批、冒烟评估项目级凭据回退及 SQL 拼写错误、工作流按项目过滤、Agent 版本 ID 展示。

## 发布阻断项（不是本地开发遗漏）

进入 staging/production 前仍需：

1. 在 `pgvector/pgvector:pg16` 或企业 PostgreSQL 镜像中验证 V004 向量列创建与向量检索。
2. 配置真实 Temporal、GitLab、Kubernetes Runner、对象存储、发布系统和 Secret Manager，并完成故障注入/RPO-RTO 演练。
3. 按企业环境完成 OIDC/SSO、Vault/K8s Secret 适配器接入与生产发布审批演练。
4. 由 QA 执行真实三种场景 UAT（新建产品、功能迭代、真实缺陷修复）。

本审计不把上述外部环境验收冒充为本地已通过。

## 本地真实端到端验证（2026-12-22）

本机使用以下真实组件完成一次需求开发闭环：

- 数据库：PostgreSQL 16.16，Flyway 自动执行 V001–V007。
- API：Spring Boot 4.2.1，`local` profile，Outbox + LocalWorkflowStarter，文件对象存储。
- Agent CLI：DeepSeek Harness `dsh`，模型路由到本地 OpenAI 兼容网关 `deepseek-v4.1-flash`。
- Git：本地 bare 仓库，ForgeCore 自动克隆、提交并推送 `forgecore/run/RUN_ID` 分支。
- 流程：分析 Agent、G01、开发 Agent、G05、QUALITY_GATE、G06。

实际结果：

- DeepSeek Harness 模型调用 2 次，合计 21056 tokens。
- 需求分析生成 Requirement Version 2 与 `requirement_prd` Artifact。
- 开发 Agent 生成 `src/discount.js` 与 `test/discount.test.js`，`test_report` Artifact 已创建。
- 重新克隆推送分支并执行 `npm test`，7 个测试全部通过。
- 记录 1 个通过的阻断质量检查和 1 个通过的测试执行，质量门禁决策为 `PASS`。
- G01、G05、G06 审批完成，Run 最终状态为 `completed`，审计事件与模型用量记录完整。

该证据证明 V1.5 本地运行模式、DeepSeek Harness CLI 适配、Outbox 本地工作流、质量门禁与真实 Git 交付链路可工作。企业 Temporal、GitLab、Kubernetes、S3 与 Vault 仍需 staging 验收。
