# ForgeCore 完成度审计

**更新日期**：2026-12-24
**契约基线**：OpenAPI V1.5、Flyway V001–V011
**结论**：本地可开发、可测试、可真实运行的研发工作台闭环已建立；当前完成度按“本地已验证”和“目标环境待验收”区分，未实现能力不列入已完成。

## 1. 模块矩阵

| 模块 | 当前证据 | 状态 |
|---|---|---|
| M01 组织与权限 | Argon2id、JWT/Refresh 轮换、组织/部门/用户/角色、项目成员、RLS 测试 | 核心完成；OIDC/SSO 未接入 |
| M02 项目与仓库 | 项目生命周期、技术栈/构建配置、本地 Git、GitLab 绑定/检查/解绑 | 核心完成；真实 GitLab 待 staging |
| M03 需求与分析 | 五类需求、版本与分析、PRD/验收标准、附件、对比和终止 | 核心完成；模型质量需评估 |
| M04 产品设计资产 | 结构化页面/原型 Artifact、Schema、预览、版本、批注 | 核心完成；高级设计器不做 |
| M05 UI 资产 | `ui_design_system`/`ui_page_impl` Artifact、HTML/JSON 预览 | 核心完成；Figma 替代不建设 |
| M06 架构与任务 | 架构/DB/OpenAPI/ERD/任务 Artifact、任务 DAG、MR 交付 | 核心完成 |
| M07 Agent 与模型 | 不可变 Agent 版本、发布、冒烟评估、工具白名单、Token/成本 | 核心完成；企业模型/Secret 待验收 |
| M08 SOP 与模板 | Vue Flow 2、条件/并行 DAG、汇合、校验、版本/回滚；V010 模板目录、预检、导入导出 | 核心完成；循环/子流程/显式控制节点未开放 |
| M09 运行与恢复 | Local/Temporal 调度、并发分支、重试、按节点级联重跑、审批返工、暂停/恢复/取消、Outbox、SSE、对账；V011 Cron 计划 | 核心完成；真实 Temporal/K8s 持久化待 staging |
| M10 开发执行 | Codex/DSH Runner、多仓库工作区、本地 Git 提交/推送；环境白名单、Docker 沙箱层、K8s 共享工作区 | 核心完成；Docker/K8s 目标环境实跑待验收 |
| M11 质量与评审 | 质量规则/检查/豁免、测试用例/执行、报告、独立评审 | 核心完成；真实企业 CI 待接入 |
| M12 审批 | 七种动作、补充信息、升级、超时、角色/指定审批人、详情历史 | 核心完成；企业通知渠道待接入 |
| M13 交付发布 | GitLab MR/Pipeline/Webhook、部署、验收、G08、回滚、报告 | 核心完成；真实 GitLab/发布系统待 staging |
| M14 知识库 | 上传/下载、分块、全文检索、向量 SPI、范围/有效期、重建索引 | 核心完成；pgvector 存储待环境验收 |
| M15 工具与安全 | Tool Gateway、授权/审计、SecretRef 校验、模型健康、沙箱和预算硬限制 | 核心完成；Vault/K8s Secret 待验收 |
| M16 可观测与治理 | 审计、通知、模型成本、运行吞吐、投影对账、Actuator | 核心完成；OTel/告警/备份恢复属运维交付 |

## 2. 当前验证证据

- 后端：**65 tests，0 failures，0 errors，1 skipped**。
- 前端：Vitest **19 tests** 通过，typecheck 与 production build 通过。
- 数据库：PostgreSQL 16.16 上迁移到 V011；RLS、非特权账号和迁移语法回归通过。
- 真实运行：并行 DAG、失败节点重跑、模板预检/实例化/导入/保存、Cron 计划触发完成。
- 浏览器：模板库、定时计划、流程 Studio 和运行页无页面错误、控制台错误或失败 HTTP。

证据文件位于 `.forgecore-data/`：`runtime-optimization-result.json`、`runtime-ui-result.json`、`optimization-templates.png`、`optimization-schedules.png`。

## 3. 发布前阻断项（环境验收）

1. Temporal 持久化集群：恢复、Replay、Activity 重试和历史兼容。
2. GitLab 与发布系统：MR、Pipeline、Webhook 去重和回滚。
3. K8s：共享 PVC、Job 权限、日志、超时与资源限制。
4. Docker 沙箱：实际工具链镜像、网络策略和只读根文件系统兼容。
5. S3/MinIO、Vault/K8s Secret、pgvector、备份恢复与告警。

## 4. 当前明确延期

- 复杂 LOOP、子流程递归、显式 `CONDITION/DEPLOY` 节点。
- 个人/共享出站 Runner 守护进程。
- Agent 市场/自我进化、多租户 SaaS、无人工审批的生产自主发布。
