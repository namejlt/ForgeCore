# Kubernetes 部署说明

`forgecore.yaml` 提供控制面部署基线：API 副本、只读根文件系统、健康检查、默认拒绝 NetworkPolicy 与最小 RBAC。

## 前置条件

- PostgreSQL 16 且安装 `vector` 扩展（V004 pgvector），应用运行账号必须非表 Owner、非 SUPERUSER、非 BYPASSRLS，并开启 `row_security=on`。
- Temporal 集群及其 Namespace/Task Queue；API 通过 `TEMPORAL_TARGET`、`TEMPORAL_NAMESPACE`、`TEMPORAL_TASK_QUEUE` 连接。
- `forgecore-db`、模型/仓库/发布 Secret 通过外部 Secret Manager 或 CSI 注入，不提交明文。
- 镜像仓库中的 API 镜像与 `forgecore-cli-runner` 镜像；Runner 需要单独的 ServiceAccount 和 Job 模板审批。
- Ingress/WAF、TLS、镜像签名校验、Agent/Test Job Node Pool 与 ResourceQuota。

## 运行开关

在 `forgecore-config` 中按环境启用：

- `FORGECORE_TEMPORAL_CLIENT_ENABLED=true`
- `FORGECORE_TEMPORAL_WORKER_ENABLED=true`（或拆分为独立 Worker Deployment）
- `FORGECORE_OUTBOX_ENABLED=true`
- `FORGECORE_EXECUTOR_MODE=k8s` 且设置 `FORGECORE_RUNNER_IMAGE`、`FORGECORE_K8S_NAMESPACE`

控制面需要访问 Kubernetes API 创建/查询 Runner Job 与读取 Pod 日志，并按集群 CNI 放通 API Server 网络出口。生产建议把 Outbox/Temporal Worker 与 API 拆分为独立 Deployment，并仅给 Worker 授予 Job 权限。
