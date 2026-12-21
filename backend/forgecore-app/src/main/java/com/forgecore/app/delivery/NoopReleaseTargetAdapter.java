package com.forgecore.app.delivery;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
@Component @ConditionalOnProperty(name="forgecore.integrations.release.enabled", havingValue="false", matchIfMissing=true)
public class NoopReleaseTargetAdapter implements ReleaseTargetAdapter {
  @Override public ReleaseReceipt request(ReleaseRequest request) { return new ReleaseReceipt("external-pending-" + request.deploymentId(), "requested", null, "Configured release adapter is disabled"); }
  @Override public ReleaseReceipt rollback(ReleaseRequest request) { return new ReleaseReceipt("external-rollback-" + request.deploymentId(), "rolled_back", null, "Rollback recorded for external DevOps execution"); }
}
