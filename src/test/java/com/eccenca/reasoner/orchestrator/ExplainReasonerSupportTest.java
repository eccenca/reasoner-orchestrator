package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.util.IOHelper;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.eccenca.reasoner.orchestrator.CliTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Which reasoner explains what.
 *
 * Every explanation mode is run with every reasoner over a small example ontology whose
 * justifications are known, and the justification axioms ({@link ExplainOperation.Result#axioms})
 * are compared exactly. For each example the test states, per reasoner, whether it explains the
 * example, finds nothing, finds a wrong justification, or fails. The cmem plugin's Validate task
 * offers HermiT and JFact for explanations.
 *
 * The structural reasoner does not reason: it would find no inconsistency or unsatisfiable
 * class, and for an entailment report a wrong justification (not even the same one every time).
 * Explaining with it is therefore rejected.
 *
 * If a reasoner or library upgrade changes what is supported, this test fails and the README
 * (and the plugin's reasoner options) may need updating along with it.
 */
class ExplainReasonerSupportTest {

  private static final String NS = "http://example.org/test#";

  private static final List<String> REASONERS =
      List.of("elk", "elk_emr", "hermit", "jfact", "structural");

  /** What a reasoner does with an example. */
  private enum Outcome {
    /** The justification axioms are exactly the expected ones. */
    EXPLAINED,
    /** No explanation is found. */
    NONE,
    /** A justification is reported, but not the expected one. */
    WRONG,
    /** The explanation fails with an exception. */
    FAILS
  }

  /**
   * One example: a name, the mode, the example ontology (Manchester frames), the axiom to
   * explain (entailment mode only), the maximum number of explanations, the expected
   * justification axioms (the union over all explanations), and each reasoner's outcome.
   */
  private record Example(String name, ExplainOperation.Mode mode, String frames, String axiom,
      int max, Function<OWLDataFactory, Set<OWLAxiom>> justification,
      Map<String, Outcome> outcomes) {
    @Override
    public String toString() {
      return name;
    }
  }

  private static OWLClass c(OWLDataFactory df, String name) {
    return df.getOWLClass(IRI.create(NS + name));
  }

  private static OWLNamedIndividual i(OWLDataFactory df, String name) {
    return df.getOWLNamedIndividual(IRI.create(NS + name));
  }

  private static Map<String, Outcome> outcomes(Outcome elk, Outcome elkEmr, Outcome hermit,
      Outcome jfact, Outcome structural) {
    return Map.of("elk", elk, "elk_emr", elkEmr, "hermit", hermit, "jfact", jfact,
        "structural", structural);
  }

  private static final String TWO_REASONS_UNSATISFIABLE = """
      Class: A DisjointWith: B
      Class: B
      Class: D DisjointWith: E
      Class: E
      Class: C SubClassOf: A, B, D, E
      """;

  private static final List<Example> EXAMPLES = List.of(
      new Example("inconsistency", ExplainOperation.Mode.INCONSISTENCY, """
          Class: A DisjointWith: B
          Class: B
          Individual: i Types: A, B
          """, null, 1,
          df -> Set.of(df.getOWLDisjointClassesAxiom(c(df, "A"), c(df, "B")),
              df.getOWLClassAssertionAxiom(c(df, "A"), i(df, "i")),
              df.getOWLClassAssertionAxiom(c(df, "B"), i(df, "i"))),
          outcomes(Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED,
              Outcome.FAILS)),
      new Example("unsatisfiability", ExplainOperation.Mode.UNSATISFIABILITY, """
          Class: A DisjointWith: B
          Class: B
          Class: C SubClassOf: A, B
          """, null, 1,
          df -> Set.of(df.getOWLDisjointClassesAxiom(c(df, "A"), c(df, "B")),
              df.getOWLSubClassOfAxiom(c(df, "C"), c(df, "A")),
              df.getOWLSubClassOfAxiom(c(df, "C"), c(df, "B"))),
          outcomes(Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED,
              Outcome.FAILS)),
      new Example("unsatisfiability, max 1 of 2", ExplainOperation.Mode.UNSATISFIABILITY,
          TWO_REASONS_UNSATISFIABLE, null, 1,
          // Either of the two justifications; checked by size below.
          df -> null,
          outcomes(Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED,
              Outcome.FAILS)),
      new Example("unsatisfiability, max 2 of 2", ExplainOperation.Mode.UNSATISFIABILITY,
          TWO_REASONS_UNSATISFIABLE, null, 2,
          df -> Set.of(df.getOWLDisjointClassesAxiom(c(df, "A"), c(df, "B")),
              df.getOWLSubClassOfAxiom(c(df, "C"), c(df, "A")),
              df.getOWLSubClassOfAxiom(c(df, "C"), c(df, "B")),
              df.getOWLDisjointClassesAxiom(c(df, "D"), c(df, "E")),
              df.getOWLSubClassOfAxiom(c(df, "C"), c(df, "D")),
              df.getOWLSubClassOfAxiom(c(df, "C"), c(df, "E"))),
          outcomes(Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED,
              Outcome.FAILS)),
      new Example("entailment", ExplainOperation.Mode.ENTAILMENT, """
          Class: A
          Class: B SubClassOf: A
          Class: C SubClassOf: B
          """, "C SubClassOf: A", 1,
          df -> Set.of(df.getOWLSubClassOfAxiom(c(df, "C"), c(df, "B")),
              df.getOWLSubClassOfAxiom(c(df, "B"), c(df, "A"))),
          outcomes(Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED, Outcome.EXPLAINED,
              Outcome.FAILS)));

  static Stream<Arguments> examplesByReasoner() {
    return EXAMPLES.stream().flatMap(e -> REASONERS.stream().map(r -> Arguments.of(e, r)));
  }

  @TempDir
  Path tmp;

  @ParameterizedTest(name = "{0} with {1}")
  @MethodSource("examplesByReasoner")
  void explainFindsTheKnownJustificationExactlyWithSupportingReasoners(Example example,
      String reasoner) throws Exception {
    Path inputFile = write(tmp.resolve("in.omn"), "Prefix: : <" + NS + ">\n"
        + "Ontology: <http://example.org/test>\n" + example.frames());
    OWLOntology input = IOHelper.loadOntology(inputFile.toString());
    OWLDataFactory df = input.getOWLOntologyManager().getOWLDataFactory();
    OWLReasonerFactory factory = ReasonerFactoryHelper.getReasonerFactory(reasoner);

    Outcome outcome;
    String detail;
    try {
      ExplainOperation.Result result =
          ExplainOperation.explain(input, factory, example.mode(), example.axiom(), example.max());
      Set<OWLAxiom> expected = example.justification().apply(df);
      if (result.axioms.isEmpty()) {
        outcome = Outcome.NONE;
      } else if (expected == null ? result.axioms.size() == 3 : result.axioms.equals(expected)) {
        outcome = Outcome.EXPLAINED;
      } else {
        outcome = Outcome.WRONG;
      }
      detail = "justification axioms: " + result.axioms;
    } catch (Exception e) {
      outcome = Outcome.FAILS;
      detail = "exception: " + e;
    }

    assertEquals(example.outcomes().get(reasoner), outcome, detail);
  }
}
