package com.eccenca.reasoner.emr;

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
  void getSuperClassesOver_returnsTheNamedFillerForTheGivenProperty() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(p, b)));

    ExpressionMaterializingReasoner reasoner =
        new ExpressionMaterializingReasoner(onto, new ElkReasonerFactory());
    try {
      Set<OWLClass> fillers = reasoner.getSuperClassesOver(a, p, true);
      assertTrue(fillers.contains(b));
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
}
