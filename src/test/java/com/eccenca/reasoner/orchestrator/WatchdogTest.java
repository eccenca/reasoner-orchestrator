package com.eccenca.reasoner.orchestrator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.eccenca.reasoner.orchestrator.CliTestSupport.CHAIN_TTL;
import static com.eccenca.reasoner.orchestrator.CliTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchdogTest {

  @TempDir
  Path tmp;

  @Test
  void runsTheActionAfterTheTimeout() throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    Watchdog.start(Duration.ofMillis(20), done::countDown);
    assertTrue(done.await(5, TimeUnit.SECONDS));
  }

  @Test
  void doesNotRunTheActionWhenInterrupted() throws Exception {
    AtomicBoolean ran = new AtomicBoolean();
    Thread watchdog = Watchdog.start(Duration.ofMillis(200), () -> ran.set(true));
    watchdog.interrupt();
    watchdog.join(5000);
    Thread.sleep(300);
    assertFalse(ran.get());
  }

  /** In a JVM of its own, as the watchdog ends the process. */
  @Test
  void stopsACommandThatDoesNotFinishInTimeWithExitCode3() throws Exception {
    String input = write(tmp.resolve("in.ttl"), CHAIN_TTL).toString();
    Process process = new ProcessBuilder(
        System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
        "-cp", System.getProperty("java.class.path"), Main.class.getName(),
        "reason", "--timeout", "0.0001", "--input", input,
        "--output", tmp.resolve("out.nt").toString())
        .redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertTrue(process.waitFor(60, TimeUnit.SECONDS));
    assertEquals(Watchdog.EXIT_CODE, process.exitValue(), output);
    assertTrue(output.contains("Not finished within the time limit of 0.0001 minutes"), output);
  }
}
