package com.eccenca.reasoner.orchestrator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.util.InferredAxiomGenerator;
import org.semanticweb.owlapi.util.InferredDisjointClassesAxiomGenerator;
import org.semanticweb.owlapi.util.InferredEquivalentClassAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubClassAxiomGenerator;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link ReasonerHelper#getInferredAxiomGenerators(List, boolean)}, which maps the
 * README's documented axiom-generator names (used via --axiom-generators / -A) onto concrete
 * OWLAPI InferredAxiomGenerator instances.
 *
 * For the generators OWLAPI ships built-in, we assert the concrete type returned. For the
 * hand-rolled "including indirect" and custom range/domain generators (which are private inner
 * classes of ReasonerHelper and so can't be named directly), we assert on getLabel() instead,
 * which is exposed by the public InferredAxiomGenerator contract.
 */
class ReasonerHelperTest {

  // --- default / empty input -----------------------------------------------------------------

  @Test
  void nullList_direct_defaultsToPlainSubclassGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens = ReasonerHelper.getInferredAxiomGenerators(null, true);
    assertEquals(1, gens.size());
    assertInstanceOf(InferredSubClassAxiomGenerator.class, gens.get(0));
  }

  @Test
  void nullList_indirect_defaultsToIncludingIndirectSubclassGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens = ReasonerHelper.getInferredAxiomGenerators(null, false);
    assertEquals(1, gens.size());
    assertEquals("Subclasses (including indirect)", gens.get(0).getLabel());
  }

  @Test
  void emptyList_behavesSameAsNullList() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> direct =
        ReasonerHelper.getInferredAxiomGenerators(Collections.emptyList(), true);
    assertEquals(1, direct.size());
    assertInstanceOf(InferredSubClassAxiomGenerator.class, direct.get(0));
  }

  // --- explicit "subclass" ------------------------------------------------------------------

  @Test
  void emptyStringGenerator_isTreatedLikeSubclass() {
    // The switch has an explicit "" -> subclass case, distinct from the null/empty-LIST default.
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of(""), true);
    assertInstanceOf(InferredSubClassAxiomGenerator.class, gens.get(0));
  }

  // --- case-insensitivity and whitespace -----------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"DISJOINTCLASSES", "DisjointClasses", "disjointclasses"})
  void generatorNames_areCaseInsensitive(String name) {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of(name), true);
    assertInstanceOf(InferredDisjointClassesAxiomGenerator.class, gens.get(0));
  }

  // --- multiple generators in one call -------------------------------------------------------

  @Test
  void multipleGenerators_areResolvedInOrder() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens = ReasonerHelper.getInferredAxiomGenerators(
        Arrays.asList("subclass", "equivalentclass", "disjointclasses"), true);
    assertEquals(3, gens.size());
    assertInstanceOf(InferredSubClassAxiomGenerator.class, gens.get(0));
    assertInstanceOf(InferredEquivalentClassAxiomGenerator.class, gens.get(1));
    assertInstanceOf(InferredDisjointClassesAxiomGenerator.class, gens.get(2));
  }

  // --- unknown generator ----------------------------------------------------------------------

  @Test
  void unknownGeneratorName_throwsIllegalArgumentException() {
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
        () -> ReasonerHelper.getInferredAxiomGenerators(List.of("not-a-real-generator"), true));
    assertTrue(ex.getMessage().contains("not-a-real-generator"),
        "exception message should name the offending generator");
  }

  @Test
  void oneBadNameAmongGoodOnes_stillThrows() {
    assertThrows(IllegalArgumentException.class, () -> ReasonerHelper.getInferredAxiomGenerators(
        Arrays.asList("subclass", "bogus"), true));
  }

  // === the range / domain generators emit only the most specific axioms ========================
  //
  // What each generator infers, for every name and with every reasoner (direct and including
  // indirect), is covered by AxiomGeneratorSupportTest. That test only checks that the expected
  // range or domain is among the results; the custom range/domain generators must emit only the
  // most specific one, which is checked here.

  private static final String NS = "http://example.org/test#";

  /** ELK is an EL reasoner and rejects property-hierarchy/domain/range queries; HermiT answers them. */
  private static final OWLReasonerFactory HERMIT = new org.semanticweb.HermiT.ReasonerFactory();

  /** Resolve one generator by name and run it over the ontology, returning the axioms it emits. */
  private static Set<? extends OWLAxiom> generate(String name, boolean direct, OWLOntology onto,
      OWLReasonerFactory reasonerFactory) {
    InferredAxiomGenerator<? extends OWLAxiom> generator =
        ReasonerHelper.getInferredAxiomGenerators(List.of(name), direct).get(0);
    OWLDataFactory df = onto.getOWLOntologyManager().getOWLDataFactory();
    OWLReasoner reasoner = reasonerFactory.createReasoner(onto);
    try {
      return generator.createAxioms(df, reasoner);
    } finally {
      reasoner.dispose();
    }
  }

  @Test
  void objectpropertyrange_emitsTheMostSpecificInferredRange() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, a));
    manager.addAxiom(onto, df.getOWLObjectPropertyRangeAxiom(p, b));

    Set<? extends OWLAxiom> axioms = generate("objectpropertyrange", true, onto, HERMIT);

    assertTrue(axioms.contains(df.getOWLObjectPropertyRangeAxiom(p, b)),
        "B is p's range");
    assertFalse(axioms.contains(df.getOWLObjectPropertyRangeAxiom(p, a)),
        "A is only a superclass of the range; this generator queries direct ranges only");
  }

  @Test
  void objectpropertydomain_emitsTheMostSpecificInferredDomain() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, a));
    manager.addAxiom(onto, df.getOWLObjectPropertyDomainAxiom(p, b));

    Set<? extends OWLAxiom> axioms = generate("objectpropertydomain", true, onto, HERMIT);

    assertTrue(axioms.contains(df.getOWLObjectPropertyDomainAxiom(p, b)),
        "B is p's domain");
    assertFalse(axioms.contains(df.getOWLObjectPropertyDomainAxiom(p, a)),
        "A is only a superclass of the domain; this generator queries direct domains only");
  }

  // === direct class assertions and inferred transitivity ======================================

  @Test
  void classassertion_direct_emitsEveryClassOfTheDirectNode() throws Exception {
    // A and B are equivalent, so both are direct types of x (as wine's DryWhiteWine and
    // WhiteTableWine); C is only an indirect one.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    OWLNamedIndividual x = df.getOWLNamedIndividual(IRI.create(NS + "x"));
    manager.addAxiom(onto, df.getOWLEquivalentClassesAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, c));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(a, x));

    Set<? extends OWLAxiom> axioms = generate("classassertion", true, onto, HERMIT);

    assertTrue(axioms.contains(df.getOWLClassAssertionAxiom(a, x)));
    assertTrue(axioms.contains(df.getOWLClassAssertionAxiom(b, x)));
    assertFalse(axioms.contains(df.getOWLClassAssertionAxiom(c, x)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"hermit", "jfact"})
  void objectpropertycharacteristic_vacuouslyTransitiveSimpleProperty_isNotMadeTransitive(
      String reasoner) throws Exception {
    // p goes from A to B, which are disjoint: no chain of p exists, so p is transitive. Inferring
    // that would make the functional p non-simple, which OWL 2 DL forbids (pizza's isToppingOf).
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));
    manager.addAxiom(onto, df.getOWLObjectPropertyDomainAxiom(p, a));
    manager.addAxiom(onto, df.getOWLObjectPropertyRangeAxiom(p, b));
    manager.addAxiom(onto, df.getOWLFunctionalObjectPropertyAxiom(p));

    Set<? extends OWLAxiom> axioms = generate("objectpropertycharacteristic", true, onto,
        ReasonerFactoryHelper.getReasonerFactory(reasoner));

    assertTrue(axioms.contains(df.getOWLAsymmetricObjectPropertyAxiom(p)),
        "the other characteristics are still inferred");
    assertFalse(axioms.contains(df.getOWLTransitiveObjectPropertyAxiom(p)));
  }

  // === no wrong or tautological axioms =========================================================

  @Test
  void disjointclasses_structuralReasoner_onlyStatesTheDisjointnessOfTwoClasses()
      throws Exception {
    // The structural reasoner reports a class disjoint with itself; OWLAPI would turn that into
    // DisjointClasses(A, owl:Thing), i.e. "A is empty".
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLDisjointClassesAxiom(a, b));

    Set<? extends OWLAxiom> axioms = generate("disjointclasses", true, onto,
        ReasonerFactoryHelper.getReasonerFactory("structural"));

    assertTrue(axioms.contains(df.getOWLDisjointClassesAxiom(a, b)));
    for (OWLAxiom axiom : axioms) {
      OWLDisjointClassesAxiom disjoint = (OWLDisjointClassesAxiom) axiom;
      assertEquals(2, disjoint.getOperandsAsList().size(), axiom.toString());
      assertFalse(disjoint.containsEntityInSignature(df.getOWLThing()), axiom.toString());
      assertFalse(disjoint.containsEntityInSignature(df.getOWLNothing()), axiom.toString());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"objectpropertydomain", "objectpropertyrange"})
  void domainAndRange_owlThing_isNotEmitted(String generator) throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(
        df.getOWLObjectProperty(IRI.create(NS + "p"))));

    assertEquals(Set.of(), generate(generator, true, onto, HERMIT));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void subproperties_topProperties_areNotEmitted(boolean direct) throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLDataProperty d = df.getOWLDataProperty(IRI.create(NS + "d"));
    OWLDataProperty e = df.getOWLDataProperty(IRI.create(NS + "e"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLObjectProperty q = df.getOWLObjectProperty(IRI.create(NS + "q"));
    manager.addAxiom(onto, df.getOWLSubDataPropertyOfAxiom(d, e));
    manager.addAxiom(onto, df.getOWLSubObjectPropertyOfAxiom(p, q));

    Set<? extends OWLAxiom> dataAxioms = generate("subdataproperty", direct, onto, HERMIT);
    Set<? extends OWLAxiom> objectAxioms = generate("subobjectproperty", direct, onto, HERMIT);

    assertTrue(dataAxioms.contains(df.getOWLSubDataPropertyOfAxiom(d, e)));
    assertTrue(objectAxioms.contains(df.getOWLSubObjectPropertyOfAxiom(p, q)));
    assertFalse(dataAxioms.stream().anyMatch(
        ax -> ax.containsEntityInSignature(df.getOWLTopDataProperty())), dataAxioms.toString());
    assertFalse(objectAxioms.stream().anyMatch(
        ax -> ax.containsEntityInSignature(df.getOWLTopObjectProperty())), objectAxioms.toString());
  }

  // === generators not in OWLAPI ================================================================

  @Test
  void sameindividual_emitsPairsOfDifferentIndividuals() throws Exception {
    // hasEmail is inverse functional: a, b and c, sharing mail m, are the same individual.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLObjectProperty hasEmail = df.getOWLObjectProperty(IRI.create(NS + "hasEmail"));
    manager.addAxiom(onto, df.getOWLInverseFunctionalObjectPropertyAxiom(hasEmail));
    OWLNamedIndividual m = df.getOWLNamedIndividual(IRI.create(NS + "m"));
    OWLNamedIndividual a = df.getOWLNamedIndividual(IRI.create(NS + "a"));
    OWLNamedIndividual b = df.getOWLNamedIndividual(IRI.create(NS + "b"));
    OWLNamedIndividual c = df.getOWLNamedIndividual(IRI.create(NS + "c"));
    for (OWLNamedIndividual x : List.of(a, b, c)) {
      manager.addAxiom(onto, df.getOWLObjectPropertyAssertionAxiom(hasEmail, x, m));
    }

    Set<? extends OWLAxiom> axioms = generate("sameindividual", true, onto, HERMIT);

    assertEquals(Set.of(df.getOWLSameIndividualAxiom(a, b), df.getOWLSameIndividualAxiom(a, c),
        df.getOWLSameIndividualAxiom(b, c)), axioms);
  }

  @Test
  void datapropertydomain_owlThing_isNotEmitted() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(
        df.getOWLDataProperty(IRI.create(NS + "d"))));

    assertEquals(Set.of(), generate("datapropertydomain", true, onto, HERMIT));
  }

  @Test
  void generatorNames_dontDependOnTheDefaultLocale() {
    Locale defaultLocale = Locale.getDefault();
    try {
      // In Turkish, "I" lower-cases to a dotless "ı", so "InverseObjectProperties" would no
      // longer match "inverseobjectproperties".
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));
      assertEquals(2, ReasonerHelper.getInferredAxiomGenerators(
          List.of("InverseObjectProperties", "SameIndividual"), true).size());
    } finally {
      Locale.setDefault(defaultLocale);
    }
  }
}

