# ForgeCore 本地运行手册

**更新日期**：2026-12-24
**适用模式**：`local` profile，不依赖 Temporal Server、GitLab、Kubernetes 或外部对象存储。
**当前迁移**：V001–V011。

## 1. 本地运行基线

- API 使用 `application-local.yml`：启用 `LocalWorkflowStarter`、Outbox、本地对象存储和 Cron 定时计划轮询。
- 运行镜像/代码以当前工作区为准；迁移到 V010 模板目录、V011 定时计划。
- Agent CLI 支持 Codex CLI 与 DeepSeek Harness；未实现节点类型在发布前被校验拒绝。
- 本地默认 `process` 执行模式会清理子进程继承环境，仅注入节点需要的最小变量；生产隔离应使用 Docker 沙箱或受控 K8s Runner。

## 2. 本地依赖

已验证路径示例（按实际环境调整）：

- JDK 21：`D:\sys\jdk21`
- Maven 3.9+：`D:\sys\maven`
- Node.js 20+：`D:\sys\node`
- pnpm：可用 `pnpm.cmd`
- Git：命令行可用
- PostgreSQL 16：Docker Compose，或本机 embedded PostgreSQL
- DeepSeek Harness：`dsh` 在 PATH；Codex：`codex` 在 PATH

```powershell
$env:JAVA_HOME='D:\sys\jdk21'
$env:Path='D:\sys\jdk21\bin;D:\sys\maven\bin;D:\sys\node;' + $env:Path
java -version
mvn -version
node --version
dsh --version
```

## 3. 启动 PostgreSQL

### 3.1 Docker Compose

```powershell
docker compose -f compose.dev.yaml up -d postgres
```

### 3.2 本机 embedded PostgreSQL（无 Docker）

仓库本地数据目录示例为 `.forgecore-data/local-pg`：

```powershell
$pgctl='D:\code\github\ForgeCore\.forgecore-data\local-pg\pgsql\bin\pg_ctl.exe'
$data='D:\code\github\ForgeCore\.forgecore-data\local-pg\data'
$log='D:\code\github\ForgeCore\.forgecore-data\local-pg\pg.log'
& $pgctl -D $data -l $log start
```

首次使用需先执行 `initdb` 并创建 `forgecore` 数据库；`postgresql.conf` 至少设置：

```text
port = 55432
listen_addresses = '127.0.0.1'
```

停止：

```powershell
& $pgctl -D $data stop
```

## 4. 启动后端 API

### 4.1 构建与测试

```powershell
$env:JAVA_HOME='D:\sys\jdk21'
$env:Path='D:\sys\jdk21\bin;D:\sys\maven\bin;' + $env:Path
mvn -f backend/pom.xml test
mvn -f backend/pom.xml -pl forgecore-app -am package -DskipTests
```

### 4.2 启动环境变量

```powershell
$env:FORGECORE_DB_HOST='127.0.0.1'
$env:FORGECORE_DB_PORT='55432'
$env:FORGECORE_DB_NAME='forgecore'
$env:FORGECORE_DB_USER='forgecore_owner'       # 仅本地演示；生产使用非 Owner/非 BYPASSRLS 账号
$env:FORGECORE_DB_PASSWORD='local'
$env:FORGECORE_BOOTSTRAP_ORG_CODE='FORGECORE'
$env:FORGECORE_BOOTSTRAP_ORG_NAME='ForgeCore Local'
$env:FORGECORE_BOOTSTRAP_USERNAME='admin'
$env:FORGECORE_BOOTSTRAP_PASSWORD='LocalAdmin123!'
$env:FORGECORE_DEEPSEEK_BINARY='dsh'
$env:FORGECORE_DEEPSEEK_BASE_URL='http://127.0.0.1:15721/v1'
$env:FORGECORE_DEEPSEEK_API_KEY='<从安全来源注入>'
$env:FORGECORE_GIT_TOKEN='<从安全来源注入>'
```

禁止把真实密钥写入脚本、仓库、数据库或文档；数据库只保存 SecretRef。

### 4.3 启动与检查

```powershell
java -jar backend/forgecore-app/target/forgecore-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
Invoke-RestMethod http://127.0.0.1:8080/api/v1/health
```

预期：`{"status":"UP","service":"forgecore-api"}`。启动日志应显示 Flyway 到 V011。

### 4.4 可选配置

| 变量 | 作用 |
|---|---|
| `FORGECORE_EXECUTOR_SANDBOX_MODE` | `process`（默认）或 `docker` |
| `FORGECORE_EXECUTOR_SANDBOX_IMAGE` | Docker 沙箱镜像，需包含 CLI/Node/Git 等项目工具链 |
| `FORGECORE_EXECUTOR_SANDBOX_MEMORY` / `CPUS` / `PIDS_LIMIT` | 容器资源限制 |
| `FORGECORE_EXECUTOR_SANDBOX_SHELL_NETWORK` | Shell 节点容器网络，默认 `none` |
| `FORGECORE_K8S_WORKSPACE_CLAIM` | `executor.mode=k8s` 时 API 与 Runner 共享的 PVC |
| `FORGECORE_K8S_REQUIRE_SHARED_WORKSPACE` | 为 true 时 K8s 模式必须配置共享 PVC |
| `FORGECORE_RUN_SCHEDULES_ENABLED` | 覆盖 Cron 调度开关；local profile 默认开启 |

## 5. 启动前端控制台

```powershell
$env:Path='D:\sys\node;' + $env:Path
cd frontend/apps/console
pnpm install
pnpm typecheck
pnpm test
pnpm build
pnpm dev --host 127.0.0.1 --port 5173
```

访问 `http://127.0.0.1:5173`。本地演示账号：组织 `FORGECORE`、用户 `admin`、密码 `LocalAdmin123!`。该凭据只用于本机。

## 6. 当前工作流、模板与运行逻辑

### 6.1 并行 DAG

流程画布没有显式 `PARALLEL` 节点。任意节点连接多个后继即形成并行分支；Local 和 Temporal 调度器会在前置节点解决后并发启动就绪分支，汇合节点按 `joinRule` 判断：

- `all_success`：所有成功的入边源都满足条件；
- `none_failed_min_one_success`：至少一个入边被选中。

显式 `PARALLEL/JOIN/LOOP/SUBFLOW/CONDITION/DEPLOY` 当前未实现，发布校验会拒绝。

### 6.2 重试与恢复

- 节点失败按 `maxAttempts` 重试；仍失败时运行进入 `blocked`。
- 审批拒绝/要求修改会重置目标节点及其图后代，其他独立分支保留。
- 运行阻塞或失败后，在“运行记录”点击“从此节点重跑”，或调用：

```http
POST /api/v1/runs/{runId}/retry
Idempotency-Key: <UUID>

{"fromNodeKey":"flaky","cascade":true}
```

重跑复用同一运行工作区和快照，已成功且不在目标子树内的节点不会重复执行。

### 6.3 流程模板

- “流程模板库”展示内置/组织/项目模板；模板版本发布后不可变。
- 模板预检会检查图校验、Agent 蓝图、工具定义、项目仓库、CLI 凭据和模型配置。
- 支持导出 JSON、导入 JSON、从流程版本“存为模板”和按模板版本实例化。
- 模板实例会生成新的 `workflow_definition + published workflow_version`，不会修改模板或历史运行。

### 6.4 定时计划

- “定时计划”页面可创建 5/6 位 Cron 计划、启停、立即触发和删除。
- 计划绑定已发布流程版本；`RunSchedulePoller` 领取到期计划、推进 `next_run_at` 并写入 `RunCreated` Outbox。
- 本地 profile 默认启用调度器；历史运行不受计划停用/删除影响。

### 6.5 执行隔离与预算

- `process` 模式会清理子进程环境变量，仅保留系统必需变量和 Agent 显式注入的 SecretRef。
- `docker` 模式以只读根文件系统、`cap-drop=ALL`、`no-new-privileges`、CPU/内存/PID 限制、独立挂载和默认无网络运行 CLI/脚本。
- Agent 执行结果若超过节点或 Agent 版本 Token/费用预算，节点会失败且不会提交 Git 或创建产物。
- K8s Runner 通过共享 PVC + `subPath` 看到与 API 同一工作区，并在独立 HOME/临时盘运行。

## 7. 当前可手工验证的最小闭环

1. 登录后进入“项目与本地 Git”，创建项目并绑定一个本地 Git 工作仓库。
2. 在“流程模板库”打开 `LOCAL-01`，确认预检通过，实例化一个流程。
3. 在“流程编排”打开流程，确认画布、节点配置、保存草稿、发布版本和“存为模板”。
4. 在“运行记录”创建运行：
   - 并行验证：两个测试节点各执行一个耗时命令，观察总耗时低于串行和；
   - 重跑验证：让首节点第一次失败，运行变为阻塞后点击“从此节点重跑”。
5. 在“定时计划”创建 Cron 计划，点击“立即触发”，到运行记录查看新运行。
6. 在“待我确认”处理人工审批，在质量/评审/交付/产物品中心检查对应证据。

## 8. API 认证与写请求约定

```http
POST /api/v1/auth/login
Content-Type: application/json

{"organizationCode":"FORGECORE","username":"admin","password":"LocalAdmin123!"}
```

后续请求使用 `Authorization: Bearer <accessToken>`。所有非认证、非 Webhook 的 JSON 写请求必须带 `Idempotency-Key`；上传接口使用 multipart 幂等摘要。完整路径见 `docs/reference/api/openapi.v1.5.0.json`。

## 9. 常见问题

### 9.1 健康检查失败

检查 PostgreSQL 是否监听、`FORGECORE_DB_*` 是否正确、端口 8080 是否被占用，以及启动日志中的 Flyway/Hikari 错误。

### 9.2 运行一直 queued

本地 profile 应启用 `forgecore.outbox.enabled=true` 和 `forgecore.local-runtime.enabled=true`。检查 `fc_outbox_event` 是否有 `failed` 事件；定时计划触发时还应检查 `forgecore.run-schedules.enabled`。

### 9.3 运行 blocked 或 failed

打开运行详情查看节点错误、输出和事件时间线。修复外部命令/凭据后，使用“从此节点重跑”，不要让旧审批或旧进度被当成新结果。

### 9.4 DeepSeek Harness 缺凭据

确认启动 API 的进程存在 `FORGECORE_DEEPSEEK_API_KEY`，项目凭据绑定指向 `env:FORGECORE_DEEPSEEK_API_KEY` 等 SecretRef，且 `dsh` 在执行器 PATH 中。DeepSeek Harness 个别错误进程退出码可能为 0，Runner 会解析 `final.reason` 并归一化失败。

### 9.5 模板预检未通过

按预检阻断项处理：图含未实现节点、Agent 角色蓝图缺失、工具未配置、项目不存在等。模型/凭据/无仓库通常是提醒，但是否能执行仍取决于运行环境。

### 9.6 Docker 沙箱不可用

确认本机已安装 Docker、`FORGECORE_EXECUTOR_SANDBOX_IMAGE` 含对应 CLI/Node/Git 工具链，并检查容器网络策略。没有 Docker 时保持 `process` 模式仅用于本地开发。

### 9.7 K8s Runner 无法看到工作区

设置共享 PVC，保证 API 的 `workspace-root` 挂载在 PVC 上，并设置 `FORGECORE_K8S_WORKSPACE_CLAIM`；生产建议同时设置 `FORGECORE_K8S_REQUIRE_SHARED_WORKSPACE=true`。

### 9.8 数据库迁移停在旧版本

确认 Flyway 扫描 `classpath:db/migration`，当前应到 V011。不要绕过 Flyway 手工改表后再启动新版本。

## 10. 本地回归命令

```powershell
# 后端全量
mvn -f backend/pom.xml test

# 前端
cd frontend/apps/console
pnpm test
pnpm typecheck
pnpm build
```

最近一次本地证据：后端 65 tests（0 failures/errors，1 optional skip）、前端 19 tests、typecheck/build 通过；真实 API/Git/Node 运行与 Chrome 巡检结果位于 `.forgecore-data/runtime-optimization-result.json` 和 `.forgecore-data/runtime-ui-result.json`。
