package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.emr.ExpressionMaterializingReasoner;
import com.eccenca.reasoner.orchestrator.emr.ExpressionMaterializingReasonerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;
import uk.ac.manchester.cs.jfact.JFactFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link ReasonerFactoryHelper}, the single source of truth mapping a --reasoner
 * name to a concrete OWLReasonerFactory.
 */
class ReasonerFactoryHelperTest {

  private static final String NS = "http://example.org/test#";

  /**
   * A ⊑ B, B ⊑ C plus A ⊑ ∃p.D - deliberately kept inside OWL 2 EL so that every supported
   * reasoner (including ELK) can handle it, while still entailing something that is not
   * asserted: A ⊑ C.
   */
  private static OWLOntology hierarchyOntology(OWLOntologyManager manager) throws Exception {
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));

    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, c));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(p, d)));
    return onto;
  }

  // --- getReasonerFactory: each documented reasoner name --------------------------------------

  @Test
  void elk_resolvesToElkReasonerFactory() {
    assertInstanceOf(ElkReasonerFactory.class, ReasonerFactoryHelper.getReasonerFactory("elk"));
  }

  @Test
  void hermit_resolvesToHermitsReasonerFactory() {
    assertInstanceOf(ReasonerFactory.class, ReasonerFactoryHelper.getReasonerFactory("hermit"));
  }

  @Test
  void jfact_resolvesToJFactFactory() {
    assertInstanceOf(JFactFactory.class, ReasonerFactoryHelper.getReasonerFactory("jfact"));
  }

  @Test
  void structural_resolvesToStructuralReasonerFactory() {
    assertInstanceOf(StructuralReasonerFactory.class,
        ReasonerFactoryHelper.getReasonerFactory("structural"));
  }

  @Test
  void elkEmr_resolvesToExpressionMaterializingReasonerFactory() {
    assertInstanceOf(ExpressionMaterializingReasonerFactory.class,
        ReasonerFactoryHelper.getReasonerFactory("elk_emr"));
  }

  /**
   * The elk_emr factory should actually produce an ExpressionMaterializingReasoner wrapping
   * ELK underneath - confirmed here by creating a real reasoner and having it both classify a
   * class hierarchy and materialize the existential restriction, rather than just trusting the
   * factory's declared type.
   */
  @Test
  void elkEmr_createsReasonerIsAnExpressionMaterializingReasoner() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = hierarchyOntology(manager);

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));

    OWLReasonerFactory factory = ReasonerFactoryHelper.getReasonerFactory("elk_emr");
    OWLReasoner reasoner = factory.createReasoner(onto);
    try {
      assertInstanceOf(ExpressionMaterializingReasoner.class, reasoner);

      assertTrue(reasoner.getSuperClasses(a, false).containsEntity(c),
          "elk_emr must still classify the plain hierarchy: A subClassOf C is entailed");

      ExpressionMaterializingReasoner emr = (ExpressionMaterializingReasoner) reasoner;
      emr.materializeExpressions();
      assertTrue(emr.getSuperClassExpressions(a, true)
              .contains(df.getOWLObjectSomeValuesFrom(p, d)),
          "the EMR wrapper must surface the anonymous superclass expression p some D for A");
    } finally {
      reasoner.dispose();
    }
  }

  // --- the created reasoners actually reason ---------------------------------------------------

  /**
   * Every supported reasoner name must yield a factory whose reasoner really derives the
   * unasserted entailment A ⊑ C from A ⊑ B and B ⊑ C - and reports B, not C, as the *direct*
   * superclass of A. This is the behaviour ReasonOperation relies on, so it is asserted here
   * per reasoner rather than only for the default one.
   */
  @ParameterizedTest
  @ValueSource(strings = {"elk", "hermit", "jfact", "structural", "elk_emr"})
  void createdReasoner_derivesTheTransitivelyImpliedSuperclass(String name) throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = hierarchyOntology(manager);

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));

    OWLReasoner reasoner = ReasonerFactoryHelper.getReasonerFactory(name).createReasoner(onto);
    try {
      reasoner.precomputeInferences(InferenceType.CLASS_HIERARCHY);

      assertTrue(reasoner.isConsistent(), name + " should find this ontology consistent");
      assertTrue(reasoner.getSuperClasses(a, true).containsEntity(b),
          name + ": B is the direct superclass of A");
      assertFalse(reasoner.getSuperClasses(a, true).containsEntity(c),
          name + ": C is only an indirect superclass of A");
      assertTrue(reasoner.getSuperClasses(a, false).containsEntity(c),
          name + ": A subClassOf C must be derived even though it is not asserted");
    } finally {
      reasoner.dispose();
    }
  }

  // --- case-insensitivity -----------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"ELK", "Elk", "elk"})
  void reasonerNames_areCaseInsensitive(String name) {
    assertInstanceOf(ElkReasonerFactory.class, ReasonerFactoryHelper.getReasonerFactory(name));
  }

  @ParameterizedTest
  @ValueSource(strings = {"ELK_EMR", "Elk_Emr", "elk_emr"})
  void elkEmrName_isCaseInsensitive(String name) {
    assertInstanceOf(ExpressionMaterializingReasonerFactory.class,
        ReasonerFactoryHelper.getReasonerFactory(name));
  }

  // --- errors ---------------------------------------------------------------------------------

  @Test
  void nullReasonerName_throwsIllegalArgumentException() {
    assertThrows(IllegalArgumentException.class,
        () -> ReasonerFactoryHelper.getReasonerFactory(null));
  }

  @Test
  void unknownReasonerName_throwsIllegalArgumentException() {
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
        () -> ReasonerFactoryHelper.getReasonerFactory("not-a-reasoner"));
    assertTrue(ex.getMessage().contains("not-a-reasoner"));
  }

  // --- isEmr() --------------------------------------------------------------------------------

  @Test
  void isEmr_trueOnlyForElkEmr() {
    assertTrue(ReasonerFactoryHelper.isEmr("elk_emr"));
    assertTrue(ReasonerFactoryHelper.isEmr("ELK_EMR"));
    assertFalse(ReasonerFactoryHelper.isEmr("elk"));
    assertFalse(ReasonerFactoryHelper.isEmr("hermit"));
    assertFalse(ReasonerFactoryHelper.isEmr(null));
    assertFalse(ReasonerFactoryHelper.isEmr(""));
  }

  @Test
  void hermit_ontologyStatingThatOwlThingIsEmpty_isInconsistent() throws Exception {
    // HermiT 1.4.5.519 crashed on this (an empty union OWLAPI 5 rejects); the fork doesn't.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(df.getOWLThing(), df.getOWLNothing()));

    OWLReasoner reasoner = ReasonerFactoryHelper.getReasonerFactory("hermit").createReasoner(onto);
    try {
      assertFalse(reasoner.isConsistent());
    } finally {
      reasoner.dispose();
    }
  }

  /**
   * A SubClassOf p some (owl:Nothing or (q some owl:Nothing)), B SubClassOf A and an individual:
   * consistent, only A and B are unsatisfiable. HermiT 1.4.5.519 crashed on the nested union as on
   * an axiom stating that owl:Thing is empty.
   */
  private static OWLOntology nestedUnionSimplifyingToEmpty(OWLOntologyManager manager)
      throws Exception {
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(
        df.getOWLObjectProperty(IRI.create(NS + "p")),
        df.getOWLObjectUnionOf(df.getOWLNothing(), df.getOWLObjectSomeValuesFrom(
            df.getOWLObjectProperty(IRI.create(NS + "q")), df.getOWLNothing())))));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(df.getOWLClass(IRI.create(NS + "B")), a));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(df.getOWLThing(),
        df.getOWLNamedIndividual(IRI.create(NS + "b"))));
    return onto;
  }

  @Test
  void hermit_nestedUnionSimplifyingToEmpty_makesOnlyItsClassesUnsatisfiable() throws Exception {
    OWLOntology onto = nestedUnionSimplifyingToEmpty(OWLManager.createOWLOntologyManager());
    OWLDataFactory df = onto.getOWLOntologyManager().getOWLDataFactory();
    OWLReasoner reasoner = ReasonerFactoryHelper.getReasonerFactory("hermit").createReasoner(onto);
    try {
      assertTrue(reasoner.isConsistent());
      assertFalse(reasoner.isSatisfiable(df.getOWLClass(IRI.create(NS + "A"))));
      assertFalse(reasoner.isSatisfiable(df.getOWLClass(IRI.create(NS + "B"))));
      assertTrue(reasoner.isSatisfiable(df.getOWLThing()));
    } finally {
      reasoner.dispose();
    }
  }

  @Test
  void hermit_nestedUnionAndOwlThingStatedEmpty_isInconsistent() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = nestedUnionSimplifyingToEmpty(manager);
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(df.getOWLThing(), df.getOWLNothing()));

    OWLReasoner reasoner = ReasonerFactoryHelper.getReasonerFactory("hermit").createReasoner(onto);
    try {
      assertFalse(reasoner.isConsistent());
    } finally {
      reasoner.dispose();
    }
  }

  @Test
  void hermit_owlThingEquivalentToOwlNothing_isInconsistent() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto,
        df.getOWLEquivalentClassesAxiom(df.getOWLThing(), df.getOWLNothing()));

    OWLReasoner reasoner = ReasonerFactoryHelper.getReasonerFactory("hermit").createReasoner(onto);
    try {
      assertFalse(reasoner.isConsistent());
    } finally {
      reasoner.dispose();
    }
  }
}
