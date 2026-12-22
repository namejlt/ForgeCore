# ForgeCore 本地运行与 DeepSeek Harness 接入手册

**更新日期**：2026-12-22
**适用版本**：ForgeCore V1.5 本地运行模式
**验证范围**：PostgreSQL 16.16、本地 API、本地对象存储、LocalWorkflowStarter、DeepSeek Harness CLI、真实需求开发与 Git 推送。

## 1. 结论

ForgeCore 已可在本机以纯本地模式完整运行，不依赖 Temporal Server、GitLab、Kubernetes 或外部对象存储：

- API 使用 `local` profile 启动，Outbox 自动驱动 `LocalWorkflowStarter` 执行 SOP。
- Flyway 在应用启动时自动执行 V001 到 V007 迁移。
- V004 在没有 pgvector 扩展的 PostgreSQL 上自动降级为纯全文模式。
- Codex CLI 与 DeepSeek Harness CLI 均已接入 Java 原生 Runner。
- 已使用 DeepSeek Harness 真实完成一次需求开发：需求分析、PRD 产物、G01 审批、代码实现、自动测试、G05 审批、质量门禁、G06 审批、Git 推送。
- 该次端到端运行结果：Run 状态 `completed`，2 个 Artifact，Requirement 版本 2，7 个 `node:test` 用例通过，2 次 DeepSeek Harness 模型调用，累计 21056 tokens。

## 2. 本地依赖

推荐路径与已验证环境：

- JDK 21：`D:\sys\jdk21`
- Maven 3.9+：`D:\sys\maven`
- Node.js：`D:\sys\node`（已验证 Node v26.15.1）
- pnpm：本地可用 `pnpm.cmd`
- Git：命令行可用 `git`
- PostgreSQL 16.16：可使用 Docker Compose，或使用本机提取的 embedded PostgreSQL 二进制
- DeepSeek Harness CLI：`dsh` 已加入 PATH
- 模型网关：官方 DeepSeek API，或本地 OpenAI 兼容网关，例如已验证的 `http://127.0.0.1:15721/v1`

检查 CLI：

```cmd
dsh --help
dsh --profile headless --help
dsh --version
```

DeepSeek Harness headless 模式的关键参数：

- `--profile headless`：一次性任务模式，执行后退出。
- `--json`：输出 JSONL 事件流。
- `--permission-mode read-only` 或 `workspace-write`：控制文件修改权限。
- `--approval-policy never`：本地自动化不交互确认。
- `--patch FILE`：注入 ForgeCore 生成的模型路由配置。
- `--session-id ID`：恢复已有会话。
- 任务文本通过标准输入传入，使用 `-` 标记从 stdin 读取，避免命令行长度与大提示注入问题。

## 3. 凭据与安全要求

禁止把 API Key、Git Token 或任何明文密钥写入代码、数据库、日志或文档。ForgeCore 只保存 SecretRef：

- DeepSeek Harness：`env:FORGECORE_DEEPSEEK_API_KEY`
- Git：`env:FORGECORE_GIT_TOKEN`

在启动 API 的同一个进程中设置环境变量。PowerShell 示例：

```powershell
$env:FORGECORE_DEEPSEEK_API_KEY = "replace-from-secure-store"
$env:FORGECORE_GIT_TOKEN = "replace-from-secure-store"
```

如果本机已通过 Codex 或 cc-switch 配置了本地模型网关凭据，可在不打印密钥的前提下复用：

```powershell
$auth = ConvertFrom-Json (Get-Content -Raw "$env:USERPROFILE/.codex/auth.json")
$env:FORGECORE_DEEPSEEK_API_KEY = $auth.OPENAI_API_KEY
```

DeepSeek Harness 的模型 Patch 只写入环境变量名 `AGENTFLOW_CLI_API_KEY`，不会把密钥值写入 Patch 文件。每个 Agent 执行使用独立的 DSH_HOME。

## 4. 启动本地 PostgreSQL

### 4.1 Docker Compose 方式

仓库根目录已有 `compose.dev.yaml`，其中使用带 pgvector 的 PostgreSQL 16 镜像。启动后可跳过下一节的嵌入式 PostgreSQL 步骤。

### 4.2 无 Docker 的嵌入式 PostgreSQL 方式

本机已从 Maven 依赖 `embedded-postgres-binaries-windows-amd64` 提取 PostgreSQL 16.16，并复制到：

```text
.forgecore-data/local-pg/pgsql
```

首次初始化数据目录：

```cmd
.forgecore-data\local-pg\pgsql\bin\initdb.exe -D .forgecore-data\local-pg\data -U forgecore_owner -A trust -E UTF8 --locale=C
```

在 `.forgecore-data\local-pg\data\postgresql.conf` 中设置：

```text
port = 55432
listen_addresses = 127.0.0.1
```

启动数据库：

```cmd
.forgecore-data\local-pg\pgsql\bin\pg_ctl.exe -D .forgecore-data\local-pg\data -l .forgecore-data\local-pg\pg.log start
```

创建业务数据库 `forgecore`。提取的 embedded 二进制不含 `createdb` 与 `psql`，可使用任意 PostgreSQL 客户端，或使用 JDBC 连接 `postgres` 数据库执行 `CREATE DATABASE forgecore`。

停止数据库：

```cmd
.forgecore-data\local-pg\pgsql\bin\pg_ctl.exe -D .forgecore-data\local-pg\data stop
```

## 5. 构建并启动后端 API

### 5.1 构建

```cmd
set JAVA_HOME=D:\sys\jdk21
set PATH=D:\sys\jdk21\bin;D:\sys\maven\bin;C:\Users\Administrator\.codex\tmp\arg0-windows\codex-arg0wjMvYD;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\libheif\libheif\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\jxrlib\jxrlib\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\poppler\Library\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\tectonic;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\override;C:\Windows\system32;C:\Windows;C:\Windows\System32\Wbem;C:\Windows\System32\WindowsPowerShell\v1.0\;C:\Windows\System32\OpenSSH\;C:\Program Files (x86)\dotnet\;D:\Program Files\Git\cmd;D:\sys\hugo;C:\Users\Administrator\AppData\Local\Programs\DeepSeek Harness\resources\runtime\cli\bin;D:\Program Files\magpie;C:\Users\Administrator\AppData\Local\Author Software\nvm;C:\Users\Administrator\AppData\Local\Author Software\nvm\.nodejs;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\powershell;C:\Users\Administrator\AppData\Local\Microsoft\WindowsApps;D:\Program Files\JetBrains\IntelliJ IDEA 2026.2.3\bin;D:\sys\java\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\fallback;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\node\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\git\cmd;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\b76c72f931d2fdf4;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\d548e7a364c983ca
mvn -s D:\download\forgecore-maven-settings.xml -f backend\pom.xml clean test
mvn -s D:\download\forgecore-maven-settings.xml -f backend\pom.xml -pl forgecore-app -am package -DskipTests
```

### 5.2 运行环境变量

- `FORGECORE_DB_HOST=127.0.0.1`
- `FORGECORE_DB_PORT=55432`（Docker Compose 默认可用 5432）
- `FORGECORE_DB_NAME=forgecore`
- `FORGECORE_DB_USER=forgecore_owner`（仅本地演示；生产与 RLS 验收必须使用非 Owner、非 BYPASSRLS 账号）
- `FORGECORE_DB_PASSWORD=local`
- `FORGECORE_BOOTSTRAP_ORG_CODE=FORGECORE`
- `FORGECORE_BOOTSTRAP_ORG_NAME=ForgeCore Local`
- `FORGECORE_BOOTSTRAP_USERNAME=admin`
- `FORGECORE_BOOTSTRAP_PASSWORD=LocalAdmin123!`
- `FORGECORE_DEEPSEEK_BINARY=dsh`
- `FORGECORE_DEEPSEEK_BASE_URL=http://127.0.0.1:15721/v1`
- `FORGECORE_DEEPSEEK_API_KEY`：由安全来源注入，禁止写死
- `FORGECORE_GIT_TOKEN`：本地 bare 仓库可用占位值；真实 GitLab 使用 PAT

### 5.3 启动

```cmd
java -jar backend\forgecore-app\target\forgecore-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

`application-local.yml` 已配置：

- `forgecore.local-runtime.enabled=true`：使用 LocalWorkflowStarter，不依赖 Temporal Server。
- `forgecore.temporal.client-enabled=false` 与 `worker-enabled=false`。
- `forgecore.outbox.enabled=true`，轮询间隔 500ms。
- `forgecore.executor.mode=local`。
- `forgecore.object-storage.type=filesystem`。

健康检查：

```cmd
curl.exe -s http://127.0.0.1:8080/api/v1/health
```

预期响应：`{"status":"UP","service":"forgecore-api"}`。

启动日志应包含 Flyway 成功执行 V001 到 V007。若数据库没有 pgvector，V004 会记录 `pgvector extension is unavailable; ForgeCore knowledge runs in text-only mode`，应用继续启动。

## 6. 启动前端控制台

```cmd
set PATH=D:\sys\node;C:\Users\Administrator\.codex\tmp\arg0-windows\codex-arg0wjMvYD;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\libheif\libheif\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\jxrlib\jxrlib\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\poppler\Library\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\tectonic;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\override;C:\Windows\system32;C:\Windows;C:\Windows\System32\Wbem;C:\Windows\System32\WindowsPowerShell\v1.0\;C:\Windows\System32\OpenSSH\;C:\Program Files (x86)\dotnet\;D:\Program Files\Git\cmd;D:\sys\hugo;C:\Users\Administrator\AppData\Local\Programs\DeepSeek Harness\resources\runtime\cli\bin;D:\Program Files\magpie;C:\Users\Administrator\AppData\Local\Author Software\nvm;C:\Users\Administrator\AppData\Local\Author Software\nvm\.nodejs;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\powershell;C:\Users\Administrator\AppData\Local\Microsoft\WindowsApps;D:\Program Files\JetBrains\IntelliJ IDEA 2026.2.3\bin;D:\sys\java\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\fallback;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\node\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\git\cmd;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\b76c72f931d2fdf4;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\d548e7a364c983ca
cd frontend\apps\console
pnpm install
pnpm generate:api
pnpm typecheck
pnpm test
pnpm build
pnpm dev
```

默认地址为 `http://localhost:5173`，Vite 将 `/api` 代理到 `http://localhost:8080`。

说明：Node 26 下 Vitest 的 jsdom 环境可能与 Node 内置 `localStorage` 冲突。仓库已在 `frontend/apps/console/src/test/setup.ts` 提供测试环境内存存储，使 `pnpm test` 在本地 Node 26 上通过。

## 7. 配置 DeepSeek Harness Agent CLI

### 7.1 凭据绑定

所有非认证、非 Webhook 的 JSON 写请求都必须带 `Idempotency-Key`。先调用 `/api/v1/auth/login` 获取 Access Token。

请求示例：

```http
POST /api/v1/credential-bindings
Idempotency-Key: 随机 GUID
Authorization: Bearer ACCESS_TOKEN
Content-Type: application/json

{
 "projectId": "PROJECT_ID",
 "bindingType": "agent_cli",
 "providerKind": "deepseek-harness",
 "secretRef": "env:FORGECORE_DEEPSEEK_API_KEY"
}
```

`providerKind` 推荐使用规范名 `deepseek-harness`；后端同时兼容别名 `dsh`。

### 7.2 模型 Provider 与 Model Config

```http
POST /api/v1/models/providers
Content-Type: application/json

{
 "providerCode": "deepseek-local",
 "name": "DeepSeek Local Gateway",
 "providerType": "openai_compatible",
 "baseUrl": "http://127.0.0.1:15721/v1",
 "secretRef": "env:FORGECORE_DEEPSEEK_API_KEY",
 "config": {"api": "openai-completions", "harness": "dsh"}
}
```

```http
POST /api/v1/models/configs
Content-Type: application/json

{
 "providerId": "PROVIDER_ID",
 "modelCode": "deepseek-v4.1-flash",
 "displayName": "DeepSeek V4.1 Flash",
 "contextWindow": 1000000,
 "maxOutputTokens": 32768,
 "capabilities": {"toolUse": true, "reasoning": true},
 "pricing": {},
 "defaultParams": {"effort": "high"}
}
```

### 7.3 工具与 Agent Version

创建工具定义：`git`、`file`、`shell`。Agent v1 示例：

```http
POST /api/v1/agents/AGENT_ID/versions
Content-Type: application/json

{
 "executorType": "cli",
 "modelConfigId": "MODEL_CONFIG_ID",
 "systemPrompt": "You are a senior JavaScript engineer.",
 "executionConfig": {
 "cliKind": "deepseek-harness",
 "sandboxMode": "workspace-write",
 "effort": "high"
 },
 "toolAllowlist": ["git", "file", "shell"],
 "inputSchema": {},
 "outputSchema": {},
 "knowledgeScope": {},
 "budgetConfig": {"maxTokens": 40000}
}
```

发布版本：`POST /api/v1/agents/AGENT_ID/versions/VERSION_ID/publish`。

DeepSeek Harness 调用链：

1. Runner 读取模型配置、sandboxMode、effort、sessionId 与 SecretRef。
2. Runner 在独立 DSH_HOME 中生成 `forgecore-model.json`，只包含 baseURL、模型与环境变量名。
3. Runner 通过 `dsh --profile headless --json --patch ... --permission-mode ... --approval-policy never -` 执行任务。
4. Runner 解析 JSONL 的 `session`、`text`、`status.usage`、`final` 与 `error` 事件。
5. 即使 DSH 进程退出码为 0，只要 `final.reason.kind` 不是 `completed`，Runner 仍判定执行失败并返回错误信息。
6. token 用量汇总写入 `fc_model_usage`，provider_code 为 `deepseek-harness`。

### 7.4 Codex CLI 配置

Codex CLI 使用相同 Agent 机制，区别是：

```json
{
 "cliKind": "codex",
 "codexSandboxMode": "workspace-write",
 "effort": "high"
}
```

可通过 `FORGECORE_CODEX_BINARY`、`FORGECORE_CODEX_BASE_URL`、`FORGECORE_CODEX_MODEL_CATALOG` 配置 Codex，凭据绑定使用 `providerKind=codex` 与 `env:FORGECORE_CODEX_API_KEY`。

## 8. 通过 API 配置并执行真实需求开发流程

以下步骤均调用 `/api/v1` 前缀。除登录与 Webhook 外，所有 POST、PUT、PATCH、DELETE 请求都必须带 `Idempotency-Key`。

### 8.1 准备项目与仓库

1. 调用 `POST /api/v1/projects` 创建项目，记录返回的 `id`。
2. 调用 `PATCH /api/v1/projects/PROJECT_ID` 配置技术栈、构建命令与开发规范，例如 `testCommand=npm test`。
3. 准备可克隆的 Git 仓库，初始分支为 `main`。
4. 调用 `POST /api/v1/projects/PROJECT_ID/repositories` 绑定仓库：
 - `cloneUrl`：本地 bare 仓库路径或可达 Git URL
 - `defaultBranch=main`
 - `credentialSecretRef=env:FORGECORE_GIT_TOKEN`
 - `repositoryRole=primary`，`primary=true`
5. 创建 DeepSeek Harness 凭据绑定、模型 Provider、Model Config、工具定义与 Agent 版本并发布。

### 8.2 创建 SOP 工作流

1. `POST /api/v1/workflows` 创建工作流，类别可使用 `custom`。
2. `POST /api/v1/workflows/WORKFLOW_ID/versions` 提交工作流图。推荐已验证的 DAG：

```text
start
 analyze (AGENT, 分析师版本, outputArtifactType=requirement_prd)
 analysis_gate (HUMAN_GATE, approvalCode=G01)
 implement (AGENT, 开发版本, outputArtifactType=test_report)
 review_gate (HUMAN_GATE, approvalCode=G05)
 quality (QUALITY_GATE)
 release_gate (HUMAN_GATE, approvalCode=G06)
 end
```

节点 `config.taskPrompt` 可指定该节点任务指令。工作流校验禁止环，图校验器要求唯一 START、唯一 END、全部节点可达且无环。
3. `POST /api/v1/workflow-versions/VERSION_ID/validate` 校验通过后，再调用 `/publish` 发布。

### 8.3 创建需求并执行

1. `POST /api/v1/requirements` 创建需求，`rawInput.description` 写入完整验收标准。
2. `POST /api/v1/requirements/REQUIREMENT_ID/analyze` 启动分析运行：

```json
{
 "analysisProfile": "standard_prd_analysis",
 "workflowVersionId": "WORKFLOW_VERSION_ID",
 "constraints": {}
}
```

3. 记下返回的 `runId`。Outbox 会自动启动 LocalWorkflowStarter，依次执行分析 Agent 和 G01 人工门禁。
4. 轮询 `GET /api/v1/runs/RUN_ID`，状态变为 `waiting_approval` 后调用 `GET /api/v1/approvals/pending` 获取 G01 的 `id`。
5. 审批 G01：`POST /api/v1/approvals/APPROVAL_ID/decide`。

```json
{
 "decision": "approve",
 "comment": "Analysis accepted by local owner"
}
```

6. 等待 G05 待审批。此时实现 Agent 已修改隔离工作区，并由 ForgeCore 提交和推送到分支 `forgecore/run/RUN_ID`。
7. 本地验证推送分支：

```cmd
git --git-dir .forgecore-data\demo-remote.git rev-parse refs/heads/forgecore/run/RUN_ID
git clone --branch forgecore/run/RUN_ID --single-branch .forgecore-data\demo-remote.git .forgecore-data\verify-RUN_ID
cd .forgecore-data\verify-RUN_ID
npm test
```

8. 记录测试用例与执行结果：`POST /api/v1/tests/cases`、`POST /api/v1/tests/executions`。
9. 查询项目默认质量规则：`GET /api/v1/quality/rules?projectId=PROJECT_ID`，找到 `unit-tests` 规则。
10. 记录质量检查：`POST /api/v1/quality/checks`，`checkCode=npm_test`，`status=passed`，`blocking=true`。
11. 审批 G05，随后 LocalWorkflowStarter 执行 QUALITY_GATE；有通过的质量检查时决策为 `PASS`。
12. 等待 G06 待审批，审批 G06 后等待 Run 变为 `completed`。

### 8.4 已验证的需求示例

演示仓库初始只有 `package.json`、`README.md` 与 `src/discount.js` 占位实现。需求描述如下：

- 实现 `applyDiscount(amount, memberLevel)` 纯函数。
- `amount` 必须是大于等于 0 的有限 number，否则抛出 Error。
- `memberLevel` 仅支持 regular、silver、gold，其他值抛出 Error。
- regular：金额达到 100 时减 10，否则不打折。
- silver：9 折；gold：8 折。
- 返回保留 2 位小数的 number。
- 在 `test/discount.test.js` 使用 `node:test` 与 `node:assert/strict` 覆盖正常、边界、舍入与非法输入。
- `npm test` 必须通过。

DeepSeek Harness 生成并通过 7 个测试用例，推送分支包含 `src/discount.js` 与 `test/discount.test.js`。

### 8.5 端到端验收检查清单

一次需求开发完成后，至少验证：

- `GET /api/v1/runs/RUN_ID` 的 `status=completed`。
- `GET /api/v1/runs/RUN_ID/nodes` 中分析、实现、人工门禁节点状态为 `succeeded`。
- `GET /api/v1/runs/RUN_ID/events` 至少有两次 `agent.execution.succeeded`。
- `GET /api/v1/requirements/REQUIREMENT_ID` 的 `currentVersion.versionNo` 为 2，`prdMarkdown` 非空。
- `GET /api/v1/artifacts?projectId=PROJECT_ID` 包含 `requirement_prd` 与 `test_report`。
- 推送分支在 bare 仓库中存在，克隆后 `npm test` 退出码为 0。
- `GET /api/v1/runs/RUN_ID/quality` 的 `decision=PASS`，`gatePassed=true`。
- `GET /api/v1/analytics/cost?projectId=PROJECT_ID` 包含 `providerCode=deepseek-harness` 的调用与 token 统计。
- 本机已验证汇总：2 次 DeepSeek Harness 调用，21056 tokens，7 个 node:test 测试通过，2 个 Artifact，Requirement 版本 2，Run 完成。

## 9. 常见问题排查

### 9.1 DeepSeek Harness 报 MISSING_CREDENTIAL

可能原因：API 进程未继承 `FORGECORE_DEEPSEEK_API_KEY`，或 Agent 凭据绑定的 `secretRef` 错误。检查：

- `POST /api/v1/credential-bindings` 使用 `providerKind=deepseek-harness` 与 `secretRef=env:FORGECORE_DEEPSEEK_API_KEY`。
- API 启动进程环境变量存在且非空。
- `FORGECORE_DEEPSEEK_BASE_URL` 指向可用的 OpenAI 兼容网关。
- 不要打印密钥值，只检查是否存在与长度。

注意：DeepSeek Harness 在部分错误场景下进程退出码仍为 0，因此 ForgeCore 会读取 `final.reason.kind` 并对错误返回非零 Runner 结果。

### 9.2 数据库迁移未执行

Spring Boot 4 使用模块化自动配置，必须保留 `spring-boot-starter-flyway` 依赖。启动日志中应看到 Flyway `Successfully applied 7 migrations` 或 `Schema is up to date`。

### 9.3 长 URI 写请求返回 500

旧实现将长 URI 的幂等 scope 取 SHA-256 后再截取 120 字符，实际 SHA-256 十六进制只有 64 字符。该问题已修复，scope 直接使用 64 字符哈希。

### 9.4 Outbox 事件一直留在 pending

`fc_outbox_event.aggregate_id` 是 varchar，旧实现按 UUID 强转会抛 `Cannot cast java.lang.String to java.util.UUID`。当前实现使用 `UUID.fromString` 解析字符串，并已由 `OutboxDispatcherIntegrationTest` 覆盖。

### 9.5 V004 没有创建向量列

本地 PostgreSQL 无 pgvector 扩展时，V004 会跳过向量列并保留全文索引，这是预期降级。向量检索验收需要带 pgvector 的 PostgreSQL 16 镜像。

### 9.6 前端 Vitest localStorage 报错

Node 26 下 jsdom 与 Node 内置 localStorage 可能冲突。仓库已通过 `frontend/apps/console/src/test/setup.ts` 注入内存 Storage，运行 `pnpm test` 应通过。

## 10. 本地自动化验证结果

### 10.1 后端测试

```cmd
set JAVA_HOME=D:\sys\jdk21
set PATH=D:\sys\jdk21\bin;D:\sys\maven\bin;C:\Users\Administrator\.codex\tmp\arg0-windows\codex-arg0wjMvYD;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\libheif\libheif\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\jxrlib\jxrlib\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\poppler\Library\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\tectonic;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\override;C:\Windows\system32;C:\Windows;C:\Windows\System32\Wbem;C:\Windows\System32\WindowsPowerShell\v1.0\;C:\Windows\System32\OpenSSH\;C:\Program Files (x86)\dotnet\;D:\Program Files\Git\cmd;D:\sys\hugo;C:\Users\Administrator\AppData\Local\Programs\DeepSeek Harness\resources\runtime\cli\bin;D:\Program Files\magpie;C:\Users\Administrator\AppData\Local\Author Software\nvm;C:\Users\Administrator\AppData\Local\Author Software\nvm\.nodejs;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\powershell;C:\Users\Administrator\AppData\Local\Microsoft\WindowsApps;D:\Program Files\JetBrains\IntelliJ IDEA 2026.2.3\bin;D:\sys\java\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\fallback;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\node\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\git\cmd;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\b76c72f931d2fdf4;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\d548e7a364c983ca
mvn -s D:\download\forgecore-maven-settings.xml -f backend\pom.xml clean test
```

默认结果：**47 个测试，0 failures，0 errors，1 skipped**。跳过项是需外部真实 DSH 的可选测试 `DeepSeekHarnessLiveIntegrationTest`。

模块分布：

- `forgecore-domain`：17 个测试。
- `forgecore-cli-runner`：14 个测试，其中 1 个可选真实 DSH 测试默认跳过；Codex 与 DeepSeek Harness 配置、JSONL 解析、结果聚合、错误归一化均已覆盖。
- `forgecore-app`：16 个测试，包含迁移与 RLS、核心流程、幂等长路径回归、Outbox 字符串 aggregateId 回归、Temporal 工作流测试。

启用真实 DSH 可选测试：

```powershell
$env:FORGECORE_DSH_LIVE_TEST = "true"
$env:FORGECORE_DEEPSEEK_BASE_URL = "http://127.0.0.1:15721/v1"
$env:FORGECORE_DEEPSEEK_API_KEY = "replace-from-secure-store"
cd backend\forgecore-cli-runner
mvn.cmd -s D:\download\forgecore-maven-settings.xml test -Dtest=DeepSeekHarnessLiveIntegrationTest
```

本机已验证该测试 1 项通过。

### 10.2 前端验证

```cmd
set PATH=D:\sys\node;C:\Users\Administrator\.codex\tmp\arg0-windows\codex-arg0wjMvYD;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\libheif\libheif\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\jxrlib\jxrlib\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\poppler\Library\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\tectonic;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\override;C:\Windows\system32;C:\Windows;C:\Windows\System32\Wbem;C:\Windows\System32\WindowsPowerShell\v1.0\;C:\Windows\System32\OpenSSH\;C:\Program Files (x86)\dotnet\;D:\Program Files\Git\cmd;D:\sys\hugo;C:\Users\Administrator\AppData\Local\Programs\DeepSeek Harness\resources\runtime\cli\bin;D:\Program Files\magpie;C:\Users\Administrator\AppData\Local\Author Software\nvm;C:\Users\Administrator\AppData\Local\Author Software\nvm\.nodejs;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\powershell;C:\Users\Administrator\AppData\Local\Microsoft\WindowsApps;D:\Program Files\JetBrains\IntelliJ IDEA 2026.2.3\bin;D:\sys\java\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\bin\fallback;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\node\bin;C:\Users\Administrator\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\git\cmd;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\b76c72f931d2fdf4;C:\Users\Administrator\AppData\Local\OpenAI\Codex\bin\d548e7a364c983ca
cd frontend\apps\console
pnpm generate:api
pnpm typecheck
pnpm test
pnpm build
```

结果：类型检查通过，Vitest 4 个测试通过，Vite 生产构建通过。Vite 对 ant-design-vue 大 chunk 的警告不是构建失败。

### 10.3 端到端真实验证

本机已执行一次完整需求开发并保存运行事实：

- 运行模式：local profile + LocalWorkflowStarter + 文件对象存储 + PostgreSQL 16.16。
- Agent CLI：DeepSeek Harness `dsh`，通过本地 OpenAI 兼容网关运行 `deepseek-v4.1-flash`。
- 流程：依次执行 analyze、G01、implement、npm test、G05、quality、G06、end。
- 分析阶段返回 PRD JSON 并写入 Requirement Version 2。
- 实现阶段修改 `src/discount.js`、新增 `test/discount.test.js`，提交并推送 `forgecore/run/RUN_ID` 分支。
- 对推送分支重新克隆执行 `npm test`：7 个测试全部通过。
- 质量门禁：记录 passing 检查与测试执行后决策为 `PASS`。
- 用量与治理：2 次 `deepseek-harness` 模型调用，21056 total tokens，审计事件完整。

运行产物位于 `.forgecore-data/`，已被 `.gitignore` 排除，不作为源码提交。

## 11. 本地产物清理

停止 API 与 PostgreSQL 后，可清理本地演示数据：

```cmd
.forgecore-data\local-pg\pgsql\bin\pg_ctl.exe -D .forgecore-data\local-pg\data stop
rmdir /s /q .forgecore-data
```

重新执行前需重新初始化或解压 PostgreSQL，并重新创建本地 bare 仓库与测试数据库。不要删除共享的 Maven、JDK、Node 或 DeepSeek Harness 安装。

## 12. 相关文档

- 实施状态：`docs/implementation/Implementation_Status.md`
- 完成度审计：`docs/implementation/Completion_Audit.md`
- 技术设计：`docs/design/ForgeCore_Detailed_Technical_Design_v1.2.md`
- OpenAPI：`docs/reference/api/openapi.v1.5.0.json`
- 文档地图：`docs/README.md`
- 系统使用手册：`docs/operations/System_User_Manual.md`
