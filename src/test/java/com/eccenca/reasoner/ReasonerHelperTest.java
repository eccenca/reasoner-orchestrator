package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.util.InferredAxiomGenerator;
import org.semanticweb.owlapi.util.InferredClassAssertionAxiomGenerator;
import org.semanticweb.owlapi.util.InferredDataPropertyCharacteristicAxiomGenerator;
import org.semanticweb.owlapi.util.InferredDisjointClassesAxiomGenerator;
import org.semanticweb.owlapi.util.InferredEquivalentClassAxiomGenerator;
import org.semanticweb.owlapi.util.InferredEquivalentDataPropertiesAxiomGenerator;
import org.semanticweb.owlapi.util.InferredEquivalentObjectPropertyAxiomGenerator;
import org.semanticweb.owlapi.util.InferredInverseObjectPropertiesAxiomGenerator;
import org.semanticweb.owlapi.util.InferredObjectPropertyCharacteristicAxiomGenerator;
import org.semanticweb.owlapi.util.InferredPropertyAssertionGenerator;
import org.semanticweb.owlapi.util.InferredSubClassAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubDataPropertyAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubObjectPropertyAxiomGenerator;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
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
  void subclass_direct_returnsPlainGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("subclass"), true);
    assertInstanceOf(InferredSubClassAxiomGenerator.class, gens.get(0));
  }

  @Test
  void subclass_indirect_returnsIncludingIndirectGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("subclass"), false);
    assertEquals("Subclasses (including indirect)", gens.get(0).getLabel());
  }

  @Test
  void emptyStringGenerator_isTreatedLikeSubclass() {
    // The switch has an explicit "" -> subclass case, distinct from the null/empty-LIST default.
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of(""), true);
    assertInstanceOf(InferredSubClassAxiomGenerator.class, gens.get(0));
  }

  // --- generators unaffected by the "direct" flag -------------------------------------------

  @Test
  void disjointclasses_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("disjointclasses"), true);
    assertInstanceOf(InferredDisjointClassesAxiomGenerator.class, gens.get(0));
  }

  @Test
  void equivalentclass_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("equivalentclass"), true);
    assertInstanceOf(InferredEquivalentClassAxiomGenerator.class, gens.get(0));
  }

  @Test
  void datapropertycharacteristic_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("datapropertycharacteristic"), true);
    assertInstanceOf(InferredDataPropertyCharacteristicAxiomGenerator.class, gens.get(0));
  }

  @Test
  void equivalentdataproperties_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("equivalentdataproperties"), true);
    assertInstanceOf(InferredEquivalentDataPropertiesAxiomGenerator.class, gens.get(0));
  }


  @Test
  void propertyassertion_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("propertyassertion"), true);
    assertInstanceOf(InferredPropertyAssertionGenerator.class, gens.get(0));
  }

  @Test
  void equivalentobjectproperty_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("equivalentobjectproperty"), true);
    assertInstanceOf(InferredEquivalentObjectPropertyAxiomGenerator.class, gens.get(0));
  }

  @Test
  void inverseobjectproperties_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("inverseobjectproperties"), true);
    assertInstanceOf(InferredInverseObjectPropertiesAxiomGenerator.class, gens.get(0));
  }

  @Test
  void objectpropertycharacteristic_isSubtypeOfBuiltinGenerator() {
    // A private subclass that also infers transitivity; see ReasonerHelper.
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("objectpropertycharacteristic"), true);
    assertInstanceOf(InferredObjectPropertyCharacteristicAxiomGenerator.class, gens.get(0));
  }

  // --- generators affected by the "direct" flag ---------------------------------------------

  @Test
  void classassertion_direct_isSubtypeOfBuiltinGenerator() {
    // The direct variant is a private subclass overriding addAxioms; OWLAPI's own type is the
    // most specific thing we can assert on from outside the package.
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("classassertion"), true);
    assertInstanceOf(InferredClassAssertionAxiomGenerator.class, gens.get(0));
  }

  @Test
  void classassertion_indirect_isExactlyTheBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("classassertion"), false);
    assertEquals(InferredClassAssertionAxiomGenerator.class, gens.get(0).getClass());
  }

  @Test
  void subobjectproperty_direct_returnsBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("subobjectproperty"), true);
    assertInstanceOf(InferredSubObjectPropertyAxiomGenerator.class, gens.get(0));
  }

  @Test
  void subdataproperty_direct_returnsBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("subdataproperty"), true);
    assertInstanceOf(InferredSubDataPropertyAxiomGenerator.class, gens.get(0));
  }

  @Test
  void subdataproperty_indirect_returnsIncludingIndirectGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("subdataproperty"), false);
    assertEquals("Sub data properties (including indirect)", gens.get(0).getLabel());
  }

  @Test
  void subobjectproperty_indirect_returnsIncludingIndirectGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("subobjectproperty"), false);
    assertEquals("Sub object properties (including indirect)", gens.get(0).getLabel());
  }

  // --- custom generators with no OWLAPI built-in equivalent ----------------------------------

  @Test
  void objectpropertyrange_customGeneratorHasExpectedLabel() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("objectpropertyrange"), true);
    assertEquals("Object property ranges", gens.get(0).getLabel());
  }

  @Test
  void objectpropertydomain_customGeneratorHasExpectedLabel() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("objectpropertydomain"), true);
    assertEquals("Object property domains", gens.get(0).getLabel());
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

  // === the generators actually produce the inferences they promise =============================
  //
  // Everything above only checks the *mapping* from a name to a generator instance. That cannot
  // catch a generator that resolves to the right type but computes the wrong axioms - which is a
  // live risk here, because the direct/indirect variants and the range/domain generators are
  // hand-rolled subclasses (see the NOTEs in ReasonerHelper). The tests below therefore run each
  // hand-rolled generator against a real reasoner and assert on the axioms it emits.

  private static final String NS = "http://example.org/test#";

  private static final OWLReasonerFactory ELK = new ElkReasonerFactory();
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

  // --- subclass: direct vs including-indirect --------------------------------------------------

  @Test
  void subclass_direct_emitsOnlyTheDirectEdges() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, c));

    Set<? extends OWLAxiom> axioms = generate("subclass", true, onto, ELK);

    assertTrue(axioms.contains(df.getOWLSubClassOfAxiom(a, b)));
    assertTrue(axioms.contains(df.getOWLSubClassOfAxiom(b, c)));
    assertFalse(axioms.contains(df.getOWLSubClassOfAxiom(a, c)),
        "A subClassOf C is only indirect, so the direct-only generator must not emit it");
  }

  @Test
  void subclass_includingIndirect_emitsTheTransitiveEdgeToo() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(b, c));

    Set<? extends OWLAxiom> axioms = generate("subclass", false, onto, ELK);

    assertTrue(axioms.contains(df.getOWLSubClassOfAxiom(a, b)));
    assertTrue(axioms.contains(df.getOWLSubClassOfAxiom(a, c)),
        "the including-indirect generator must surface the transitively implied A subClassOf C");
    assertFalse(axioms.contains(df.getOWLSubClassOfAxiom(a, a)),
        "a class is never emitted as its own superclass");
  }

  // --- classassertion: direct vs indirect -----------------------------------------------------

  /**
   * Regression test for the NOTE in {@code ReasonerHelper.InferredClassAssertionAxiomGeneratorDirect}:
   * if that override's signature ever stops matching OWLAPI5's (e.g. the OWLDataFactory parameter
   * is dropped) it silently becomes a no-op override and the generator falls back to emitting
   * indirect types as well. assertInstanceOf cannot see that - only the emitted axioms can.
   */
  @Test
  void classassertion_direct_emitsOnlyTheMostSpecificType() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLNamedIndividual i = df.getOWLNamedIndividual(IRI.create(NS + "i"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(a, i));

    Set<? extends OWLAxiom> axioms = generate("classassertion", true, onto, ELK);

    assertTrue(axioms.contains(df.getOWLClassAssertionAxiom(a, i)), "A is i's direct type");
    assertFalse(axioms.contains(df.getOWLClassAssertionAxiom(b, i)),
        "B is only an indirect type of i and must not be emitted in direct mode");
  }

  @Test
  void classassertion_indirect_emitsTheInheritedTypeAsWell() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLNamedIndividual i = df.getOWLNamedIndividual(IRI.create(NS + "i"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(onto, df.getOWLClassAssertionAxiom(a, i));

    Set<? extends OWLAxiom> axioms = generate("classassertion", false, onto, ELK);

    assertTrue(axioms.contains(df.getOWLClassAssertionAxiom(a, i)));
    assertTrue(axioms.contains(df.getOWLClassAssertionAxiom(b, i)),
        "i is an A, and every A is a B - the indirect generator must say so");
  }

  // --- subobjectproperty: direct vs including-indirect -----------------------------------------

  @Test
  void subdataproperty_includingIndirect_emitsTheTransitivePropertyEdge() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLDataProperty p = df.getOWLDataProperty(IRI.create(NS + "p"));
    OWLDataProperty q = df.getOWLDataProperty(IRI.create(NS + "q"));
    OWLDataProperty r = df.getOWLDataProperty(IRI.create(NS + "r"));
    manager.addAxiom(onto, df.getOWLSubDataPropertyOfAxiom(p, q));
    manager.addAxiom(onto, df.getOWLSubDataPropertyOfAxiom(q, r));

    Set<? extends OWLAxiom> direct = generate("subdataproperty", true, onto, HERMIT);
    assertFalse(direct.contains(df.getOWLSubDataPropertyOfAxiom(p, r)));
    Set<? extends OWLAxiom> indirect = generate("subdataproperty", false, onto, HERMIT);
    assertTrue(indirect.contains(df.getOWLSubDataPropertyOfAxiom(p, r)),
        "p subPropertyOf r is implied via q and must be surfaced when indirect edges are wanted");
  }

  @Test
  void subobjectproperty_includingIndirect_emitsTheTransitivePropertyEdge() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLObjectProperty q = df.getOWLObjectProperty(IRI.create(NS + "q"));
    OWLObjectProperty r = df.getOWLObjectProperty(IRI.create(NS + "r"));
    manager.addAxiom(onto, df.getOWLSubObjectPropertyOfAxiom(p, q));
    manager.addAxiom(onto, df.getOWLSubObjectPropertyOfAxiom(q, r));

    Set<? extends OWLAxiom> indirect = generate("subobjectproperty", false, onto, HERMIT);
    assertTrue(indirect.contains(df.getOWLSubObjectPropertyOfAxiom(p, r)),
        "p subPropertyOf r is implied via q and must be surfaced when indirect edges are wanted");

    Set<? extends OWLAxiom> direct = generate("subobjectproperty", true, onto, HERMIT);
    assertFalse(direct.contains(df.getOWLSubObjectPropertyOfAxiom(p, r)),
        "q sits between p and r, so p subPropertyOf r is not a direct edge");
  }

  // --- the custom range / domain generators ----------------------------------------------------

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
}
