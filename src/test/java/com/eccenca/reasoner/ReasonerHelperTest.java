package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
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
  void subdataproperty_resolvesToBuiltinGenerator() {
    List<InferredAxiomGenerator<? extends org.semanticweb.owlapi.model.OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(List.of("subdataproperty"), true);
    assertInstanceOf(InferredSubDataPropertyAxiomGenerator.class, gens.get(0));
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
  void objectpropertycharacteristic_resolvesToBuiltinGenerator() {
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
}
