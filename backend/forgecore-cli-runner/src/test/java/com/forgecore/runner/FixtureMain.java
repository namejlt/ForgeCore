package com.forgecore.runner;
public final class FixtureMain {
  public static void main(String[] args) throws Exception {
    if (args.length > 0 && "sleep".equals(args[0])) { Thread.sleep(5000); return; }
    System.out.println("{\"type\":\"thread.started\",\"thread_id\":\"fixture-session\"}");
    System.out.println("{\"type\":\"response.output_text.delta\",\"delta\":\"done\"}");
    System.out.flush();
  }
}
