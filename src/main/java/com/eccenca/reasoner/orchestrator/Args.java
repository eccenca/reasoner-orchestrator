package com.eccenca.reasoner.orchestrator;

import java.util.Arrays;

/**
 * Tiny hand-rolled argument-parsing helpers shared by the sub-commands. No CLI framework
 * is used anywhere in this jar - each command scans its own {@code String[] args} and calls
 * these to read values and boolean flags consistently.
 *
 * Parsing is strict: a malformed or unknown argument is an error rather than a warning, so a
 * typo can never silently fall back to a default.
 */
final class Args {

  private Args() {}

  static String requireValue(String[] args, int index, String flag) {
    if (index >= args.length) {
      throw new IllegalArgumentException("Missing value for " + flag);
    }
    return args[index];
  }

  /**
   * Booleans can be passed either as a bare flag ("--reduce", meaning true) or with an
   * explicit value ("--reduce true" / "--reduce false"), matching how the option is used
   * both in the "--reduce" shorthand and in the "--include-indirect true" style options.
   * A bare flag must be followed by another flag or the end of the arguments; any other
   * token (e.g. "--reduce yes") is rejected.
   */
  static boolean readBooleanFlag(String[] args, int index) {
    if (index + 1 < args.length) {
      String next = args[index + 1];
      if ("true".equalsIgnoreCase(next) || "false".equalsIgnoreCase(next)) {
        return Boolean.parseBoolean(next);
      }
      if (!isFlag(next)) {
        throw new IllegalArgumentException("Invalid value for " + args[index] + ": \"" + next
            + "\" (expected true or false, or no value)");
      }
    }
    return true;
  }

  static int maybeConsumeBooleanValue(String[] args, int index) {
    if (index + 1 < args.length) {
      String next = args[index + 1];
      if ("true".equalsIgnoreCase(next) || "false".equalsIgnoreCase(next)) {
        return index + 1;
      }
    }
    return index;
  }

  /**
   * Index of the last value belonging to the multi-valued flag at {@code index}: every token
   * up to the next flag. This lets "--axiom-generators subclass classassertion" be passed
   * either as one quoted argument or as separate arguments.
   */
  static int lastValueIndex(String[] args, int index, String flag) {
    int last = index;
    while (last + 1 < args.length && !isFlag(args[last + 1])) {
      last++;
    }
    if (last == index) {
      throw new IllegalArgumentException("Missing value for " + flag);
    }
    return last;
  }

  /** The values from {@code index + 1} to {@code last}, joined with single spaces. */
  static String joinValues(String[] args, int index, int last) {
    return String.join(" ", Arrays.copyOfRange(args, index + 1, last + 1));
  }

  static int requireInt(String value, String flag) {
    try {
      return Integer.parseInt(value.trim());
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(flag + " must be an integer, got \"" + value + "\"");
    }
  }

  static IllegalArgumentException unknownArgument(String arg) {
    return new IllegalArgumentException("Unknown argument: " + arg);
  }

  private static boolean isFlag(String token) {
    return token.startsWith("-");
  }
}
