# ForgeCore

ForgeCore 是公司内网私有化部署的企业级 AI 研发流水线平台。本仓库采用 Monorepo 管理：

- `backend/`：Java 21、Spring Boot 4.2、Spring Security、Spring JDBC/MyBatis、Flyway、Temporal、Codex CLI Runner。
- `frontend/`：Vue 3.5、TypeScript、Vite、Pinia、TanStack Vue Query、Ant Design Vue、Vue Flow 2。
- `docs/`：产品需求、详细技术设计与 OpenAPI/DDL 基线。
- `infra/`：Docker Compose、Kubernetes 与镜像基线。

## 当前可运行范围

Phase 0/1 骨架已包含：本地账号认证、项目/仓库基础模型、Agent 版本、SOP 图校验与发布、运行状态机、7 动作人工审批、Outbox/审计写入、Codex CLI Provider 与进程 Runner、V001–V004 数据库迁移。

## 本地构建

后端要求 JDK 21 与 Maven 3.9+：

```cmd
mvn -f backend/pom.xml test
```

前端要求 Node 20+ 与 pnpm 11+：

```cmd
cd frontend
pnpm install
pnpm typecheck
pnpm test
pnpm build
```

开发依赖可使用 `compose.dev.yaml` 启动 PostgreSQL、Temporal 与 MinIO；实际企业环境按 `docs/design/ForgeCore_Detailed_Technical_Design_v1.2.md` 和 `infra/k8s/README.md` 接入。
