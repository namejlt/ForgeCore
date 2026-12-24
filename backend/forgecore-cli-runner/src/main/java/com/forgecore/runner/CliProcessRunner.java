package com.forgecore.runner;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;
public final class CliProcessRunner {
  public ProcessResult run(PreparedCommand command, String stdin, Duration timeout, Function<String, CliEvent> parser, Consumer<CliEvent> sink) throws IOException, InterruptedException {
    long started = System.nanoTime();
    ProcessBuilder pb = new ProcessBuilder(command.argv());
    if (command.workingDirectory() != null) pb.directory(command.workingDirectory().toFile());
    ProcessEnvironment.sanitize(pb, System.getenv(), command.environment());
    Process process = pb.start();
    StringBuilder stderr = new StringBuilder();
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<?> outFuture = pool.submit(() -> { try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) { String line; while ((line = reader.readLine()) != null) sink.accept(parser.apply(line)); } catch (IOException ignored) {} });
      Future<?> errFuture = pool.submit(() -> { try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) { String line; while ((line = reader.readLine()) != null) if (stderr.length() < 64_000) stderr.append(line).append(System.lineSeparator()); } catch (IOException ignored) {} });
      String actualStdin = stdin != null ? stdin : command.stdin(); if (actualStdin != null) { try (OutputStream os = process.getOutputStream()) { os.write(actualStdin.getBytes(StandardCharsets.UTF_8)); } }
      boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
      if (!finished) { process.destroy(); if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly(); }
      try { outFuture.get(2, TimeUnit.SECONDS); } catch (Exception ignored) {}
      try { errFuture.get(2, TimeUnit.SECONDS); } catch (Exception ignored) {}
      long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
      return new ProcessResult(finished ? process.exitValue() : 124, !finished, stderr.toString(), durationMs);
    }
  }
  public ProcessResult run(PreparedCommand command, String stdin, Duration timeout, AgentCliProvider provider, Consumer<CliEvent> sink) throws IOException, InterruptedException {
    return run(command, stdin, timeout, line -> provider.parse(line).stream().findFirst().orElse(new CliEvent(CliEventType.UNKNOWN, line, java.util.Map.of())), sink);
  }
}
