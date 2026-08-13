package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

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

  @Test
  void parse_entailment() {
    assertEquals(ExplainOperation.Mode.ENTAILMENT, ExplainOperation.Mode.parse("entailment"));
  }

  @Test
  void parse_inconsistency() {
    assertEquals(ExplainOperation.Mode.INCONSISTENCY, ExplainOperation.Mode.parse("inconsistency"));
  }

  @Test
  void parse_unsatisfiability() {
    assertEquals(ExplainOperation.Mode.UNSATISFIABILITY,
        ExplainOperation.Mode.parse("unsatisfiability"));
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
  void unsatisfiability_findsAndExplainsAnUnsatisfiableClass() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C")); // C subClassOf A and B, but A/B disjoint
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(c, a));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(c, b));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.UNSATISFIABILITY, null, 1);

    assertNotEquals("No explanations found.\n", markdown);
    assertTrue(markdown.contains("C"), "the unsatisfiable class should be named in the output");
    assertTrue(markdown.contains("# Axiom Impact"));
    assertTrue(markdown.contains("# Ontologies used"));
  }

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

  @Test
  void inconsistency_findsAndExplainsAnInconsistentOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLNamedIndividual i = df.getOWLNamedIndividual(IRI.create(NS + "i"));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(a, i));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(b, i));

    String markdown = ExplainOperation.explainAsMarkdown(
        onto, HERMIT, ExplainOperation.Mode.INCONSISTENCY, null, 1);

    assertNotEquals("No explanations found.\n", markdown);
    assertTrue(markdown.contains("# Axiom Impact"));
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
}
