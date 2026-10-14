package com.eccenca.reasoner;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Single entry point with ROBOT-style sub-commands (stripped down to what we need):
 *
 *   java -jar eccenca-reasoner.jar reason  --input in.owl  --reasoner hermit ... --output out.owl
 *   java -jar eccenca-reasoner.jar explain --input in.owl  --reasoner hermit -M unsatisfiability \
 *                                          --explanation out.md
 *
 * The first token selects the operation and the remaining tokens are that command's arguments,
 * exactly like ROBOT ("robot reason ..." / "robot explain ..."). See {@link ReasonCommand} and
 * {@link ExplainCommand} for the per-command options.
 *
 * Backwards compatibility: the old invocation style used "--reason" as a leading marker flag
 * rather than a sub-command ("java -jar eccenca-reasoner.jar --reason --input ..."). If the very
 * first token starts with "-" (i.e. no sub-command was given), we assume that legacy style and
 * dispatch to the reason command with the arguments unchanged.
 *
 * No CLI framework/dependency is used - dispatch and parsing are done by hand.
 */
public class Main {

  private static final Logger logger = LoggerFactory.getLogger(Main.class);

  public static void main(String[] args) throws Exception {
    int exitCode = run(args);
    if (exitCode != 0) {
      System.exit(exitCode);
    }
  }

  /**
   * Dispatch to the sub-command. Returns the process exit code: 0 on success, 2 for a missing
   * or unknown command (after printing usage). Failures inside a command propagate as
   * exceptions, which end the JVM with exit code 1.
   */
  static int run(String[] args) throws Exception {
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
   * "eccenca-reasoner VERSION (commit HASH)", from the manifest of the jar this class was loaded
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
    return "eccenca-reasoner " + (version != null ? version : "unknown")
        + " (commit " + (commit != null ? commit : "unknown") + ")";
  }

  private static void printUsage() {
    System.err.println("Usage:");
    System.err.println("  java -jar eccenca-reasoner.jar reason  --input <file> [--reasoner <name>] "
        + "[options] --output <file>");
    System.err.println("  java -jar eccenca-reasoner.jar explain --input <file> [--reasoner <name>] "
        + "[-M <mode>] [--axiom <expr>] [--max <n>] --explanation <file.md>");
    System.err.println("  java -jar eccenca-reasoner.jar validate-profile --input <file> "
        + "[--catalog <file>] [--profile Full|DL|EL|QL|RL]");
    System.err.println("  java -jar eccenca-reasoner.jar --version");
  }
}
