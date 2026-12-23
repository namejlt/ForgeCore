package com.forgecore.app.outbox;

import com.forgecore.app.persistence.TenantDatabase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "forgecore.local-runtime.enabled", havingValue = "true")
public class LocalRunRecovery {
  private static final Logger log = LoggerFactory.getLogger(LocalRunRecovery.class);
  private final TenantDatabase db;
  private final LocalWorkflowStarter starter;

  public LocalRunRecovery(TenantDatabase db, LocalWorkflowStarter starter) {
    this.db = db;
    this.starter = starter;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void recoverOrphanedRuns() {
    try {
      JdbcTemplate jdbc = db.jdbc();
      List<Map<String,Object>> runs = jdbc.queryForList("""
          SELECT r.organization_id, r.id
          FROM forgecore.fc_workflow_run r
          WHERE r.status IN ('running', 'waiting_approval')
            AND NOT EXISTS (
              SELECT 1 FROM forgecore.fc_approval a
              WHERE a.organization_id = r.organization_id
                AND a.run_id = r.id
                AND a.status IN ('pending', 'escalated', 'information_required')
            )
          ORDER BY r.updated_at
          """);
      for (Map<String,Object> row : runs) {
        UUID organizationId = (UUID) row.get("organization_id");
        UUID runId = (UUID) row.get("id");
        starter.resume(organizationId, runId);
        log.info("Recovered orphaned local run {} for organization {}", runId, organizationId);
      }
      if (!runs.isEmpty()) log.info("Local run recovery scheduled {} orphaned run(s)", runs.size());
    } catch (Exception ex) {
      log.warn("Local run recovery skipped: {}", ex.getMessage());
    }
  }
}
