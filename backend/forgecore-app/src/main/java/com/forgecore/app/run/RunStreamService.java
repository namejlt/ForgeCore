package com.forgecore.app.run;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
@Service
public class RunStreamService {
  private final TenantDatabase db; private final ObjectMapper json; private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> { Thread t = new Thread(r, "forgecore-run-stream"); t.setDaemon(true); return t; });
  private final Map<SseEmitter,ScheduledFuture<?>> streams = new ConcurrentHashMap<>();
  public RunStreamService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public SseEmitter stream(UUID org, UUID runId) {
    SseEmitter emitter = new SseEmitter(120_000L); AtomicReference<ScheduledFuture<?>> future = new AtomicReference<>();
    Runnable poll = () -> { try { Map<String,Object> snapshot = snapshot(org, runId); emitter.send(SseEmitter.event().name("snapshot").data(json.writeValueAsString(snapshot))); if (Set.of("completed","failed","cancelled","terminated").contains(String.valueOf(snapshot.get("status")))) { emitter.complete(); } } catch (Exception ex) { emitter.completeWithError(ex); } };
    ScheduledFuture<?> task = scheduler.scheduleAtFixedRate(poll, 0, 1, TimeUnit.SECONDS); future.set(task); streams.put(emitter, task);
    Runnable cancel = () -> { ScheduledFuture<?> f = streams.remove(emitter); if (f != null) f.cancel(true); }; emitter.onCompletion(cancel); emitter.onTimeout(cancel); emitter.onError(error -> cancel.run()); return emitter;
  }
  private Map<String,Object> snapshot(UUID org, UUID runId) { return db.inTenant(org, jdbc -> { Map<String,Object> run = ApiMaps.camel(jdbc.queryForList("SELECT id, project_id, workflow_version_id, display_name, status, current_node_key, total_tokens, total_cost, created_at, started_at, completed_at FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", org, runId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Run not found"))); run.put("nodes", ApiMaps.camel(jdbc.queryForList("SELECT id, node_key, node_type, iteration_no, status, retry_count, output_snapshot::text AS output_snapshot, started_at, completed_at FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? ORDER BY created_at", org, runId))); run.put("events", ApiMaps.camel(jdbc.queryForList("SELECT id, action, resource_type, resource_id, occurred_at, metadata::text AS metadata FROM forgecore.fc_audit_event WHERE organization_id = ? AND run_id = ? ORDER BY occurred_at DESC LIMIT 100", org, runId))); return run; }); }
  @PreDestroy public void shutdown() { streams.values().forEach(f -> f.cancel(true)); streams.clear(); scheduler.shutdownNow(); }
}
