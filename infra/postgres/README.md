# PostgreSQL 角色与迁移

1. 由 DBA 执行 `provision-roles.sql` 创建迁移、应用和受控 Bootstrap 角色；口令只通过 Secret 注入。
2. 使用 `forgecore_migrator` 执行 Flyway V001–V004（V004 需安装 pgvector 扩展，通常由 DBA 预先安装）。
3. 应用常规请求使用 `forgecore_app`，事务内执行 `set_config('forgecore.org_id', orgId, true)`。
4. 首次组织初始化由独立 `forgecore_bootstrap` Job 完成，随后立即禁用该角色凭据。

V003/V004 中的 `fc_local_credential`、`fc_refresh_token`、`fc_credential_binding` 与原有组织表一样开启 FORCE RLS。`fc_organization_directory` 仅保存组织编码到 UUID 的登录定位信息，不包含凭据。
