package com.forgecore.domain.run;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
class RunStateMachineTest {
  @Test void pauseResumeAndCancelAreValidated() {
    assertThat(RunStateMachine.pause(RunStatus.RUNNING)).isEqualTo(RunStatus.PAUSED);
    assertThat(RunStateMachine.resume(RunStatus.PAUSED)).isEqualTo(RunStatus.RUNNING);
    assertThat(RunStateMachine.cancel(RunStatus.WAITING_APPROVAL)).isEqualTo(RunStatus.CANCELLED);
    assertThatThrownBy(() -> RunStateMachine.resume(RunStatus.COMPLETED)).isInstanceOf(RuntimeException.class);
  }
}
