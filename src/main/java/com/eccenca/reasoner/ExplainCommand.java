package com.eccenca.reasoner;

import com.eccenca.reasoner.util.IOHelper;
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
 *   java -jar eccenca-reasoner.jar explain --input in.owl --reasoner hermit \
 *       -M unsatisfiability --explanation out.md
 *
 *   java -jar eccenca-reasoner.jar explain --input in.owl --reasoner hermit \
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
 *   --explanation / -e  Output Markdown file. Required.
 *   --output / -o       Optional: also save the union of justification axioms behind every
 *                       explanation found (i.e. exactly what's summarized in the Markdown's
 *                       "Axiom Impact" section) as a standalone ontology to this file - not the
 *                       whole input ontology or its imports closure.
 *   --format            nt (default, N-Triples) | ttl (Turtle). Only relevant with --output.
 *
 * No CLI framework/dependency is used - arguments are parsed by hand below.
 */
public final class ExplainCommand {

  private static final Logger logger = LoggerFactory.getLogger(ExplainCommand.class);

  private ExplainCommand() {}

  public static void run(String[] args) throws Exception {
    String inputPath = null;
    String reasonerName = "hermit";
    String mode = "entailment";
    String axiom = null;
    int max = 1;
    String catalogPath = null;
    String explanationPath = null;
    String outputPath = null;
    String format = "nt";

    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      switch (arg) {
        case "--explain":
          // Marker flag only, for symmetry with the old "--reason" style. Harmless.
          break;
        case "--input":
        case "-i":
          inputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--reasoner":
        case "-r":
          reasonerName = Args.requireValue(args, ++i, arg);
          break;
        case "--mode":
        case "-M":
          mode = Args.requireValue(args, ++i, arg);
          break;
        case "--axiom":
        case "-a":
          axiom = Args.requireValue(args, ++i, arg);
          break;
        case "--max":
        case "-m":
          max = Integer.parseInt(Args.requireValue(args, ++i, arg));
          break;
        case "--catalog":
          catalogPath = Args.requireValue(args, ++i, arg);
          break;
        case "--explanation":
        case "-e":
          explanationPath = Args.requireValue(args, ++i, arg);
          break;
        case "--output":
        case "-o":
          outputPath = Args.requireValue(args, ++i, arg);
          break;
        case "--format":
          format = Args.requireValue(args, ++i, arg);
          break;
        default:
          logger.warn("Ignoring unrecognized argument: {}", arg);
      }
    }

    if (inputPath == null) {
      throw new IllegalArgumentException("--input is required");
    }
    if (explanationPath == null) {
      throw new IllegalArgumentException("--explanation is required");
    }
    if (max < 1) {
      throw new IllegalArgumentException("--max must be >= 1");
    }
    if (outputPath != null && !"nt".equalsIgnoreCase(format) && !"ttl".equalsIgnoreCase(format)) {
      throw new IllegalArgumentException("--format must be nt or ttl");
    }

    ExplainOperation.Mode parsedMode = ExplainOperation.Mode.parse(mode);

    logger.info("Loading ontology from {}", inputPath);
    OWLOntology inputOntology = IOHelper.loadOntology(inputPath, catalogPath);

    OWLReasonerFactory reasonerFactory = ReasonerFactoryHelper.getReasonerFactory(reasonerName);

    logger.info("Explaining ({} mode) with reasoner: {}", parsedMode, reasonerName);
    ExplainOperation.Result result = ExplainOperation.explain(
        inputOntology, reasonerFactory, parsedMode, axiom, max);

    logger.info("Writing explanation to {}", explanationPath);
    File out = new File(explanationPath);
    File parent = out.getParentFile();
    if (parent != null) {
      parent.mkdirs();
    }
    Files.write(out.toPath(), result.markdown.getBytes(StandardCharsets.UTF_8));

    if (outputPath != null) {
      logger.info("Writing explanation axioms to {}", outputPath);
      OWLDocumentFormat docFormat =
          "ttl".equalsIgnoreCase(format) ? new TurtleDocumentFormat() : new NTriplesDocumentFormat();
      File ontOut = new File(outputPath);
      File ontParent = ontOut.getParentFile();
      if (ontParent != null) {
        ontParent.mkdirs();
      }
      // Save exactly the axioms the explanation was built from (same as the Markdown's
      // "Axiom Impact" section) - not the whole input ontology or its imports closure.
      IOHelper.saveAxiomsAsOntology(
          inputOntology.getOWLOntologyManager(), result.axioms, ontOut, docFormat);
    }

    logger.info("Done.");
  }
}
