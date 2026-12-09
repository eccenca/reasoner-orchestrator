package com.eccenca.reasoner.orchestrator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

/**
 * Ends the process if a command doesn't finish within the time limit given with --timeout.
 *
 * Ending the process works whatever the command is doing: HermiT and JFact check a time limit of
 * their own only at some points of their reasoning, ELK not at all, and loading the input and
 * writing the output take time too.
 */
final class Watchdog {

  /** The exit code of a command stopped by the time limit (1 is an error, 2 a usage error). */
  static final int EXIT_CODE = 3;

  private static final Logger logger = LoggerFactory.getLogger(Watchdog.class);

  private Watchdog() {}

  /**
   * Starts a daemon thread that runs {@code onTimeout} after {@code timeout}, unless it is
   * interrupted before.
   */
  static Thread start(Duration timeout, Runnable onTimeout) {
    Thread thread = new Thread(() -> {
      try {
        Thread.sleep(timeout.toMillis());
      } catch (InterruptedException e) {
        return;
      }
      onTimeout.run();
    }, "reasoner-orchestrator-timeout");
    thread.setDaemon(true);
    thread.start();
    return thread;
  }

  /** Reports that the time limit is over and ends the JVM with {@link #EXIT_CODE}. */
  static Runnable stopProcess(String limit) {
    return () -> {
      logger.error("Not finished within the time limit of {} (--timeout); stopped.", limit);
      System.err.flush();
      System.out.flush();
      // halt, not exit: shutdown hooks or a reasoner thread must not keep the process alive
      Runtime.getRuntime().halt(EXIT_CODE);
    };
  }
}
