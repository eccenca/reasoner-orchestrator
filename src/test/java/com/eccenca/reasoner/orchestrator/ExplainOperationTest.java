package com.eccenca.reasoner.orchestrator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Timeout;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import uk.ac.manchester.cs.jfact.JFactFactory;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link ExplainOperation}. The {@link ExplainOperation.Mode} parsing is pure and
 * needs no fixtures. The explanation-generation tests are real integration tests against HermiT
 * (already a project dependency), since explainAsMarkdown/explain take an OWLReasonerFactory
 * directly - no IOHelper or ReasonerFactoryHelper needed.
 *
 * Most generation tests exercise {@link ExplainOperation#explainAsMarkdown}, since it's the
 * thinner surface. A dedicated section below exercises {@link ExplainOperation#explain}
 * directly, to check that {@link ExplainOperation.Result#axioms} is exactly the justification
 * axioms (the "Axiom Impact" set) and not, say, every axiom in the ontology.
 */
class ExplainOperationTest {

  private static final String NS = "http://example.org/test#";
  private static final OWLReasonerFactory HERMIT = new ReasonerFactory();

  // --- Mode.parse -----------------------------------------------------------------------------

  @Test
  void parse_null_defaultsToEntailment() {
    assertEquals(ExplainOperation.Mode.ENTAILMENT, ExplainOperation.Mode.parse(null));
  }

  @ParameterizedTest
  @EnumSource(ExplainOperation.Mode.class)
  void parse_eachModeByItsName(ExplainOperation.Mode mode) {
    assertEquals(mode, ExplainOperation.Mode.parse(mode.name().toLowerCase()));
  }

  @Test
  void parse_isCaseInsensitiveAndTrimsWhitespace() {
    assertEquals(ExplainOperation.Mode.INCONSISTENCY, ExplainOperation.Mode.parse("INCONSISTENCY"));
    assertEquals(ExplainOperation.Mode.INCONSISTENCY, ExplainOperation.Mode.parse("  inconsistency  "));
    assertEquals(ExplainOperation.Mode.UNSATISFIABILITY, ExplainOperation.Mode.parse("Unsatisfiability"));
  }

  @Test
  void parse_unknownMode_throwsIllegalArgumentException() {
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
        () -> ExplainOperation.Mode.parse("not-a-mode"));
    assertTrue(ex.getMessage().contains("not-a-mode"));
  }

  // --- explainAsMarkdown: UNSATISFIABILITY -----------------------------------------------------

  @Test
  void unsatisfiability_onASatisfiableOntology_reportsNoExplanations() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);

    assertEquals("No explanations found.\n", markdown);
  }

  // --- explainAsMarkdown: INCONSISTENCY ---------------------------------------------------------

  /**
   * The inconsistency generator gave its reasoners a time limit of 0 ms. HermiT ignores that, but
   * JFact enforces it: every consistency check that took more than a few steps of its tableau
   * threw a TimeOutException, so -M inconsistency failed with JFact on all but tiny ontologies,
   * consistent or not.
   */
  @Test
  void inconsistency_withJFact_hasNoTimeLimit() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(p, b)));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, df.getOWLObjectUnionOf(c, d)));
    for (int k = 0; k < 100; k++) {
      OWLNamedIndividual ik = df.getOWLNamedIndividual(IRI.create(NS + "i" + k));
      manager.addAxiom(onto, df.getOWLClassAssertionAxiom(a, ik));
      manager.addAxiom(onto, df.getOWLObjectPropertyAssertionAxiom(p, ik,
          df.getOWLNamedIndividual(IRI.create(NS + "i" + (k + 1)))));
    }
    OWLReasonerFactory jfact = new JFactFactory();

    assertTrue(ExplainOperation.explain(onto, jfact, ExplainOperation.Mode.INCONSISTENCY, null, 1)
        .axioms.isEmpty());

    OWLNamedIndividual i0 = df.getOWLNamedIndividual(IRI.create(NS + "i0"));
    OWLAxiom notA = df.getOWLClassAssertionAxiom(df.getOWLObjectComplementOf(a), i0);
    manager.addAxiom(onto, notA);
    assertEquals(Set.of(df.getOWLClassAssertionAxiom(a, i0), notA),
        ExplainOperation.explain(onto, jfact, ExplainOperation.Mode.INCONSISTENCY, null, 1)
            .axioms);
  }

  // --- explainAsMarkdown: ENTAILMENT -------------------------------------------------------------

  @Test
  void entailment_explainsADirectlyAssertedAxiom() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "A SubClassOf: B", 1);

    assertNotEquals("No explanations found.\n", markdown);
    assertTrue(markdown.contains("A"));
    assertTrue(markdown.contains("B"));
  }

  /**
   * The interesting case for -M entailment: an axiom that is <em>not</em> asserted anywhere but
   * follows from two that are. The justification must be exactly the two asserted axioms that
   * carry the entailment - which is the whole point of the command.
   */
  @Test
  void entailment_explainsAnUnassertedEntailmentWithItsExactJustification() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLAxiom aSubB = df.getOWLSubClassOfAxiom(a, b);
    OWLAxiom bSubC = df.getOWLSubClassOfAxiom(b, c);
    manager.addAxiom(onto, aSubB);
    manager.addAxiom(onto, bSubC);
    // An unrelated axiom that must not show up in the justification.
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(
        df.getOWLClass(IRI.create(NS + "X")), df.getOWLClass(IRI.create(NS + "Y"))));

    ExplainOperation.Result result = ExplainOperation.explain(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "A SubClassOf: C", 1);

    assertEquals(Set.of(aSubB, bSubC), result.axioms,
        "A SubClassOf C is entailed exactly by A SubClassOf B plus B SubClassOf C");
    assertTrue(result.markdown.contains("# Axiom Impact"));
    assertTrue(result.markdown.contains("# Ontologies used"));
  }

  /**
   * The Markdown renders every entity as "[label](IRI)", preferring rdfs:label over the IRI
   * fragment (see ExplainOperation's AnnotationValueShortFormProvider + LinkingShortFormProvider).
   * Nothing else in this suite would notice if that link substitution broke.
   */
  @Test
  void markdown_rendersEntitiesAsLinksUsingTheirRdfsLabel() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLAnnotationAssertionAxiom(
        df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("Alpha")));

    // The axiom names A by its label (its IRI fragment works too, see
    // entailment_axiomExpressionResolvesEntitiesByRdfsLabelOrIriFragment below).
    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "Alpha SubClassOf: B", 1);

    assertTrue(markdown.contains("[Alpha](" + NS + "A)"),
        "A carries rdfs:label \"Alpha\" and should render as a labelled Markdown link, was:\n"
            + markdown);
    assertTrue(markdown.contains("[B](" + NS + "B)"),
        "B has no label, so it should fall back to its IRI fragment, was:\n" + markdown);
  }

  /**
   * Entity names in --axiom are rdfs:labels or IRI fragments, as in ROBOT: an entity with a
   * label (e.g. pizza's, in Portuguese only) can still be named by its fragment.
   */
  @Test
  void entailment_axiomExpressionResolvesEntitiesByRdfsLabelOrIriFragment() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLAnnotationAssertionAxiom(
        df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("Alpha")));

    assertNotEquals("No explanations found.\n", ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "Alpha SubClassOf: B", 1));
    assertNotEquals("No explanations found.\n", ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "A SubClassOf: B", 1));
  }

  /** Manchester syntax puts names with spaces in single quotes; any name may be quoted. */
  @Test
  void entailment_axiomExpressionMayQuoteNames() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLAnnotationAssertionAxiom(
        df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("Alpha Beta")));

    assertNotEquals("No explanations found.\n", ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "'Alpha Beta' SubClassOf: 'B'", 1));
  }

  /**
   * As in ROBOT, a justification is a tree: each axiom indented under the axiom whose right-hand
   * side it is about. An axiom without a subject (a disjointness) stays at the top level.
   */
  @Test
  void markdown_nestsEachAxiomUnderTheOneItBuildsOn() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, c));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, d));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(c, d));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);

    String link = "[%1$s](" + NS + "%1$s)";
    String expected = String.join("\n",
        "  - " + String.format(link, "A") + " SubClassOf " + String.format(link, "B"),
        "    - " + String.format(link, "B") + " SubClassOf " + String.format(link, "C"),
        "  - " + String.format(link, "A") + " SubClassOf " + String.format(link, "D"),
        "  - " + String.format(link, "C") + " DisjointWith " + String.format(link, "D"),
        "");
    assertTrue(markdown.contains(expected), markdown);
  }

  /**
   * Labels and literals are shown as they are: they can't add code, emphasis, links or HTML, nor
   * end the list item with a line break.
   */
  @Test
  void markdown_showsLabelsAndLiteralsAsTheyAre() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClassExpression hasValue = df.getOWLDataHasValue(
        df.getOWLDataProperty(IRI.create(NS + "p")), df.getOWLLiteral("line\n# [q](r)"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, hasValue));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(hasValue, b));
    manager.addAxiom(onto, df.getOWLAnnotationAssertionAxiom(
        df.getRDFSLabel(), a.getIRI(), df.getOWLLiteral("A [x] *y* `z` <b>\nnext")));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "A SubClassOf: B", 1);

    assertTrue(markdown.contains("[A \\[x\\] \\*y\\* \\`z\\` \\<b\\> next](" + NS + "A)"),
        markdown);
    assertTrue(markdown.contains(" value \"line # \\[q\\](r)\""), markdown);
  }

  /** A balanced pair of parentheses, as in DBpedia's IRIs, can stay in a link; one alone can't. */
  @Test
  void markdown_linksToIrisWithParentheses() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass balanced = df.getOWLClass(IRI.create(NS + "A_(1)"));
    OWLClass unbalanced = df.getOWLClass(IRI.create(NS + "B)"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(balanced, unbalanced));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(balanced, c));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(unbalanced, c));
    manager.addAxiom(onto, df.getOWLAnnotationAssertionAxiom(
        df.getRDFSLabel(), balanced.getIRI(), df.getOWLLiteral("Balanced")));
    manager.addAxiom(onto, df.getOWLAnnotationAssertionAxiom(
        df.getRDFSLabel(), unbalanced.getIRI(), df.getOWLLiteral("Unbalanced")));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);

    assertTrue(markdown.contains("[Balanced](" + NS + "A_(1))"), markdown);
    assertTrue(markdown.contains("[Unbalanced](<" + NS + "B)>)"), markdown);
  }

  /** Manchester syntax breaks some axioms into two lines; the second would leave the tree. */
  @Test
  void markdown_showsEachAxiomOnOneLine() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a,
        df.getOWLObjectAllValuesFrom(p, df.getOWLObjectUnionOf(b, c))));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "A SubClassOf: p only (B or C)", 1);

    String link = "[%1$s](" + NS + "%1$s)";
    assertTrue(markdown.contains("  - " + String.format(link, "A") + " SubClassOf "
        + String.format(link, "p") + " only (" + String.format(link, "B") + " or "
        + String.format(link, "C") + ")\n"), markdown);
  }

  // --- maxExplanations -------------------------------------------------------------------------

  /**
   * C is unsatisfiable for two completely independent reasons. maxExplanations must cap how many
   * of them are computed: one justification is 3 axioms, both together are 6.
   */
  @Test
  void maxExplanations_capsHowManyIndependentJustificationsAreReported() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    OWLClass e = df.getOWLClass(IRI.create(NS + "E"));

    // Reason 1: C is both an A and a B, which are disjoint.
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(c, a));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(c, b));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));
    // Reason 2: independently, C is both a D and an E, which are also disjoint.
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(c, d));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(c, e));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(d, e));

    ExplainOperation.Result one = ExplainOperation.explain(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);
    assertEquals(3, one.axioms.size(),
        "with maxExplanations=1 only a single 3-axiom justification should be reported");

    ExplainOperation.Result two = ExplainOperation.explain(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 2);
    assertEquals(6, two.axioms.size(),
        "with maxExplanations=2 both independent justifications should be reported");
  }

  @Test
  void entailment_withoutAxiomExpression_throwsIllegalArgumentException() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    assertThrows(IllegalArgumentException.class, () -> ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, null, 1));
  }

  @Test
  void entailment_withUnparseableAxiomExpression_throwsIllegalArgumentException() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    assertThrows(IllegalArgumentException.class, () -> ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.ENTAILMENT, "this is not manchester syntax !!!", 1));
  }

  // --- explain(): Result.axioms ------------------------------------------------------------

  @Test
  void explain_axiomsMatchOnlyTheJustificationNotTheWholeOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C")); // C subClassOf A and B, but A/B disjoint
    OWLAxiom disjoint = df.getOWLDisjointClassesAxiom(a, b);
    OWLAxiom cSubA = df.getOWLSubClassOfAxiom(c, a);
    OWLAxiom cSubB = df.getOWLSubClassOfAxiom(c, b);
    manager.addAxiom(onto, disjoint);
    manager.addAxiom(onto, cSubA);
    manager.addAxiom(onto, cSubB);

    // An axiom that is part of the ontology but irrelevant to C's unsatisfiability - the
    // returned axiom set must NOT include this, otherwise it's just dumping the whole ontology.
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    OWLClass e = df.getOWLClass(IRI.create(NS + "E"));
    OWLAxiom unrelated = df.getOWLSubClassOfAxiom(d, e);
    manager.addAxiom(onto, unrelated);

    ExplainOperation.Result result = ExplainOperation.explain(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);

    assertEquals(Set.of(disjoint, cSubA, cSubB), result.axioms);
    assertFalse(result.axioms.contains(unrelated));
  }

  @Test
  void explain_noExplanationsFound_returnsEmptyAxiomSet() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));

    ExplainOperation.Result result = ExplainOperation.explain(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);

    assertEquals("No explanations found.\n", result.markdown);
    assertTrue(result.axioms.isEmpty());
  }

  @Test
  void explain_markdownMatchesExplainAsMarkdown() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLNamedIndividual i = df.getOWLNamedIndividual(IRI.create(NS + "i"));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(a, i));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(b, i));

    ExplainOperation.Result result = ExplainOperation.explain(
        onto, HERMIT, ExplainOperation.Mode.INCONSISTENCY, null, 1);
    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.INCONSISTENCY, null, 1);

    assertEquals(markdown, result.markdown);
    assertFalse(result.axioms.isEmpty());
  }

  // --- entities from imported ontologies ----------------------------------------------------

  @Test
  void entailment_axiomMayNameClassesDeclaredOnlyInAnImport() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology vocab = manager.createOntology(IRI.create(NS + "vocab"));
    OWLOntology data = manager.createOntology(IRI.create(NS + "data"));
    manager.applyChange(new AddImport(data, df.getOWLImportsDeclaration(IRI.create(NS + "vocab"))));

    OWLClass animal = df.getOWLClass(IRI.create(NS + "Animal"));
    OWLClass cat = df.getOWLClass(IRI.create(NS + "Cat"));
    OWLClass kitten = df.getOWLClass(IRI.create(NS + "Kitten"));
    // Animal appears only in vocab, never in the root ontology's own signature.
    manager.addAxiom(vocab, df.getOWLSubClassOfAxiom(cat, animal));
    manager.addAxiom(data, df.getOWLSubClassOfAxiom(kitten, cat));

    ExplainOperation.Result result = ExplainOperation.explain(
        data, HERMIT, ExplainOperation.Mode.ENTAILMENT, "Kitten SubClassOf: Animal", 1);

    assertEquals(java.util.Set.of(
        df.getOWLSubClassOfAxiom(kitten, cat), df.getOWLSubClassOfAxiom(cat, animal)), result.axioms);
  }

  @Test
  void unsatisfiability_onInconsistentOntology_pointsToInconsistencyMode() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLNamedIndividual x = df.getOWLNamedIndividual(IRI.create(NS + "x"));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(a, x));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(b, x));

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> ExplainOperation.explain(onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1));
    assertTrue(e.getMessage().contains("-M inconsistency"), e.getMessage());
  }

  // --- large ontologies -------------------------------------------------------------------------

  /**
   * 300 unsatisfiable classes next to 100,000 class assertions. The explanation generator used
   * to copy the whole ontology once per unsatisfiable class; it now works on one module for all
   * of them, which takes a few seconds.
   */
  @Test
  @Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  void unsatisfiability_manyClassesInLargeOntology_usesOneModule() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));
    for (int k = 0; k < 300; k++) {
      OWLClass x = df.getOWLClass(IRI.create(NS + "X" + k));
      manager.addAxiom(onto, df.getOWLSubClassOfAxiom(x, a));
      manager.addAxiom(onto, df.getOWLSubClassOfAxiom(x, b));
    }
    for (int i = 0; i < 100_000; i++) {
      manager.addAxiom(onto, df.getOWLClassAssertionAxiom(
          c, df.getOWLNamedIndividual(IRI.create(NS + "i" + i))));
    }

    ExplainOperation.Result result = ExplainOperation.explain(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);

    // one "## <entailment> ##" block per unsatisfiable class
    assertEquals(300, result.markdown.lines()
        .filter(l -> l.startsWith("## ") && l.endsWith(" ##")).count());
  }

  @Test
  void moduleExtractorDoesNotLogEveryAxiom() {
    // At INFO the module extractor logs every axiom it examines: gigabytes of stderr for a
    // large ontology, which the cmem plugin captures in memory.
    assertFalse(org.slf4j.LoggerFactory.getLogger(
        "uk.ac.manchester.cs.owlapi.modularity.SyntacticLocalityModuleExtractor").isInfoEnabled());
  }

  @Test
  void entailment_axiomTypeTheReasonerCannotCheck_isRejected() throws Exception {
    // ELK answers "not entailed" for a sub-property axiom it can't check, which would read as
    // "No explanations found".
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLObjectProperty q = df.getOWLObjectProperty(IRI.create(NS + "q"));
    manager.addAxiom(onto, df.getOWLSubObjectPropertyOfAxiom(p, q));

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> ExplainOperation.explainAsMarkdown(onto, new ElkReasonerFactory(),
            ExplainOperation.Mode.ENTAILMENT, "p SubPropertyOf: q", 1));
    assertTrue(e.getMessage().contains("SubObjectPropertyOf"), e.getMessage());
    assertTrue(ExplainOperation.explainAsMarkdown(onto, HERMIT,
        ExplainOperation.Mode.ENTAILMENT, "p SubPropertyOf: q", 1).startsWith("## "));
  }

  @Test
  void inconsistency_ontologyStatingThatOwlThingIsEmpty_isExplainedByThatAxiom()
      throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLAxiom thingIsEmpty = df.getOWLSubClassOfAxiom(df.getOWLThing(), df.getOWLNothing());
    manager.addAxiom(onto, thingIsEmpty);
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(
        df.getOWLClass(IRI.create(NS + "A")), df.getOWLClass(IRI.create(NS + "B"))));

    ExplainOperation.Result result = ExplainOperation.explain(onto,
        ReasonerFactoryHelper.getReasonerFactory("hermit"),
        ExplainOperation.Mode.INCONSISTENCY, null, 1);

    assertEquals(Set.of(thingIsEmpty), result.axioms);
  }
}
