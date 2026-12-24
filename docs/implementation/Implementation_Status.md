# ForgeCore 当前实施状态

**更新日期**：2026-12-24
**当前契约**：OpenAPI V1.5，Flyway V001–V011
**结论**：本地开发与验证闭环可运行；企业外接环境（真实 Temporal 集群、GitLab、K8s、S3/Vault、pgvector）仍需目标环境验收。未实现能力不得按已完成对外宣称。

## 1. 当前已实现范围

| 模块 | 当前实现 |
|---|---|
| 身份与组织 | 本地 Argon2id、RS256 Access JWT、Refresh Cookie 轮换/撤销、账号锁定、管理员 Bootstrap；组织/部门/用户/角色/权限、项目成员与角色、用户禁用 |
| 项目与仓库 | 项目 CRUD/生命周期、技术栈/构建配置/开发规范、默认质量规则；本地 Git 与 GitLab 仓库绑定、连通性检查、解绑；部署环境元数据 |
| 需求与产物 | 五类需求、版本化分析、PRD/验收标准/待确认问题、版本对比、终止、附件；12 类 Artifact Schema 校验、版本、预览、对比和对象存储 |
| Agent 与模型 | Provider/Model/Tool 目录、模型健康与用量；Agent 不可变版本、发布、冒烟评估、输出 Schema 与工具白名单；Codex CLI、DeepSeek Harness Java Runner |
| 工作流设计 | Vue Flow 2 画布、节点 Inspector、条件边、校验、草稿/发布/回滚、不可变流程版本；未实现节点类型在校验阶段拒绝 |
| 模板目录 | V010 模板与不可变模板版本、RLS；内置/组织/项目模板、预检、JSON 导入导出、从已有流程保存、按已发布模板实例化；前端模板库 |
| 运行调度 | LocalWorkflowStarter 与 Temporal 共用条件和汇合语义；基于就绪节点并发执行 DAG；节点重试、审批返工、目标子树重置、按节点级联重跑、暂停/恢复/取消；Outbox、SSE、投影对账 |
| 定时计划 | V011 Cron 计划与 RLS；5/6 位 Cron、时区、启停、立即触发、租约领取、推进下次执行时间并创建 Run；前端定时计划页 |
| 执行隔离 | 子进程环境白名单、独立 HOME、Git 凭据隔离；`process`/`docker` 沙箱模式；K8s Job 共享 PVC + subPath、临时盘、资源配置与客户机服务账号限制 |
| 审批与质量 | 七种审批动作、补充信息、升级、超时升级、角色/指定审批人；质量规则、检查、限时豁免、测试用例/执行、质量报告、独立代码评审 |
| 交付与知识 | GitLab MR/Pipeline/Webhook 去重、环境部署、验收、G08、回滚、交付报告；知识上传、分块、全文/向量 SPI、范围与有效期、重建索引 |
| 治理与观测 | 追加式审计、通知、模型成本、运行吞吐、投影对账、模型健康、Tool Gateway 授权审计；节点/Agent Token 与费用预算硬拦截 |

## 2. 明确的未实现/延期边界

- 复杂 LOOP 循环、子流程递归、显式 `PARALLEL/JOIN/CONDITION/DEPLOY` 节点类型不开放，校验器会拒绝；并行能力通过 DAG 多出边分支实现。
- 个人/共享出站 Runner 守护进程尚未实现；当前远程执行为 K8s Job 路径。
- OIDC/SSO、Agent 市场/自我进化、多租户 SaaS、生产自主发布不做。
- Docker 沙箱和 K8s 共享工作区已完成代码及单元测试；当前开发机无 Docker/K8s，需在目标环境实跑验收。
- 真实 Temporal 持久化集群、GitLab、S3、Vault/K8s Secret、pgvector 需 staging/production 验收。

## 3. 自动化验证

- 后端全量 Maven：**65 tests，0 failures，0 errors，1 skipped**；跳过项为可选真实 DeepSeek Harness 集成测试。
- 前端：Vitest **19 tests** 通过；`vue-tsc --noEmit` 通过；Vite production build 通过。
- 数据库：V001–V011 在 PostgreSQL 16.16 上执行，包含模板表、定时计划表、RLS 与现有迁移回归。
- 新增自动化覆盖：
  - 条件/汇合语义与未实现节点校验；
  - Local 并发分支、Temporal 并发/重试/路由；
  - 子进程环境白名单、Docker 参数和路径映射；
  - K8s 共享 PVC/资源配置；
  - 运行按节点重跑、模板注册/预检/导入导出、Cron 计划领取与触发。

## 4. 真实运行验证

验证环境：PostgreSQL 16.16、`local` profile API、真实本地 Git 仓库、真实 Node 子进程、Vite 控制台和真实 Chrome。

| 场景 | 结果 |
|---|---|
| 并行 DAG | 两个约 1.3s 节点并行，整次运行墙钟 **1960ms** |
| 失败恢复 | `flaky` 节点失败后运行 `blocked`；按节点重跑复用工作区恢复并完成 |
| 模板 | 预检通过、实例化发布、导出后导入、从已有流程保存均成功 |
| 定时计划 | 5 位 Cron 规范化为 6 位，立即触发运行并完成，随后停用删除 |
| 浏览器 | 模板库、预检抽屉、定时计划弹窗、流程 Studio“存为模板”和运行页正常；页面/控制台/失败请求均为 0 |

证据文件：
- `.forgecore-data/runtime-optimization-result.json`
- `.forgecore-data/runtime-ui-result.json`
- `.forgecore-data/optimization-templates.png`
- `.forgecore-data/optimization-schedules.png`

## 5. 目标环境待验收

进入 staging/production 前仍需：

1. 真实 Temporal 持久化集群：Worker 重启、Activity 重试、Replay、历史兼容。
2. 真实 GitLab：MR、Pipeline、Webhook 去重、Protected Branch/Approval Rule。
3. 真实 K8s：共享 PVC 挂载同路径、Job 权限、日志、超时和资源限制。
4. 真实 Docker 沙箱：CLI/Node/Git 工具链镜像、网络策略和只读根文件系统兼容。
5. S3/MinIO、Vault/K8s Secret、pgvector 向量检索。
6. 生产规模、成本预算、告警、备份恢复和安全演练。

详细设计与历史实现证据见 `Closed_Loop_Optimization_2026-12-24.md`；当前接口契约以 OpenAPI V1.5 和 V001–V011 迁移为准。
