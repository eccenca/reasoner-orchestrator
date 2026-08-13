package com.eccenca.reasoner;

import com.eccenca.reasoner.util.IOHelper;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * The "reason" sub-command:
 *
 *   java -jar eccenca-reasoner.jar reason --input in.owl --reasoner hermit
 *       --axiom-generators "subclass equivalentclass" --include-indirect true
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
 * No CLI framework/dependency is used - arguments are parsed by hand below.
 */
public final class ReasonCommand {

  private static final Logger logger = LoggerFactory.getLogger(ReasonCommand.class);

  private ReasonCommand() {}

  public static void run(String[] args) throws Exception {
    String inputPath = null;
    String reasonerName = "elk";
    String axiomGenerators = "subclass";
    boolean includeIndirect = false;
    boolean excludeDuplicateAxioms = true;
    boolean excludeOwlThing = true;
    String excludeTautologies = "false";
    boolean excludeExternalEntities = false;
    String catalogPath = null;
    String outputPath = null;
    boolean reduce = false;
    String reduceReasonerName = null;

    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      switch (arg) {
        case "--reason":
          // Marker flag only - accepted for backwards compatibility with the old
          // "--reason ..." invocation style (before sub-commands existed).
          break;
        case "--input":
        case "-i":
          inputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--reasoner":
        case "-r":
          reasonerName = Args.requireValue(args, ++i, arg);
          break;
        case "--reduce-reasoner":
          reduceReasonerName = Args.requireValue(args, ++i, arg);
          break;
        case "--axiom-generators":
        case "-A":
          axiomGenerators = Args.requireValue(args, ++i, arg);
          break;
        case "--include-indirect":
          includeIndirect = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--exclude-duplicate-axioms":
          excludeDuplicateAxioms = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--exclude-owl-thing":
          excludeOwlThing = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--exclude-tautologies":
          // Not a plain boolean: "false" | "true" (hermit-based) | "structural" | "all"
          excludeTautologies = Args.requireValue(args, ++i, arg);
          break;
        case "--exclude-external-entities":
          excludeExternalEntities = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--catalog":
          catalogPath = Args.requireValue(args, ++i, arg);
          break;
        case "--output":
        case "-o":
          outputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--reduce":
          reduce = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        default:
          logger.warn("Ignoring unrecognized argument: {}", arg);
      }
    }

    if (inputPath == null) {
      throw new IllegalArgumentException("--input is required");
    }
    if (outputPath == null) {
      throw new IllegalArgumentException("--output is required");
    }

    // "all" is a synonym for "true" for --exclude-tautologies, kept for robot-CLI muscle memory
    if ("all".equalsIgnoreCase(excludeTautologies)) {
      excludeTautologies = "true";
    }

    logger.info("Loading ontology from {}", inputPath);
    OWLOntology inputOntology = IOHelper.loadOntology(inputPath, catalogPath);

    OWLReasonerFactory reasonerFactory = ReasonerFactoryHelper.getReasonerFactory(reasonerName);

    Map<String, String> options = new HashMap<>();
    options.put("axiom-generators", axiomGenerators);
    options.put("include-indirect", Boolean.toString(includeIndirect));
    options.put("exclude-duplicate-axioms", Boolean.toString(excludeDuplicateAxioms));
    options.put("exclude-owl-thing", Boolean.toString(excludeOwlThing));
    options.put("exclude-tautologies", excludeTautologies);
    options.put("exclude-external-entities", Boolean.toString(excludeExternalEntities));

    logger.info("Reasoning with reasoner: {}", reasonerName);
    OWLOntology outputOntology =
        ReasonOperation.reasonCreateNewOntology(inputOntology, reasonerFactory, options);

    if (reduce) {
      String actualReduceReasoner = reduceReasonerName != null ? reduceReasonerName : reasonerName;
      logger.info("Reducing with reasoner: {}", actualReduceReasoner);
      OWLReasonerFactory reduceFactory = ReasonerFactoryHelper.getReasonerFactory(actualReduceReasoner);
      ReduceOperation.reduce(outputOntology, reduceFactory);
    }

    logger.info("Saving output to {}", outputPath);
    IOHelper.saveOntology(outputOntology, outputPath);

    logger.info("Done.");
  }
}
