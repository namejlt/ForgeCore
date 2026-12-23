package com.forgecore.app.outbox;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.forgecore.app.persistence.TenantDatabase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class LocalRunRecoveryTest {
  @Test
  void recoversRunsReturnedWithoutActiveApprovals() {
    TenantDatabase db = mock(TenantDatabase.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    LocalWorkflowStarter starter = mock(LocalWorkflowStarter.class);
    UUID org = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    Map<String,Object> row = Map.of("organization_id", org, "id", run);
    when(db.jdbc()).thenReturn(jdbc);
    when(jdbc.queryForList(anyString())).thenReturn(List.of(row));
    new LocalRunRecovery(db, starter).recoverOrphanedRuns();
    verify(starter).resume(org, run);
  }
}
