package com.eccenca.reasoner;

import com.eccenca.reasoner.util.IOHelper;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The "reason" sub-command:
 *
 *   java -jar eccenca-reasoner.jar reason --input in.owl --reasoner hermit
 *       --axiom-generators subclass equivalentclass --include-indirect true
 *       --exclude-duplicate-axioms true --exclude-owl-thing true --exclude-tautologies all
 *       --exclude-external-entities true --catalog catalog-v001.xml --output out.owl [--reduce]
 *
 * It always behaves like ROBOT's "reason --create-new-ontology true": the output only contains
 * the (filtered) inferred axioms, never merged with the input ontology's own asserted axioms.
 *
 * --reduce is a trailing param, not a separate command. Passing it is equivalent to piping
 * the reason output through ROBOT's "reduce --reasoner X":
 *
 *   java -jar eccenca-reasoner.jar reason ... --reasoner hermit --reduce
 *   ~ robot.jar reason ... --reasoner hermit reduce --reasoner hermit
 *
 * Use --reduce-reasoner to reduce with a different reasoner than the one used for --reason;
 * otherwise the same --reasoner is reused for the reduce step.
 *
 * No CLI framework/dependency is used - arguments are parsed by hand below. Unknown
 * arguments and invalid values are rejected.
 */
public final class ReasonCommand {

  private static final Logger logger = LoggerFactory.getLogger(ReasonCommand.class);

  private ReasonCommand() {}

  /** Allowed values of --exclude-tautologies ("all" is a synonym for "true"). */
  private static final Set<String> TAUTOLOGY_MODES = Set.of("false", "true", "all", "structural");

  /** The parsed command line, with every option's default filled in. */
  static final class Options {
    String inputPath;
    String reasonerName = "elk";
    String axiomGenerators = "subclass";
    boolean includeIndirect = false;
    boolean excludeDuplicateAxioms = true;
    boolean excludeOwlThing = true;
    String excludeTautologies = "false";
    boolean excludeExternalEntities = false;
    String catalogPath;
    String outputPath;
    boolean reduce = false;
    String reduceReasonerName;

    /** The reasoner the reduce step uses: --reduce-reasoner if given, else --reasoner. */
    String effectiveReduceReasonerName() {
      return reduceReasonerName != null ? reduceReasonerName : reasonerName;
    }
  }

  public static void run(String[] args) throws Exception {
    run(parse(args));
  }

  static Options parse(String[] args) {
    Options o = new Options();

    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      switch (arg) {
        case "--reason":
          // Marker flag only - accepted for backwards compatibility with the old
          // "--reason ..." invocation style (before sub-commands existed).
          break;
        case "--input":
        case "-i":
          o.inputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--reasoner":
        case "-r":
          o.reasonerName = Args.requireValue(args, ++i, arg);
          break;
        case "--reduce-reasoner":
          o.reduceReasonerName = Args.requireValue(args, ++i, arg);
          break;
        case "--axiom-generators":
        case "-A": {
          // Multi-valued: "-A subclass classassertion" and "-A 'subclass classassertion'"
          // are equivalent.
          int last = Args.lastValueIndex(args, i, arg);
          o.axiomGenerators = Args.joinValues(args, i, last);
          i = last;
          break;
        }
        case "--include-indirect":
          o.includeIndirect = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--exclude-duplicate-axioms":
          o.excludeDuplicateAxioms = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--exclude-owl-thing":
          o.excludeOwlThing = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--exclude-tautologies":
          // Not a plain boolean: "false" | "true" (hermit-based) | "structural" | "all"
          o.excludeTautologies = Args.requireValue(args, ++i, arg).toLowerCase();
          if (!TAUTOLOGY_MODES.contains(o.excludeTautologies)) {
            throw new IllegalArgumentException("Invalid value for --exclude-tautologies: \""
                + args[i] + "\" (expected one of: false, true, all, structural)");
          }
          break;
        case "--exclude-external-entities":
          o.excludeExternalEntities = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--catalog":
          o.catalogPath = Args.requireValue(args, ++i, arg);
          break;
        case "--output":
        case "-o":
          o.outputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--reduce":
          o.reduce = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        default:
          throw Args.unknownArgument(arg);
      }
    }

    if (o.inputPath == null) {
      throw new IllegalArgumentException("--input is required");
    }
    if (o.outputPath == null) {
      throw new IllegalArgumentException("--output is required");
    }

    // "all" is a synonym for "true" for --exclude-tautologies, kept for robot-CLI muscle memory
    if ("all".equals(o.excludeTautologies)) {
      o.excludeTautologies = "true";
    }
    return o;
  }

  static void run(Options o) throws Exception {
    logger.info("Loading ontology from {}", o.inputPath);
    OWLOntology inputOntology = IOHelper.loadOntology(o.inputPath, o.catalogPath);

    OWLReasonerFactory reasonerFactory = ReasonerFactoryHelper.getReasonerFactory(o.reasonerName);

    Map<String, String> options = new HashMap<>();
    options.put("axiom-generators", o.axiomGenerators);
    options.put("include-indirect", Boolean.toString(o.includeIndirect));
    options.put("exclude-duplicate-axioms", Boolean.toString(o.excludeDuplicateAxioms));
    options.put("exclude-owl-thing", Boolean.toString(o.excludeOwlThing));
    options.put("exclude-tautologies", o.excludeTautologies);
    options.put("exclude-external-entities", Boolean.toString(o.excludeExternalEntities));

    logger.info("Reasoning with reasoner: {}", o.reasonerName);
    OWLOntology outputOntology =
        ReasonOperation.reasonCreateNewOntology(inputOntology, reasonerFactory, options);

    if (o.reduce) {
      String reduceReasoner = o.effectiveReduceReasonerName();
      logger.info("Reducing with reasoner: {}", reduceReasoner);
      OWLReasonerFactory reduceFactory = ReasonerFactoryHelper.getReasonerFactory(reduceReasoner);
      ReduceOperation.reduce(outputOntology, reduceFactory);
    }

    logger.info("Saving output to {}", o.outputPath);
    IOHelper.saveOntology(outputOntology, o.outputPath);

    logger.info("Done.");
  }
}
