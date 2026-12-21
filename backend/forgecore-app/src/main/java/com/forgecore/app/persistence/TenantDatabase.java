package com.forgecore.app.persistence;
import java.sql.Connection;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
@Component
public class TenantDatabase {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  public TenantDatabase(JdbcTemplate jdbc, TransactionTemplate transactions) { this.jdbc = jdbc; this.transactions = transactions; }
  public <T> T inTenant(UUID organizationId, Function<JdbcTemplate,T> action) {
    if (organizationId == null) throw new IllegalArgumentException("organizationId is required");
    return transactions.execute(status -> {
      jdbc.execute("SELECT set_config('forgecore.org_id', '" + organizationId + "', true)");
      return action.apply(jdbc);
    });
  }
  public JdbcTemplate jdbc() { return jdbc; }
}
