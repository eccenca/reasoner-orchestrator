package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.util.IOHelper;
import com.eccenca.reasoner.orchestrator.util.Skolemizer;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The "reason" sub-command:
 *
 *   java -jar reasoner-orchestrator.jar reason --input in.owl --reasoner hermit
 *       --axiom-generators subclass equivalentclass --include-indirect true
 *       --exclude-duplicate-axioms true --exclude-owl-thing true --exclude-tautologies all
 *       --exclude-external-entities true --catalog catalog-v001.xml --output out.owl [--reduce]
 *
 * It always behaves like ROBOT's "reason --create-new-ontology true": the output only contains
 * the (filtered) inferred axioms, never merged with the input ontology's own asserted axioms.
 *
 * --reduce is a trailing param, not a separate command. It removes the inferred subClassOf
 * edges that are redundant given the input's class hierarchy, as ROBOT's "reduce" between
 * "reason" and "unmerge" does:
 *
 *   java -jar reasoner-orchestrator.jar reason ... --reasoner hermit --reduce
 *   ~ robot.jar reason ... --reasoner hermit reduce --reasoner hermit unmerge --input in.owl
 *
 * Use --reduce-reasoner to reduce with a different reasoner than the one used for --reason;
 * otherwise the same --reasoner is reused for the reduce step.
 *
 * --local-imports-only makes an import that is neither in the --catalog nor a local file an
 * error; otherwise it is fetched from its IRI, e.g. from the web.
 *
 * --skolemize replaces the blank nodes of the output with stable IRIs (see Skolemizer):
 * --skolem-base sets their prefix (default urn:uuid:), --skolem-scope separates the IRIs of
 * different outputs (e.g. pass the output graph IRI).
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
  /** Reasoners whose inferences don't change the class hierarchy they computed. */
  private static final Set<String> REUSABLE_FOR_REDUCE = Set.of("elk", "hermit", "jfact");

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
    boolean localImportsOnly = false;
    String outputPath;
    boolean reduce = false;
    String reduceReasonerName;
    boolean skolemize = false;
    String skolemBase;
    String skolemScope;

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
          o.excludeTautologies = Args.requireValue(args, ++i, arg).toLowerCase(Locale.ROOT);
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
        case "--local-imports-only":
          o.localImportsOnly = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--output":
        case "-o":
          o.outputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--skolemize":
          o.skolemize = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--skolem-base":
          o.skolemBase = Args.requireValue(args, ++i, arg);
          break;
        case "--skolem-scope":
          o.skolemScope = Args.requireValue(args, ++i, arg);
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
    if (o.skolemize) {
      IOHelper.checkSkolemizable(new File(o.outputPath));
      if (o.skolemBase != null) {
        Skolemizer.checkBase(o.skolemBase);
      }
    } else if (o.skolemBase != null || o.skolemScope != null) {
      throw new IllegalArgumentException("--skolem-base and --skolem-scope require --skolemize");
    }

    // Checked now, not only after loading the ontology, which can take long.
    ReasonerFactoryHelper.getReasonerFactory(o.reasonerName);
    if (o.reduceReasonerName != null) {
      if (!o.reduce) {
        throw new IllegalArgumentException("--reduce-reasoner requires --reduce");
      }
      ReasonerFactoryHelper.getReasonerFactory(o.reduceReasonerName);
    }

    // "all" is a synonym for "true" for --exclude-tautologies, kept for robot-CLI muscle memory
    if ("all".equals(o.excludeTautologies)) {
      o.excludeTautologies = "true";
    }
    return o;
  }

  static void run(Options o) throws Exception {
    logger.info("Loading ontology from {}", o.inputPath);
    OWLOntology inputOntology = IOHelper.loadOntology(o.inputPath, o.catalogPath, o.localImportsOnly);

    OWLReasonerFactory reasonerFactory = ReasonerFactoryHelper.getReasonerFactory(o.reasonerName);

    Map<String, String> options = new HashMap<>();
    options.put("axiom-generators", o.axiomGenerators);
    options.put("include-indirect", Boolean.toString(o.includeIndirect));
    options.put("exclude-duplicate-axioms", Boolean.toString(o.excludeDuplicateAxioms));
    options.put("exclude-owl-thing", Boolean.toString(o.excludeOwlThing));
    options.put("exclude-tautologies", o.excludeTautologies);
    options.put("exclude-external-entities", Boolean.toString(o.excludeExternalEntities));

    logger.info("Reasoning with reasoner: {}", o.reasonerName);
    String reduceReasoner = o.effectiveReduceReasonerName();
    OWLReasonerFactory reduceFactory =
        o.reduce ? ReasonerFactoryHelper.getReasonerFactory(reduceReasoner) : null;
    // The reduce step can use the class hierarchy the reasoning step computed, if it uses the
    // same reasoner and that reasoner's inferences don't change its hierarchy. They change the
    // structural reasoner's, which only follows stated axioms; elk_emr's outputs have anonymous
    // superclasses, which need a reasoner of their own anyway.
    boolean reuse = o.reduce && reduceReasoner.equalsIgnoreCase(o.reasonerName)
        && REUSABLE_FOR_REDUCE.contains(o.reasonerName.toLowerCase(Locale.ROOT));
    OWLOntology outputOntology = ReasonOperation.reasonCreateNewOntology(
        inputOntology, reasonerFactory, options, !reuse ? null : (output, classified) -> {
          logger.info("Reducing with reasoner: {} (its class hierarchy from reasoning)",
              reduceReasoner);
          ReduceOperation.reduce(output, inputOntology, reduceFactory, classified);
        });

    if (o.reduce && !reuse) {
      logger.info("Reducing with reasoner: {}", reduceReasoner);
      ReduceOperation.reduce(outputOntology, inputOntology, reduceFactory);
    }

    ReasonOperation.declareProperties(outputOntology);

    logger.info("Saving output to {}", o.outputPath);
    Skolemizer skolemizer = o.skolemize ? new Skolemizer(o.skolemBase, o.skolemScope) : null;
    IOHelper.saveOntology(outputOntology, new File(o.outputPath), skolemizer);

    logger.info("Done.");
  }
}
