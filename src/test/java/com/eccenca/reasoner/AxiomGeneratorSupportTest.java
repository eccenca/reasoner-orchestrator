package com.eccenca.reasoner;

import com.eccenca.reasoner.util.IOHelper;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.parameters.AxiomAnnotations;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.eccenca.reasoner.CliTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which axiom generator produces which inference with which reasoner.
 *
 * Every axiom generator is run with every reasoner over a small example ontology, with the
 * options the cmem plugin uses ("--exclude-tautologies all" is "true" at this level). The result
 * is checked as an ontology, before serialization. The examples follow the ones in the plugin's
 * parameter documentation (written in Manchester syntax), plus a plain sub-property chain that
 * ELK can handle. For each generator the test states which reasoners infer the documented
 * axiom; all other reasoners must not. A reasoner that does not implement a generator's OWLAPI
 * call (ELK for most property generators) produces no result at all: OWLAPI's
 * InferredOntologyGenerator only logs a warning.
 *
 * If a reasoner or OWLAPI upgrade changes what is supported, this test fails and the support
 * table in the plugin documentation needs updating along with it.
 */
class AxiomGeneratorSupportTest {

  private static final String NS = "http://example.org/test#";

  private static final List<String> REASONERS =
      List.of("elk", "elk_emr", "hermit", "jfact", "structural");

  private static final Set<String> ALL = Set.copyOf(REASONERS);
  private static final Set<String> NOT_STRUCTURAL = Set.of("elk", "elk_emr", "hermit", "jfact");
  private static final Set<String> NOT_ELK = Set.of("hermit", "jfact", "structural");
  private static final Set<String> HERMIT_JFACT = Set.of("hermit", "jfact");

  /**
   * One documented example: a name, the generator, the example ontology (Manchester frames),
   * the axiom it documents, the axiom type every generated axiom must have, and the reasoners
   * that infer the documented axiom.
   */
  private record Example(String name, String generator, String frames,
      Function<OWLDataFactory, OWLAxiom> expected, AxiomType<?> type, Set<String> inferredBy) {
    @Override
    public String toString() {
      return name;
    }
  }

  private static OWLClass c(OWLDataFactory df, String name) {
    return df.getOWLClass(IRI.create(NS + name));
  }

  private static OWLObjectProperty op(OWLDataFactory df, String name) {
    return df.getOWLObjectProperty(IRI.create(NS + name));
  }

  private static OWLDataProperty dp(OWLDataFactory df, String name) {
    return df.getOWLDataProperty(IRI.create(NS + name));
  }

  private static OWLNamedIndividual i(OWLDataFactory df, String name) {
    return df.getOWLNamedIndividual(IRI.create(NS + name));
  }

  private static final List<Example> EXAMPLES = List.of(
      new Example("SubClass", "SubClass", """
          Class: Person DisjointUnionOf: Student, Professor
          Class: Student
          Class: Professor
          """,
          df -> df.getOWLSubClassOfAxiom(c(df, "Student"), c(df, "Person")),
          AxiomType.SUBCLASS_OF, NOT_STRUCTURAL),
      new Example("EquivalentClass", "EquivalentClass", """
          Class: Pupil SubClassOf: Learner
          Class: Learner SubClassOf: Pupil
          """,
          df -> df.getOWLEquivalentClassesAxiom(c(df, "Pupil"), c(df, "Learner")),
          AxiomType.EQUIVALENT_CLASSES, ALL),
      new Example("DisjointClasses", "DisjointClasses", """
          Class: Person DisjointUnionOf: Student, Professor
          Class: Student
          Class: Professor
          """,
          df -> df.getOWLDisjointClassesAxiom(c(df, "Student"), c(df, "Professor")),
          AxiomType.DISJOINT_CLASSES, HERMIT_JFACT),
      new Example("DataPropertyCharacteristic", "DataPropertyCharacteristic", """
          DataProperty: identifier Characteristics: Functional
          DataProperty: enrollmentNumber SubPropertyOf: identifier
          """,
          df -> df.getOWLFunctionalDataPropertyAxiom(dp(df, "enrollmentNumber")),
          AxiomType.FUNCTIONAL_DATA_PROPERTY, HERMIT_JFACT),
      new Example("EquivalentDataProperties", "EquivalentDataProperties", """
          DataProperty: identifier SubPropertyOf: enrollmentNumber
          DataProperty: enrollmentNumber SubPropertyOf: identifier
          """,
          df -> df.getOWLEquivalentDataPropertiesAxiom(
              dp(df, "identifier"), dp(df, "enrollmentNumber")),
          AxiomType.EQUIVALENT_DATA_PROPERTIES, NOT_ELK),
      new Example("SubDataProperty", "SubDataProperty", """
          DataProperty: identifier
          DataProperty: studentIdentifier SubPropertyOf: identifier
          DataProperty: enrollmentNumber SubPropertyOf: studentIdentifier
          """,
          df -> df.getOWLSubDataPropertyOfAxiom(dp(df, "enrollmentNumber"), dp(df, "identifier")),
          AxiomType.SUB_DATA_PROPERTY, NOT_ELK),
      new Example("ClassAssertion", "ClassAssertion", """
          ObjectProperty: enrolledIn
          Class: University
          Class: Person
          Class: Student EquivalentTo: Person and enrolledIn some University
          Individual: LeipzigUniversity Types: University
          Individual: John Types: Person Facts: enrolledIn LeipzigUniversity
          """,
          df -> df.getOWLClassAssertionAxiom(c(df, "Student"), i(df, "John")),
          AxiomType.CLASS_ASSERTION, NOT_STRUCTURAL),
      new Example("PropertyAssertion", "PropertyAssertion", """
          ObjectProperty: enrolledIn
          ObjectProperty: offers
          ObjectProperty: enrolled SubPropertyChain: enrolledIn o inverse (offers)
          Individual: KnowledgeRepresentation
          Individual: John Facts: enrolledIn KnowledgeRepresentation
          Individual: LeipzigUniversity Facts: offers KnowledgeRepresentation
          """,
          df -> df.getOWLObjectPropertyAssertionAxiom(
              op(df, "enrolled"), i(df, "John"), i(df, "LeipzigUniversity")),
          AxiomType.OBJECT_PROPERTY_ASSERTION, HERMIT_JFACT),
      new Example("EquivalentObjectProperty", "EquivalentObjectProperty", """
          ObjectProperty: hasAlternativeLecture Characteristics: Symmetric
          ObjectProperty: hasSameTopicAs InverseOf: hasAlternativeLecture
          """,
          // One axiom for the whole equivalence set, which includes the inverses.
          df -> df.getOWLEquivalentObjectPropertiesAxiom(
              op(df, "hasAlternativeLecture"), op(df, "hasSameTopicAs"),
              df.getOWLObjectInverseOf(op(df, "hasAlternativeLecture")),
              df.getOWLObjectInverseOf(op(df, "hasSameTopicAs"))),
          AxiomType.EQUIVALENT_OBJECT_PROPERTIES, NOT_ELK),
      new Example("InverseObjectProperties", "InverseObjectProperties", """
          ObjectProperty: hasAlternativeLecture Characteristics: Symmetric
          """,
          df -> df.getOWLInverseObjectPropertiesAxiom(
              op(df, "hasAlternativeLecture"), op(df, "hasAlternativeLecture")),
          AxiomType.INVERSE_OBJECT_PROPERTIES, NOT_ELK),
      new Example("ObjectPropertyCharacteristic", "ObjectPropertyCharacteristic", """
          ObjectProperty: studentOf Characteristics: Functional
          ObjectProperty: enrolledIn SubPropertyOf: studentOf
          """,
          df -> df.getOWLFunctionalObjectPropertyAxiom(op(df, "enrolledIn")),
          AxiomType.FUNCTIONAL_OBJECT_PROPERTY, HERMIT_JFACT),
      // OWLAPI's own generator never infers transitivity (it only checks simple properties).
      new Example("ObjectPropertyCharacteristic (transitive)", "ObjectPropertyCharacteristic", """
          ObjectProperty: partOf Characteristics: Transitive
          ObjectProperty: componentOf EquivalentTo: partOf
          """,
          df -> df.getOWLTransitiveObjectPropertyAxiom(op(df, "componentOf")),
          AxiomType.TRANSITIVE_OBJECT_PROPERTY, HERMIT_JFACT),
      new Example("SubObjectProperty", "SubObjectProperty", """
          ObjectProperty: memberOf
          ObjectProperty: studentOf SubPropertyOf: memberOf
          ObjectProperty: enrolledIn SubPropertyOf: studentOf
          """,
          df -> df.getOWLSubObjectPropertyOfAxiom(op(df, "enrolledIn"), op(df, "memberOf")),
          AxiomType.SUB_OBJECT_PROPERTY, ALL),
      new Example("SubObjectProperty (inverse)", "SubObjectProperty", """
          ObjectProperty: studentOf
          ObjectProperty: hasStudent
          ObjectProperty: enrolledIn SubPropertyOf: studentOf InverseOf: hasStudent
          """,
          df -> df.getOWLSubObjectPropertyOfAxiom(
              op(df, "hasStudent"), df.getOWLObjectInverseOf(op(df, "studentOf"))),
          AxiomType.SUB_OBJECT_PROPERTY, NOT_ELK),
      new Example("ObjectPropertyRange", "ObjectPropertyRange", """
          Class: Student
          Class: Lecture
          ObjectProperty: enrolledIn
          ObjectProperty: hasStudent Range: Student and enrolledIn some Lecture
          """,
          df -> df.getOWLObjectPropertyRangeAxiom(op(df, "hasStudent"), c(df, "Student")),
          AxiomType.OBJECT_PROPERTY_RANGE, HERMIT_JFACT),
      new Example("ObjectPropertyDomain", "ObjectPropertyDomain", """
          Class: Person
          Class: Professor SubClassOf: Person
          Class: Student SubClassOf: Person
          ObjectProperty: hasRoleIn Domain: Professor or Student
          """,
          df -> df.getOWLObjectPropertyDomainAxiom(op(df, "hasRoleIn"), c(df, "Person")),
          AxiomType.OBJECT_PROPERTY_DOMAIN, HERMIT_JFACT));

  static Stream<Arguments> examplesByReasoner() {
    return EXAMPLES.stream().flatMap(e -> REASONERS.stream().map(r -> Arguments.of(e, r)));
  }

  @TempDir
  Path tmp;

  @ParameterizedTest(name = "{0} with {1}")
  @MethodSource("examplesByReasoner")
  void generatorInfersDocumentedAxiomExactlyWithSupportingReasoners(Example example,
      String reasoner) throws Exception {
    Path inputFile = write(tmp.resolve("in.omn"), "Prefix: : <" + NS + ">\n"
        + "Ontology: <http://example.org/test>\n" + example.frames());

    // The options the cmem plugin passes, followed by its --reduce step.
    OWLOntology input = IOHelper.loadOntology(inputFile.toString());
    OWLReasonerFactory factory = ReasonerFactoryHelper.getReasonerFactory(reasoner);
    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("axiom-generators", example.generator());
    options.put("include-indirect", "true");
    options.put("exclude-duplicate-axioms", "true");
    options.put("exclude-owl-thing", "true");
    options.put("exclude-tautologies", "true");
    options.put("exclude-external-entities", "true");
    OWLOntology result = ReasonOperation.reasonCreateNewOntology(input, factory, options);
    ReduceOperation.reduce(result, factory);

    OWLAxiom expected = example.expected().apply(result.getOWLOntologyManager().getOWLDataFactory());

    boolean inferred = result.containsAxiom(
        expected, Imports.EXCLUDED, AxiomAnnotations.IGNORE_AXIOM_ANNOTATIONS);
    assertEquals(example.inferredBy().contains(reasoner), inferred,
        (inferred ? "unexpectedly inferred " : "did not infer ") + expected + "\noutput: "
            + result.getLogicalAxioms());

    // elk_emr additionally materializes existential restrictions as superclasses
    // (C SubClassOf: R some D), whatever the generator.
    Set<AxiomType<?>> types = result.getLogicalAxioms().stream()
        .filter(ax -> !("elk_emr".equals(reasoner) && ax instanceof OWLSubClassOfAxiom sub
            && sub.getSuperClass().isAnonymous()))
        .map(OWLAxiom::getAxiomType).collect(Collectors.toSet());
    assertTrue(types.isEmpty() || types.equals(Set.of(example.type())),
        "the " + example.generator() + " generator produced other axiom types: " + types);
  }
}
