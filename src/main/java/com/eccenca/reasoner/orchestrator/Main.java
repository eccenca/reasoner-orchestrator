package com.eccenca.reasoner.orchestrator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Single entry point with ROBOT-style sub-commands (stripped down to what we need):
 *
 *   java -jar reasoner-orchestrator.jar reason  --input in.owl  --reasoner hermit ... --output out.owl
 *   java -jar reasoner-orchestrator.jar explain --input in.owl  --reasoner hermit -M unsatisfiability \
 *                                          --explanation out.md
 *
 * The first token selects the operation and the remaining tokens are that command's arguments,
 * exactly like ROBOT ("robot reason ..." / "robot explain ..."). See {@link ReasonCommand} and
 * {@link ExplainCommand} for the per-command options.
 *
 * Backwards compatibility: the old invocation style used "--reason" as a leading marker flag
 * rather than a sub-command ("java -jar reasoner-orchestrator.jar --reason --input ..."). If the very
 * first token starts with "-" (i.e. no sub-command was given), we assume that legacy style and
 * dispatch to the reason command with the arguments unchanged.
 *
 * No CLI framework/dependency is used - dispatch and parsing are done by hand.
 */
public class Main {

  private static final Logger logger = LoggerFactory.getLogger(Main.class);

  /**
   * The stack size of the thread that runs the command. The reasoners recurse once per level of
   * some structures, e.g. JFact once per class of a chain of subclasses or per member of a
   * DisjointClasses axiom, and overflowed the default stack (about 1 MB) at a few thousand classes
   * or a thousand members. The size is only reserved: memory is used only as deep as the stack
   * actually gets.
   */
  static final long STACK_SIZE = 512L * 1024 * 1024;

  public static void main(String[] args) throws Exception {
    int exitCode = runWithLargeStack(args);
    if (exitCode != 0) {
      System.exit(exitCode);
    }
  }

  /** {@link #run} on a thread with a stack of {@link #STACK_SIZE}, passing on its failure. */
  static int runWithLargeStack(String[] args) throws Exception {
    int[] exitCode = new int[1];
    Throwable[] failure = new Throwable[1];
    Thread thread = new Thread(null, () -> {
      try {
        exitCode[0] = run(args);
      } catch (Throwable t) {
        failure[0] = t;
      }
    }, "reasoner-orchestrator", STACK_SIZE);
    thread.start();
    thread.join();
    if (failure[0] instanceof Exception) {
      throw (Exception) failure[0];
    }
    if (failure[0] instanceof Error) {
      throw (Error) failure[0];
    }
    return exitCode[0];
  }

  /**
   * Dispatch to the sub-command. Returns the process exit code: 0 on success, 2 for a missing
   * or unknown command (after printing usage). Failures inside a command propagate as
   * exceptions, which end the JVM with exit code 1. With --timeout, a command that doesn't
   * finish in time ends the JVM with exit code 3 (see {@link Watchdog}).
   */
  static int run(String[] args) throws Exception {
    int timeoutIndex = Arrays.asList(args).indexOf("--timeout");
    if (timeoutIndex < 0) {
      return dispatch(args);
    }
    double minutes = parseTimeout(Args.requireValue(args, timeoutIndex + 1, "--timeout"));
    String[] rest = new String[args.length - 2];
    System.arraycopy(args, 0, rest, 0, timeoutIndex);
    System.arraycopy(args, timeoutIndex + 2, rest, timeoutIndex, args.length - timeoutIndex - 2);
    if (minutes == 0) {
      return dispatch(rest);
    }
    Thread watchdog = Watchdog.start(Duration.ofMillis(Math.round(minutes * 60_000)),
        Watchdog.stopProcess(new BigDecimal(Double.toString(minutes)).stripTrailingZeros()
            .toPlainString() + (minutes == 1 ? " minute" : " minutes")));
    try {
      return dispatch(rest);
    } finally {
      watchdog.interrupt();
    }
  }

  /** The value of --timeout: minutes, 0 for no limit. */
  static double parseTimeout(String value) {
    double minutes;
    try {
      minutes = Double.parseDouble(value.trim());
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(
          "--timeout must be a number of minutes, got \"" + value + "\"");
    }
    if (!(minutes >= 0) || Double.isInfinite(minutes)) {
      throw new IllegalArgumentException(
          "--timeout must be a number of minutes, 0 for no limit, got \"" + value + "\"");
    }
    return minutes;
  }

  private static int dispatch(String[] args) throws Exception {
    if (args.length == 0) {
      printUsage();
      return 2;
    }

    String first = args[0];

    if (args.length == 1 && "--version".equals(first)) {
      System.out.println(versionLine());
      return 0;
    }

    // Legacy style: no sub-command, arguments start straight away with a flag.
    // Treat the whole thing as a "reason" invocation (this is what "--reason ..." used to do).
    if (first.startsWith("-")) {
      ReasonCommand.run(args);
      return 0;
    }

    String[] rest = Arrays.copyOfRange(args, 1, args.length);
    switch (first.toLowerCase(Locale.ROOT)) {
      case "reason":
        ReasonCommand.run(rest);
        return 0;
      case "explain":
        ExplainCommand.run(rest);
        return 0;
      case "validate-profile":
        ValidateProfileCommand.run(rest);
        return 0;
      default:
        logger.error("Unknown command: {}", first);
        printUsage();
        return 2;
    }
  }

  /**
   * "reasoner-orchestrator VERSION (commit HASH)", from the manifest of the jar this class was loaded
   * from. Outside a jar (e.g. running from target/classes in tests or an IDE) both are "unknown".
   */
  static String versionLine() {
    String version = null;
    String commit = null;
    try {
      Path location = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
      if (Files.isRegularFile(location)) {
        try (JarFile jar = new JarFile(location.toFile())) {
          Manifest manifest = jar.getManifest();
          if (manifest != null) {
            version = manifest.getMainAttributes().getValue("Implementation-Version");
            commit = manifest.getMainAttributes().getValue("Implementation-Commit");
          }
        }
      }
    } catch (Exception e) {
      logger.debug("Could not read the jar manifest", e);
    }
    return "reasoner-orchestrator " + (version != null ? version : "unknown")
        + " (commit " + (commit != null ? commit : "unknown") + ")";
  }

  private static void printUsage() {
    System.err.println("Usage:");
    System.err.println("  java -jar reasoner-orchestrator.jar reason  --input <file> [--reasoner <name>] "
        + "[options] --output <file>");
    System.err.println("  java -jar reasoner-orchestrator.jar explain --input <file> [--reasoner <name>] "
        + "[-M <mode>] [--axiom <expr>] [--max <n>] --explanation <file.md>");
    System.err.println("  java -jar reasoner-orchestrator.jar validate-profile --input <file> "
        + "[--catalog <file>] [--profile Full|DL|EL|QL|RL]");
    System.err.println("  java -jar reasoner-orchestrator.jar --version");
    System.err.println("Any command takes --timeout <minutes>: if it doesn't finish in time, it "
        + "stops with exit code " + Watchdog.EXIT_CODE + ".");
  }
}
