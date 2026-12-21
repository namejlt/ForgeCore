# Kubernetes 部署说明

`forgecore.yaml` 是 Phase 0/1 的控制面最小基线：两个 API 副本、无 Token 的 ServiceAccount、配置分离、只读根文件系统、健康检查与默认拒绝的 NetworkPolicy。

生产前还需由平台管理员补充：

- `forgecore-db` Secret（由外部 Secret Manager/CSI 注入，不提交明文）。
- Temporal、PostgreSQL 与 API 的实际 Service 标签和 Namespace。
- Ingress/WAF、TLS、镜像签名校验、Agent/Test Job 专用 Node Pool 与 ResourceQuota。
- 独立 `forgecore-cli-runner` Job 模板、工作区 PVC/emptyDir、Secret Volume、出口代理和 TTL 清理。
- 现有 GitLab/DevOps 发布系统的签名回调地址。
