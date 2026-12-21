package com.forgecore.app.approval;
import com.forgecore.app.persistence.TenantDatabase;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
@Component
@ConditionalOnProperty(name="forgecore.approvals.timeout-scheduler-enabled", havingValue="true")
public class ApprovalTimeoutScheduler {
  private static final Logger log = LoggerFactory.getLogger(ApprovalTimeoutScheduler.class);
  private final TenantDatabase db; private final ApprovalService approvals;
  public ApprovalTimeoutScheduler(TenantDatabase db, ApprovalService approvals) { this.db = db; this.approvals = approvals; }
  @Scheduled(fixedDelayString = "${forgecore.approvals.timeout-poll-ms:60000}")
  public void poll() { try { for (UUID org : db.jdbc().query("SELECT organization_id FROM forgecore.fc_organization_directory WHERE status = 'active'", (rs, row) -> rs.getObject(1, UUID.class))) { int count = approvals.escalateOverdue(org); if (count > 0) log.info("Escalated {} overdue approvals for organization {}", count, org); } } catch (Exception ex) { log.warn("Approval timeout polling skipped: {}", ex.getMessage()); } }
}
