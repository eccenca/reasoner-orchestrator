package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.util.IOHelper;
import org.semanticweb.owlapi.model.OWLOntology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * The "validate-profile" sub-command - a stripped-down replacement for ROBOT's
 * "merge ... validate-profile", using the OWLAPI OWL 2 profile checkers.
 *
 *   java -jar reasoner-orchestrator.jar validate-profile --input in.owl --catalog catalog-v001.xml
 *   java -jar reasoner-orchestrator.jar validate-profile --input in.owl --profile EL
 *
 * Options:
 *   --input / -i     Input ontology file. Required.
 *   --catalog        catalog-v001.xml-style catalog for resolving imports (optional). The
 *                    profile check covers the whole imports closure, so no "merge" is needed.
 *   --local-imports-only  An import neither in the catalog nor a local file is an error,
 *                    instead of being fetched from its IRI (e.g. from the web).
 *   --profile / -p   A single profile to check: Full | DL | EL | QL | RL (case-insensitive).
 *                    If omitted, every profile is checked.
 *
 * Output contract (for scripting): the names of the profiles the ontology conforms to are
 * printed to STDOUT, one per line, in the order Full, DL, EL, QL, RL. Nothing else goes to
 * stdout (all logging/diagnostics go to stderr - see logback.xml), so a caller can read stdout
 * directly as the list of valid profiles. Exit code is 0 whenever validation ran, regardless of
 * the result; a genuine failure (bad input, unknown profile) exits non-zero with an exception.
 *
 * No CLI framework/dependency is used - arguments are parsed by hand below. Unknown
 * arguments are rejected.
 */
public final class ValidateProfileCommand {

  private static final Logger logger = LoggerFactory.getLogger(ValidateProfileCommand.class);

  private ValidateProfileCommand() {}

  public static void run(String[] args) throws Exception {
    String inputPath = null;
    String catalogPath = null;
    boolean localImportsOnly = false;
    String profile = null;

    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      switch (arg) {
        case "--input":
        case "-i":
          inputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--catalog":
          catalogPath = Args.requireValue(args, ++i, arg);
          break;
        case "--local-imports-only":
          localImportsOnly = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--profile":
        case "-p":
          profile = Args.requireValue(args, ++i, arg);
          break;
        default:
          throw Args.unknownArgument(arg);
      }
    }

    if (inputPath == null) {
      throw new IllegalArgumentException("--input is required");
    }

    logger.info("Loading ontology from {}", inputPath);
    OWLOntology ontology = IOHelper.loadOntology(inputPath, catalogPath, localImportsOnly);

    if (profile != null) {
      // Print the canonical spelling ("EL", not whatever case was typed) per the contract above.
      profile = ValidateProfileOperation.canonicalName(profile);
      if (ValidateProfileOperation.inProfile(ontology, profile)) {
        logger.info("Ontology is in the OWL 2 {} profile.", profile);
        System.out.println(profile);
      } else {
        logger.info("Ontology is NOT in the OWL 2 {} profile.", profile);
      }
    } else {
      List<String> valid = ValidateProfileOperation.validProfiles(ontology);
      logger.info("Valid profiles: {}", valid.isEmpty() ? "(none)" : String.join(", ", valid));
      for (String name : valid) {
        System.out.println(name);
      }
    }

    logger.info("Done.");
  }
}
