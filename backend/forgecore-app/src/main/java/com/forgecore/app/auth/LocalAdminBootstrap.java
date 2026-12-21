package com.forgecore.app.auth;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
@Component
public class LocalAdminBootstrap implements ApplicationRunner {
  private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final PasswordEncoder passwords;
  private final String orgCode; private final String orgName; private final String username; private final String password;
  public LocalAdminBootstrap(JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder passwords, @Value("${forgecore.bootstrap.org-code:}") String orgCode, @Value("${forgecore.bootstrap.org-name:ForgeCore}") String orgName, @Value("${forgecore.bootstrap.username:admin}") String username, @Value("${forgecore.bootstrap.password:}") String password) { this.jdbc = jdbc; this.tx = tx; this.passwords = passwords; this.orgCode = orgCode; this.orgName = orgName; this.username = username; this.password = password; }
  @Override public void run(ApplicationArguments args) {
    if (orgCode == null || orgCode.isBlank() || password == null || password.isBlank()) return;
    Integer exists = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_organization_directory WHERE code = ?", Integer.class, orgCode);
    if (exists != null && exists > 0) return;
    UUID orgId = UUID.randomUUID(); UUID userId = UUID.randomUUID(); UUID roleId = UUID.randomUUID();
    tx.executeWithoutResult(status -> {
      jdbc.execute("SELECT set_config('forgecore.org_id', '" + orgId + "', true)");
      jdbc.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, ?, ?, 'active')", orgId, orgCode, orgName);
      jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, ?, ?, ?, 'active')", userId, orgId, username, username, username + "@local.forgecore");
      jdbc.update("INSERT INTO forgecore.fc_role(id, organization_id, role_code, name, description, is_system) VALUES (?, ?, 'ADMIN', 'System administrator', 'Bootstrap administrator', true)", roleId, orgId);
      jdbc.update("INSERT INTO forgecore.fc_user_role(id, organization_id, user_id, role_id) VALUES (?, ?, ?, ?)", UUID.randomUUID(), orgId, userId, roleId);
      jdbc.update("INSERT INTO forgecore.fc_local_credential(user_id, organization_id, password_hash, must_change_password) VALUES (?, ?, ?, true)", userId, orgId, passwords.encode(password));
    });
  }
}
