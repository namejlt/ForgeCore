package com.forgecore.domain.run;
import com.forgecore.domain.DomainValidationException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
public final class RunStateMachine {
  private static final Map<RunStatus, Set<RunStatus>> ALLOWED = new EnumMap<>(RunStatus.class);
  static {
    allow(RunStatus.CREATED, RunStatus.QUEUED, RunStatus.CANCELLED);
    allow(RunStatus.QUEUED, RunStatus.RUNNING, RunStatus.CANCELLED);
    allow(RunStatus.RUNNING, RunStatus.WAITING_APPROVAL, RunStatus.PAUSED, RunStatus.BLOCKED, RunStatus.FAILED, RunStatus.COMPLETED, RunStatus.CANCELLED, RunStatus.TERMINATED);
    allow(RunStatus.WAITING_APPROVAL, RunStatus.RUNNING, RunStatus.BLOCKED, RunStatus.FAILED, RunStatus.CANCELLED, RunStatus.TERMINATED);
    allow(RunStatus.PAUSED, RunStatus.RUNNING, RunStatus.CANCELLED, RunStatus.TERMINATED);
    allow(RunStatus.BLOCKED, RunStatus.RUNNING, RunStatus.FAILED, RunStatus.CANCELLED, RunStatus.TERMINATED);
    allow(RunStatus.FAILED, RunStatus.QUEUED, RunStatus.TERMINATED);
  }
  private RunStateMachine() {}
  private static void allow(RunStatus from, RunStatus... to) { ALLOWED.put(from, EnumSet.copyOf(Set.of(to))); }
  public static RunStatus transition(RunStatus from, RunStatus to) {
    if (!ALLOWED.getOrDefault(from, Set.of()).contains(to)) throw new DomainValidationException("Illegal run transition " + from + " -> " + to);
    return to;
  }
  public static RunStatus pause(RunStatus status) { return transition(status, RunStatus.PAUSED); }
  public static RunStatus resume(RunStatus status) { return transition(status, RunStatus.RUNNING); }
  public static RunStatus cancel(RunStatus status) { return transition(status, RunStatus.CANCELLED); }
}
