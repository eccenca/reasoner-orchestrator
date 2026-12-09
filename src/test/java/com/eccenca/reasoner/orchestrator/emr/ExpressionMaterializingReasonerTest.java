package com.eccenca.reasoner.orchestrator.emr;

import org.junit.jupiter.api.Test;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.BufferingMode;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Direct tests for {@link ExpressionMaterializingReasoner}, which is what --reasoner elk_emr
 * wraps around ELK to get EMR (entailment minimization) behaviour. These exercise the class in
 * isolation (not through ReasonOperation), driven by a real ELK reasoner underneath since it's
 * already a project dependency and EL fully supports existential restrictions.
 *
 * See ReasonOperationEmrTest for the full elk_emr pipeline as exercised via ReasonCommand's
 * actual entry point (ReasonOperation.reasonCreateNewOntology).
 */
class ExpressionMaterializingReasonerTest {

  private static final String NS = "http://example.org/test#";

  @Test
  void getSuperClassExpressions_surfacesAMaterializedExistentialRestriction() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLObjectSomeValuesFrom pSomeB = df.getOWLObjectSomeValuesFrom(p, b);
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, pSomeB));

    ExpressionMaterializingReasoner reasoner =
        new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory());
    try {
      reasoner.materializeExpressions();
      Set<OWLClassExpression> superClassExpressions = reasoner.getSuperClassExpressions(a, true);

      assertTrue(superClassExpressions.contains(pSomeB),
          "the directly asserted existential restriction should come back as a superclass expression");
    } finally {
      reasoner.dispose();
    }
  }

  @Test
  void getSuperClassExpressions_indirectlyImpliedRestrictionOnlyAppearsWithDirectFalse() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass mid = df.getOWLClass(IRI.create(NS + "Mid"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLObjectSomeValuesFrom pSomeB = df.getOWLObjectSomeValuesFrom(p, b);

    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(mid, pSomeB));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, mid));

    ExpressionMaterializingReasoner reasoner =
        new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory());
    try {
      reasoner.materializeExpressions();

      Set<OWLClassExpression> direct = reasoner.getSuperClassExpressions(a, true);
      assertFalse(direct.contains(pSomeB),
          "Mid sits directly between A and the restriction, so it is not a *direct* superclass of A");

      Set<OWLClassExpression> indirect = reasoner.getSuperClassExpressions(a, false);
      assertTrue(indirect.contains(pSomeB),
          "the restriction is still entailed transitively for A");
    } finally {
      reasoner.dispose();
    }
  }

  @Test
  void getSuperClassExpressions_withNoRestrictions_containsNothingAnonymous() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));

    ExpressionMaterializingReasoner reasoner =
        new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory());
    try {
      reasoner.materializeExpressions();
      Set<OWLClassExpression> superClassExpressions = reasoner.getSuperClassExpressions(a, true);
      assertTrue(superClassExpressions.stream().noneMatch(OWLClassExpression::isAnonymous),
          "with no existential restrictions in the ontology, nothing anonymous should surface");
    } finally {
      reasoner.dispose();
    }
  }

  // --- side effects on the input ------------------------------------------------------------

  @Test
  void dispose_restoresAnonymousRootAndRemovesHelperOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(); // anonymous, like a header-less N-Triples file
    OWLOntologyID originalId = onto.getOntologyID();
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(
        df.getOWLClass(IRI.create(NS + "A")), df.getOWLClass(IRI.create(NS + "B"))));

    ExpressionMaterializingReasoner reasoner =
        new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory());
    reasoner.materializeExpressions();
    reasoner.dispose();

    assertEquals(originalId, onto.getOntologyID());
    assertEquals(1, manager.getOntologies().size(), "only the input ontology should remain");
  }

  @Test
  void bufferingMode_isPassedToWrappedReasoner() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    for (BufferingMode mode : BufferingMode.values()) {
      ExpressionMaterializingReasoner reasoner =
          new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory(), mode);
      try {
        assertEquals(mode, reasoner.getBufferingMode());
      } finally {
        reasoner.dispose();
      }
    }
  }

  /**
   * An individual whose only direct type in the wrapped reasoner is a helper class ("p some B")
   * gets the named class above the helper as its direct type; a named class above another direct
   * type isn't direct.
   */
  @Test
  void getTypes_directTypesAreNamedClassesAboveHelpers() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    OWLClass e = df.getOWLClass(IRI.create(NS + "E"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    org.semanticweb.owlapi.model.OWLNamedIndividual i = df.getOWLNamedIndividual(IRI.create(NS + "i"));
    org.semanticweb.owlapi.model.OWLNamedIndividual j = df.getOWLNamedIndividual(IRI.create(NS + "j"));
    org.semanticweb.owlapi.model.OWLNamedIndividual k = df.getOWLNamedIndividual(IRI.create(NS + "k"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(df.getOWLObjectSomeValuesFrom(p, b), d));
    manager.addAxiom(onto, df.getOWLObjectPropertyAssertionAxiom(p, i, j));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(b, j));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(e, d));
    manager.addAxiom(onto, df.getOWLObjectPropertyAssertionAxiom(p, k, j));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(e, k));

    ExpressionMaterializingReasoner reasoner =
        new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory());
    try {
      reasoner.materializeExpressions();
      assertEquals(Set.of(d), reasoner.getTypes(i, true).getFlattened());
      assertEquals(Set.of(e), reasoner.getTypes(k, true).getFlattened());
      assertTrue(reasoner.getTypes(k, false).getFlattened().contains(d));
    } finally {
      reasoner.dispose();
    }
  }

  /** A helper class among the direct subclasses stands for the named classes below it. */
  @Test
  void getSubClasses_directSubClassesAreNamedClassesBelowHelpers() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass a1 = df.getOWLClass(IRI.create(NS + "A1"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(df.getOWLObjectSomeValuesFrom(p, b), d));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(p, b)));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a1, a));

    ExpressionMaterializingReasoner reasoner =
        new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory());
    try {
      reasoner.materializeExpressions();
      assertEquals(Set.of(a), reasoner.getSubClasses(d, true).getFlattened());
      assertEquals(Set.of(d), reasoner.getSuperClasses(a, true).getFlattened());
    } finally {
      reasoner.dispose();
    }
  }
}
