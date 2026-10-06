package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link ReduceOperation#reduce}, driven against a real ELK reasoner
 * over small in-memory ontologies. ReduceOperation mutates its ontology argument in place, so
 * each test builds its own fresh ontology.
 */
class ReduceOperationTest {

  private static final String NS = "http://example.org/test#";

  private static final OWLReasonerFactory REASONER_FACTORY = new ElkReasonerFactory();

  private static OWLClass cls(OWLDataFactory df, String name) {
    return df.getOWLClass(IRI.create(NS + name));
  }

  @Test
  void removesTheRedundantEdgeInATransitiveChain() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, c));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, c)); // redundant: implied via A->B->C

    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(a, b)), "direct edge A->B kept");
    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(b, c)), "direct edge B->C kept");
    assertFalse(onto.containsAxiom(df.getOWLSubClassOfAxiom(a, c)),
        "redundant edge A->C removed");
  }

  @Test
  void keepsNonRedundantEdgesInADiamond() throws Exception {
    // A -> B -> D and A -> C -> D: neither A->B nor A->C is redundant (each is the only path
    // through its branch), and B->D / C->D are each the only asserted edge to D on their side.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    OWLClass d = cls(df, "D");
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, c));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, d));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(c, d));

    long before = onto.getAxiomCount();
    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertEquals(before, onto.getAxiomCount(), "no edge in a diamond (no A->D shortcut) is redundant");
  }

  @Test
  void doesNotTouchAxiomsWithAnonymousSuperClassExpressions() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLClassExpression someC = df.getOWLObjectSomeValuesFrom(p, c);

    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, someC)); // anonymous superclass expression

    long before = onto.getAxiomCount();
    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertEquals(before, onto.getAxiomCount(),
        "axioms with an anonymous (non-named-class) superclass are left alone");
    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(a, someC)));
  }

  @Test
  void doesNotTouchAnExplicitlyAssertedOwlThingEdge() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLThing()));

    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(a, df.getOWLThing())),
        "owl:Thing superclass edges are explicitly skipped, never candidates for removal");
  }

  @Test
  void ontologyWithNoRedundancy_isUnchanged() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));

    long before = onto.getAxiomCount();
    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertEquals(before, onto.getAxiomCount());
    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(a, b)));
  }

  @Test
  void keepsSubClassOfEdgesBetweenEquivalentClasses() throws Exception {
    // A ⊑ B and B ⊑ A make A and B equivalent; neither is the other's direct superclass, but
    // removing the edges would lose the equivalence.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, a));

    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(a, b)));
    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(b, a)));
  }
}
