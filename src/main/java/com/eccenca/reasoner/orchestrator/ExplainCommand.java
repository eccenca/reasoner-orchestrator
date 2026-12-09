package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.util.IOHelper;
import com.eccenca.reasoner.orchestrator.util.Skolemizer;
import org.semanticweb.owlapi.formats.NTriplesDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The "explain" sub-command - a stripped-down equivalent of ROBOT's "explain":
 *
 *   java -jar reasoner-orchestrator.jar explain --input in.owl --reasoner hermit \
 *       -M unsatisfiability --explanation out.md
 *
 *   java -jar reasoner-orchestrator.jar explain --input in.owl --reasoner hermit \
 *       -M entailment --axiom "'Cat' SubClassOf: 'Animal'" --max 3 --explanation out.md
 *
 * Options:
 *   --input / -i        Input ontology file. Required.
 *   --reasoner / -r     Reasoner name (see ReasonerFactoryHelper). Default: hermit
 *                       (explanation needs a reasoner that can check arbitrary entailments;
 *                       ELK is incomplete for this, so hermit is the sensible default).
 *   -M / --mode         entailment | inconsistency | unsatisfiability. Default: entailment.
 *   --axiom / -a        Manchester-syntax axiom to explain. Required for -M entailment.
 *   --max / -m          Maximum number of explanations per entailment. Default: 1.
 *   --catalog           catalog-v001.xml-style catalog for resolving imports (optional).
 *   --local-imports-only  An import neither in the catalog nor a local file is an error,
 *                       instead of being fetched from its IRI (e.g. from the web).
 *   --explanation / -e  Output Markdown file. Required.
 *   --output / -o       Optional: also save the union of justification axioms behind every
 *                       explanation found (i.e. exactly what's summarized in the Markdown's
 *                       "Axiom Impact" section) as a standalone ontology to this file - not the
 *                       whole input ontology or its imports closure.
 *   --format            nt (default, N-Triples) | ttl (Turtle). Only relevant with --output.
 *   --skolemize         Replace blank nodes in --output with IRIs (see Skolemizer).
 *   --skolem-base       IRI prefix for those IRIs. Default: urn:uuid:
 *   --skolem-scope      Separates the IRIs of different outputs, e.g. the output graph IRI.
 *
 * No CLI framework/dependency is used - arguments are parsed by hand below. Unknown
 * arguments and invalid values are rejected.
 */
public final class ExplainCommand {

  private static final Logger logger = LoggerFactory.getLogger(ExplainCommand.class);

  private ExplainCommand() {}

  /** The parsed command line, with every option's default filled in. */
  static final class Options {
    String inputPath;
    String reasonerName = "hermit";
    ExplainOperation.Mode mode = ExplainOperation.Mode.ENTAILMENT;
    String axiom;
    int max = 1;
    String catalogPath;
    boolean localImportsOnly = false;
    String explanationPath;
    String outputPath;
    String format = "nt";
    boolean skolemize = false;
    String skolemBase;
    String skolemScope;
  }

  public static void run(String[] args) throws Exception {
    run(parse(args));
  }

  static Options parse(String[] args) {
    Options o = new Options();

    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      switch (arg) {
        case "--explain":
          // Marker flag only, for symmetry with the old "--reason" style. Harmless.
          break;
        case "--input":
        case "-i":
          o.inputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--reasoner":
        case "-r":
          o.reasonerName = Args.requireValue(args, ++i, arg);
          break;
        case "--mode":
        case "-M":
          o.mode = ExplainOperation.Mode.parse(Args.requireValue(args, ++i, arg));
          break;
        case "--axiom":
        case "-a":
          o.axiom = Args.requireValue(args, ++i, arg);
          break;
        case "--max":
        case "-m":
          o.max = Args.requireInt(Args.requireValue(args, ++i, arg), arg);
          break;
        case "--catalog":
          o.catalogPath = Args.requireValue(args, ++i, arg);
          break;
        case "--local-imports-only":
          o.localImportsOnly = Args.readBooleanFlag(args, i);
          i = Args.maybeConsumeBooleanValue(args, i);
          break;
        case "--explanation":
        case "-e":
          o.explanationPath = Args.requireValue(args, ++i, arg);
          break;
        case "--output":
        case "-o":
          o.outputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--format":
          o.format = Args.requireValue(args, ++i, arg);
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
        default:
          throw Args.unknownArgument(arg);
      }
    }

    if (o.inputPath == null) {
      throw new IllegalArgumentException("--input is required");
    }
    if (o.explanationPath == null) {
      throw new IllegalArgumentException("--explanation is required");
    }
    if (o.max < 1) {
      throw new IllegalArgumentException("--max must be >= 1");
    }
    if (o.outputPath != null && !"nt".equalsIgnoreCase(o.format)
        && !"ttl".equalsIgnoreCase(o.format)) {
      throw new IllegalArgumentException("--format must be nt or ttl");
    }
    // Like --format, the skolem options only concern --output (nt and ttl are both RDF).
    if (o.skolemize) {
      if (o.skolemBase != null) {
        Skolemizer.checkBase(o.skolemBase);
      }
    } else if (o.skolemBase != null || o.skolemScope != null) {
      throw new IllegalArgumentException("--skolem-base and --skolem-scope require --skolemize");
    }
    // Checked now, not only after loading the ontology, which can take long.
    ExplainOperation.checkReasoner(ReasonerFactoryHelper.getReasonerFactory(o.reasonerName));
    return o;
  }

  static void run(Options o) throws Exception {
    logger.info("Loading ontology from {}", o.inputPath);
    OWLOntology inputOntology = IOHelper.loadOntology(o.inputPath, o.catalogPath, o.localImportsOnly);

    OWLReasonerFactory reasonerFactory = ReasonerFactoryHelper.getReasonerFactory(o.reasonerName);

    logger.info("Explaining ({} mode) with reasoner: {}", o.mode, o.reasonerName);
    ExplainOperation.Result result = ExplainOperation.explain(
        inputOntology, reasonerFactory, o.mode, o.axiom, o.max);

    logger.info("Writing explanation to {}", o.explanationPath);
    File out = new File(o.explanationPath);
    File parent = out.getParentFile();
    if (parent != null) {
      parent.mkdirs();
    }
    Files.write(out.toPath(), result.markdown.getBytes(StandardCharsets.UTF_8));

    if (o.outputPath != null) {
      logger.info("Writing explanation axioms to {}", o.outputPath);
      OWLDocumentFormat docFormat =
          "ttl".equalsIgnoreCase(o.format) ? new TurtleDocumentFormat() : new NTriplesDocumentFormat();
      File ontOut = new File(o.outputPath);
      File ontParent = ontOut.getParentFile();
      if (ontParent != null) {
        ontParent.mkdirs();
      }
      // Save exactly the axioms the explanation was built from (same as the Markdown's
      // "Axiom Impact" section) - not the whole input ontology or its imports closure.
      IOHelper.saveAxiomsAsOntology(
          inputOntology.getOWLOntologyManager(), result.axioms, ontOut, docFormat,
          o.skolemize ? new Skolemizer(o.skolemBase, o.skolemScope) : null);
    }

    logger.info("Done.");
  }
}
