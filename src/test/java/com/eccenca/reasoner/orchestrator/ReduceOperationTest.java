package com.eccenca.reasoner.orchestrator;

import org.junit.jupiter.api.Test;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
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
  void keepsANonRedundantAnonymousSuperClass() throws Exception {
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

    assertEquals(before, onto.getAxiomCount(), "A ⊑ B does not imply A ⊑ p some C");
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

  // --- what the reasoner is run on ------------------------------------------------------------

  /** Counts the reasoners created, delegating to ELK. */
  private static final class CountingFactory extends ElkReasonerFactory {
    int created = 0;

    @Override
    public org.semanticweb.elk.owlapi.ElkReasoner createReasoner(OWLOntology ontology) {
      created++;
      return super.createReasoner(ontology);
    }
  }

  @Test
  void withoutSubClassAxiomsBetweenNamedClasses_noReasonerIsCreated() throws Exception {
    // Like a reason output with only class and property assertions.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(
        cls(df, "A"), df.getOWLNamedIndividual(IRI.create(NS + "x"))));
    int before = onto.getAxiomCount();

    CountingFactory factory = new CountingFactory();
    ReduceOperation.reduce(onto, factory);

    assertEquals(0, factory.created);
    assertEquals(before, onto.getAxiomCount());
  }

  @Test
  void hierarchyOntology_leavesOutAssertions() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLSubClassOfAxiom aSubB = df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B"));
    manager.addAxiom(onto, aSubB);
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(
        cls(df, "A"), df.getOWLNamedIndividual(IRI.create(NS + "x"))));

    OWLOntology hierarchy = ReduceOperation.hierarchyOntology(onto, onto);

    assertEquals(java.util.Set.of(aSubB), hierarchy.getAxioms());
  }

  @Test
  void hierarchyOntology_withNominals_isTheWholeOntology() throws Exception {
    // C EquivalentTo: {a} plus "a Type: D" entails C SubClassOf D: here the assertion matters.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLNamedIndividual a = df.getOWLNamedIndividual(IRI.create(NS + "a"));
    manager.addAxiom(onto, df.getOWLEquivalentClassesAxiom(cls(df, "C"), df.getOWLObjectOneOf(a)));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(cls(df, "D"), a));

    assertSame(onto, ReduceOperation.hierarchyOntology(onto, onto));
  }

  @Test
  void hierarchyOntology_withNominalsInTheInput_hasTheInputsAssertions() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    OWLNamedIndividual a = df.getOWLNamedIndividual(IRI.create(NS + "a"));
    OWLAxiom cIsA = df.getOWLEquivalentClassesAxiom(cls(df, "C"), df.getOWLObjectOneOf(a));
    OWLAxiom aIsD = df.getOWLClassAssertionAxiom(cls(df, "D"), a);
    manager.addAxiom(input, cIsA);
    manager.addAxiom(input, aIsD);
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    OWLAxiom cSubD = df.getOWLSubClassOfAxiom(cls(df, "C"), cls(df, "D"));
    manager.addAxiom(output, cSubD);

    assertEquals(java.util.Set.of(cIsA, aIsD, cSubD),
        ReduceOperation.hierarchyOntology(output, input).getAxioms());
  }

  // --- a reason output, reduced against the input it was inferred from ----------------------

  @Test
  void inferredEdge_impliedByTheInputsAssertedEdges_isRemoved() throws Exception {
    // As ROBOT's reason, reduce, unmerge: the output only has the inferred A->C, which is
    // redundant given the input's A->B->C.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "B"), cls(df, "C")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "C")));

    ReduceOperation.reduce(output, input, REASONER_FACTORY);

    assertEquals(0, output.getAxiomCount());
    assertEquals(2, input.getAxiomCount(), "the input is not modified");
  }

  @Test
  void inferredDirectEdges_areKept() throws Exception {
    // A EquivalentTo B and C: A->B and A->C are inferred, and both are direct.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLEquivalentClassesAxiom(cls(df, "A"),
        df.getOWLObjectIntersectionOf(cls(df, "B"), cls(df, "C"))));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "C")));

    ReduceOperation.reduce(output, input, REASONER_FACTORY);

    assertEquals(2, output.getAxiomCount());
  }

  @Test
  void withTheReasonerThatClassifiedTheInput_noReasonerIsCreated() throws Exception {
    // The reason command's reduce step: the reasoner of the reasoning step has the hierarchy.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "B"), cls(df, "C")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "C")));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    OWLReasoner classified = REASONER_FACTORY.createReasoner(input);
    classified.precomputeInferences(InferenceType.CLASS_HIERARCHY);
    CountingFactory factory = new CountingFactory();

    ReduceOperation.reduce(output, input, factory, classified);

    assertEquals(0, factory.created);
    assertEquals(Set.of(df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B"))),
        output.axioms().collect(Collectors.toSet()));
    assertTrue(classified.getSuperClasses(cls(df, "A"), false).containsEntity(cls(df, "C")),
        "the classified reasoner is not disposed");
    classified.dispose();
  }

  @Test
  void withTheReasonerThatClassifiedTheInput_anonymousSuperClassesGetAReasonerOfTheirOwn()
      throws Exception {
    // They need named stand-ins, which the classified reasoner doesn't know.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "C"), cls(df, "B")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "C")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));
    OWLReasoner classified = REASONER_FACTORY.createReasoner(input);
    classified.precomputeInferences(InferenceType.CLASS_HIERARCHY);
    CountingFactory factory = new CountingFactory();

    ReduceOperation.reduce(output, input, factory, classified);

    assertEquals(1, factory.created);
    assertEquals(0, output.getAxiomCount());
    classified.dispose();
  }

  @Test
  void hierarchyOntology_ofAReasonOutput_hasOnlyItsClassAxioms() throws Exception {
    // An inferred property characteristic could combine with the input into something a
    // reasoner rejects; the class axioms are what is reduced.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    OWLAxiom aSubB = df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B"));
    manager.addAxiom(input, aSubB);
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    OWLAxiom aSubC = df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "C"));
    manager.addAxiom(output, aSubC);
    manager.addAxiom(output, df.getOWLTransitiveObjectPropertyAxiom(
        df.getOWLObjectProperty(IRI.create(NS + "p"))));

    assertEquals(java.util.Set.of(aSubB, aSubC),
        ReduceOperation.hierarchyOntology(output, input).getAxioms());
  }

  // --- the structural reasoner considers every told superclass direct ------------------------

  private static final OWLReasonerFactory STRUCTURAL = new StructuralReasonerFactory();

  @Test
  void structuralReasoner_removesTheRedundantEdgeInATransitiveChain() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "B"), cls(df, "C")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "C")));

    ReduceOperation.reduce(onto, STRUCTURAL);

    assertEquals(java.util.Set.of(
            df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")),
            df.getOWLSubClassOfAxiom(cls(df, "B"), cls(df, "C"))),
        onto.getAxioms());
  }

  @Test
  void structuralReasoner_inferredEdgeImpliedByTheInput_isRemoved() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "B"), cls(df, "C")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "C")));

    ReduceOperation.reduce(output, input, STRUCTURAL);

    assertEquals(0, output.getAxiomCount());
  }

  @Test
  void structuralReasoner_keepsNonRedundantEdgesAndEquivalences() throws Exception {
    // A -> B -> D and A -> C -> D: neither A->B nor A->C is redundant; E ⊑ F ⊑ E is an
    // equivalence, whose edges are kept.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "C")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "B"), cls(df, "D")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "C"), cls(df, "D")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "E"), cls(df, "F")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "F"), cls(df, "E")));
    int before = onto.getAxiomCount();

    ReduceOperation.reduce(onto, STRUCTURAL);

    assertEquals(before, onto.getAxiomCount());
  }

  // --- anonymous superclasses (e.g. the existential restrictions elk_emr infers) ---------------

  private static OWLClassExpression some(OWLDataFactory df, String property, String filler) {
    return df.getOWLObjectSomeValuesFrom(
        df.getOWLObjectProperty(IRI.create(NS + property)), cls(df, filler));
  }

  @Test
  void anonymousSuperClass_impliedByAMoreSpecificRestriction_isRemoved() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "C"), cls(df, "B")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "C")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));

    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "C"))));
    assertFalse(onto.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B"))),
        "p some C implies p some B");
  }

  @Test
  void anonymousSuperClass_impliedThroughANamedSuperClass_isRemoved() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "D")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "D"), some(df, "p", "B")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));

    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertEquals(2, onto.getAxiomCount());
    assertFalse(onto.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B"))));
  }

  @Test
  void inferredAnonymousSuperClass_impliedByARestrictionTheInputAsserts_isRemoved()
      throws Exception {
    // As ROBOT's reason, reduce, unmerge: the input asserts A ⊑ p some C and C ⊑ B, so the
    // inferred A ⊑ p some B is redundant.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "C"), cls(df, "B")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "C")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));

    ReduceOperation.reduce(output, input, REASONER_FACTORY);

    assertEquals(0, output.getAxiomCount());
    assertEquals(2, input.getAxiomCount(), "the input is not modified");
  }

  @Test
  void anonymousSuperClass_equivalentToANamedSuperClass_isRemoved() throws Exception {
    // D EquivalentTo p some B: A ⊑ p some B says the same as A ⊑ D.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLEquivalentClassesAxiom(cls(df, "D"), some(df, "p", "B")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "D")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));

    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertTrue(onto.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "D"))));
    assertFalse(onto.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B"))));
  }

  @Test
  void anonymousSuperClass_equivalentToANamedClassThatIsNotAsserted_isKept() throws Exception {
    // D EquivalentTo p some B, but A ⊑ D is not stated: A ⊑ p some B is the only statement.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLEquivalentClassesAxiom(cls(df, "D"), some(df, "p", "B")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));

    ReduceOperation.reduce(output, input, REASONER_FACTORY);

    assertEquals(1, output.getAxiomCount());
  }

  @Test
  void anonymousSuperClass_equivalentToTheSubClass_isKept() throws Exception {
    // A EquivalentTo p some B: removing A ⊑ p some B would lose half of the equivalence.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(some(df, "p", "B"), cls(df, "A")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    manager.addAxiom(output, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));

    ReduceOperation.reduce(output, input, REASONER_FACTORY);

    assertEquals(1, output.getAxiomCount());
  }

  @Test
  void namedClassesForAnonymousSuperClasses_doNotEndUpInTheOntology() throws Exception {
    // With a nominal the reasoner works on the whole ontology; the class standing for p some B
    // must still not be added to it.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLEquivalentClassesAxiom(cls(df, "E"),
        df.getOWLObjectOneOf(df.getOWLNamedIndividual(IRI.create(NS + "e")))));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), some(df, "p", "B")));
    java.util.Set<OWLAxiom> before = onto.getAxioms();

    ReduceOperation.reduce(onto, REASONER_FACTORY);

    assertEquals(before, onto.getAxioms());
  }

  @Test
  void namedSuperClass_isNotRedundantThroughAnAnonymousOne() throws Exception {
    // As in pizza: the input's American ⊑ hasTopping some Mozzarella implies American ⊑
    // CheeseyPizza (hasTopping's domain is Pizza). That inferred classification is kept; the
    // inferred American ⊑ hasTopping some Cheese is redundant next to the input's restriction.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLObjectProperty hasTopping = df.getOWLObjectProperty(IRI.create(NS + "hasTopping"));
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLObjectPropertyDomainAxiom(hasTopping, cls(df, "Pizza")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "Mozzarella"), cls(df, "Cheese")));
    manager.addAxiom(input, df.getOWLEquivalentClassesAxiom(cls(df, "CheeseyPizza"),
        df.getOWLObjectIntersectionOf(cls(df, "Pizza"), some(df, "hasTopping", "Cheese"))));
    manager.addAxiom(input,
        df.getOWLSubClassOfAxiom(cls(df, "American"), some(df, "hasTopping", "Mozzarella")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    OWLAxiom cheesey = df.getOWLSubClassOfAxiom(cls(df, "American"), cls(df, "CheeseyPizza"));
    manager.addAxiom(output, cheesey);
    manager.addAxiom(output,
        df.getOWLSubClassOfAxiom(cls(df, "American"), some(df, "hasTopping", "Cheese")));

    ReduceOperation.reduce(output, input, REASONER_FACTORY);

    assertEquals(java.util.Set.of(cheesey), output.getAxioms());
  }

  @Test
  void equivalentRestrictions_onlyTheMostSpecificFillerIsKept() throws Exception {
    // With hasTopping's range Topping (Topping ⊑ Food), hasTopping some Food and hasTopping some
    // Topping are equivalent; the latter is the more informative one.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLObjectProperty hasTopping = df.getOWLObjectProperty(IRI.create(NS + "hasTopping"));
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLObjectPropertyRangeAxiom(hasTopping, cls(df, "Topping")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "Topping"), cls(df, "Food")));
    OWLOntology output = manager.createOntology(IRI.create(NS + "output"));
    OWLAxiom specific =
        df.getOWLSubClassOfAxiom(cls(df, "Meaty"), some(df, "hasTopping", "Topping"));
    manager.addAxiom(output, specific);
    manager.addAxiom(output,
        df.getOWLSubClassOfAxiom(cls(df, "Meaty"), some(df, "hasTopping", "Food")));

    ReduceOperation.reduce(output, input, REASONER_FACTORY);

    assertEquals(java.util.Set.of(specific), output.getAxioms());
  }

  @Test
  void anonymousSuperClass_isOnlyRedundantThroughAnAssertedSuperClass() throws Exception {
    // cat_owner ⊑ cat_liker ⊑ likes some cat is only inferred (from the definitions and
    // has_pet ⊑ likes). Without that edge in the output (no SubClass generator), the restriction
    // is the only place stating it, so it is kept; with the edge, it is redundant.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "input"));
    manager.addAxiom(input, df.getOWLSubObjectPropertyOfAxiom(
        df.getOWLObjectProperty(IRI.create(NS + "has_pet")),
        df.getOWLObjectProperty(IRI.create(NS + "likes"))));
    manager.addAxiom(input, df.getOWLEquivalentClassesAxiom(cls(df, "cat_liker"),
        df.getOWLObjectIntersectionOf(cls(df, "person"), some(df, "likes", "cat"))));
    manager.addAxiom(input, df.getOWLEquivalentClassesAxiom(cls(df, "cat_owner"),
        df.getOWLObjectIntersectionOf(cls(df, "person"), some(df, "has_pet", "cat"))));
    OWLAxiom restriction =
        df.getOWLSubClassOfAxiom(cls(df, "cat_owner"), some(df, "likes", "cat"));
    OWLAxiom catLiker = df.getOWLSubClassOfAxiom(cls(df, "cat_owner"), cls(df, "cat_liker"));

    OWLOntology withoutEdge = manager.createOntology(IRI.create(NS + "without"));
    manager.addAxiom(withoutEdge, restriction);
    ReduceOperation.reduce(withoutEdge, input, REASONER_FACTORY);
    assertEquals(java.util.Set.of(restriction), withoutEdge.getAxioms());

    OWLOntology withEdge = manager.createOntology(IRI.create(NS + "with"));
    manager.addAxiom(withEdge, restriction);
    manager.addAxiom(withEdge, catLiker);
    ReduceOperation.reduce(withEdge, input, REASONER_FACTORY);
    assertEquals(java.util.Set.of(catLiker), withEdge.getAxioms());
  }
}
