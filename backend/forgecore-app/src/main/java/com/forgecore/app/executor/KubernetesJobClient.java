package com.forgecore.app.executor;
import java.util.Map;
public interface KubernetesJobClient {
  void createJob(Map<String,Object> manifest);
  JobStatus status(String namespace, String jobName);
  String podLogs(String namespace, String jobName);
  void deleteJob(String namespace, String jobName);
  record JobStatus(boolean succeeded, boolean failed, String reason) {}
}
