package com.eccenca.reasoner;

/**
 * Tiny hand-rolled argument-parsing helpers shared by the sub-commands. No CLI framework
 * is used anywhere in this jar - each command scans its own {@code String[] args} and calls
 * these to read values and boolean flags consistently.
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
   */
  static boolean readBooleanFlag(String[] args, int index) {
    if (index + 1 < args.length) {
      String next = args[index + 1];
      if ("true".equalsIgnoreCase(next) || "false".equalsIgnoreCase(next)) {
        return Boolean.parseBoolean(next);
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
}
