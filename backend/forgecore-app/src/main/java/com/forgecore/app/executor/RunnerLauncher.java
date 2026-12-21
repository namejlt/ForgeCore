package com.forgecore.app.executor;
import com.forgecore.runner.*;
import java.time.Duration;
public interface RunnerLauncher { RunnerResult launch(RunnerTask task, Duration timeout); }
