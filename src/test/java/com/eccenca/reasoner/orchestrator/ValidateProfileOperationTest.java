package com.eccenca.reasoner.orchestrator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.io.StringDocumentSource;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.profiles.OWLProfileReport;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link ValidateProfileOperation}. No reasoner is involved here (OWLAPI's profile
 * checkers are purely structural), so these run against small in-memory ontologies with no
 * external dependencies beyond OWLAPI itself.
 */
class ValidateProfileOperationTest {

  private static final String NS = "http://example.org/test#";

  private static OWLOntology emptyOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    return manager.createOntology(IRI.create(NS + "onto"));
  }

  /**
   * (A ⊓ B) ⊑ C. EL allows an intersection anywhere, while QL's subclass position admits only a
   * named class or ∃p.owl:Thing - so this ontology tells the EL checker apart from the QL one.
   * (Note it does <em>not</em> separate EL from RL, which permits intersections in the subclass
   * position too; the EL/QL pair below is what pins the mapping down.)
   */
  private static OWLOntology elButNotQlOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(a));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(b));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(c));
    manager.addAxiom(onto,
        df.getOWLSubClassOfAxiom(df.getOWLObjectIntersectionOf(a, b), c));
    return onto;
  }

  /**
   * p ⊑ q⁻. Inverse properties are available in QL (and RL) but have no place in EL, so this is
   * the mirror image of {@link #elButNotQlOntology()}.
   */
  private static OWLOntology qlButNotElOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLObjectProperty q = df.getOWLObjectProperty(IRI.create(NS + "q"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(p));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(q));
    manager.addAxiom(onto, df.getOWLSubObjectPropertyOfAxiom(p, df.getOWLObjectInverseOf(q)));
    return onto;
  }

  // --- validProfiles() -------------------------------------------------------------------

  @Test
  void emptyOntology_isValidInEveryProfile_inReportOrder() throws Exception {
    List<String> valid = ValidateProfileOperation.validProfiles(emptyOntology());
    assertEquals(Arrays.asList("Full", "DL", "EL", "QL", "RL"), valid);
  }

  @Test
  void plainClassHierarchy_isValidInEveryProfile() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(a));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(b));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, b));

    List<String> valid = ValidateProfileOperation.validProfiles(onto);
    assertEquals(Arrays.asList("Full", "DL", "EL", "QL", "RL"), valid);
  }

  /**
   * A transitive property used inside a cardinality restriction is the textbook example of an
   * ontology that is valid OWL 2 Full but not OWL 2 DL (property-hierarchy "simplicity" is a
   * structural DL-only restriction) - and since every other profile is a sub-language of DL,
   * it can't be in EL, QL, or RL either.
   */
  @Test
  void transitivePropertyInCardinalityRestriction_isFullOnly() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(a));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(p));
    manager.addAxiom(onto, df.getOWLTransitiveObjectPropertyAxiom(p));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLObjectMinCardinality(2, p)));

    List<String> valid = ValidateProfileOperation.validProfiles(onto);
    assertEquals(List.of("Full"), valid);
  }

  // --- check() ------------------------------------------------------------------------------

  @Test
  void check_onValidOntology_reportsInProfile() throws Exception {
    // Deliberately non-empty: an empty ontology is in every profile, so it could not tell a
    // working checker apart from one that ignores the ontology altogether.
    OWLProfileReport report = ValidateProfileOperation.check(elButNotQlOntology(), "EL");
    assertTrue(report.isInProfile());
    assertTrue(report.getViolations().isEmpty());
  }

  /**
   * The profile name must resolve to the matching checker, not merely to *some* checker. Two
   * ontologies that sit on opposite sides of the EL/QL divide pin that mapping down: swapping
   * the entries in ValidateProfileOperation's PROFILES map would fail this test.
   */
  @Test
  void check_resolvesEachNameToItsOwnChecker() throws Exception {
    OWLOntology elOnly = elButNotQlOntology();
    assertTrue(ValidateProfileOperation.check(elOnly, "EL").isInProfile(),
        "(A and B) subClassOf C is valid OWL 2 EL");
    assertFalse(ValidateProfileOperation.check(elOnly, "QL").isInProfile(),
        "an intersection is not allowed in a QL subclass position");

    OWLOntology qlOnly = qlButNotElOntology();
    assertTrue(ValidateProfileOperation.check(qlOnly, "QL").isInProfile(),
        "p subPropertyOf inverse(q) is valid OWL 2 QL");
    assertFalse(ValidateProfileOperation.check(qlOnly, "EL").isInProfile(),
        "EL has no inverse properties");
  }

  @Test
  void check_onInvalidOntology_reportsViolations() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(a));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(p));
    manager.addAxiom(onto, df.getOWLTransitiveObjectPropertyAxiom(p));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLObjectMinCardinality(2, p)));

    OWLProfileReport report = ValidateProfileOperation.check(onto, "DL");
    assertFalse(report.isInProfile());
    assertFalse(report.getViolations().isEmpty());
  }

  @ParameterizedTest
  @ValueSource(strings = {"el", "EL", "El", "  EL  "})
  void check_profileNameIsCaseInsensitiveAndTrimmed(String name) throws Exception {
    OWLProfileReport report = ValidateProfileOperation.check(emptyOntology(), name);
    assertTrue(report.isInProfile());
  }

  @Test
  void check_unknownProfileName_throwsIllegalArgumentException() throws Exception {
    OWLOntology onto = emptyOntology();
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
        () -> ValidateProfileOperation.check(onto, "NotAProfile"));
    assertTrue(ex.getMessage().contains("NotAProfile"));
  }

  @Test
  void check_nullProfileName_throwsIllegalArgumentException() throws Exception {
    OWLOntology onto = emptyOntology();
    assertThrows(IllegalArgumentException.class,
        () -> ValidateProfileOperation.check(onto, null));
  }

  // --- profile boundaries -------------------------------------------------------------------

  /**
   * One construct per row that each profile either admits or rejects, following the OWL 2
   * profile definitions. Pins down which profiles OWLAPI's checkers accept, across upgrades.
   */
  @ParameterizedTest(name = "{0}")
  @CsvSource(delimiter = '|', textBlock = """
      min cardinality superclass  | Class: B | ObjectProperty: p | Class: A SubClassOf: p min 2 B  | Full DL
      union superclass            | Class: B | Class: C          | Class: A SubClassOf: B or C     | Full DL
      existential equivalence     | Class: B | ObjectProperty: p | Class: A EquivalentTo: p some B | Full DL EL
      existential superclass      | Class: B | ObjectProperty: p | Class: A SubClassOf: p some B   | Full DL EL QL
      universal superclass        | Class: B | ObjectProperty: p | Class: A SubClassOf: p only B   | Full DL RL
      functional object property  | Class: B | Class: A          | ObjectProperty: p Characteristics: Functional | Full DL RL
      inverse object properties   | Class: B | ObjectProperty: q | ObjectProperty: p InverseOf: q  | Full DL QL RL
      """)
  void validProfiles_profileBoundaries(String name, String frame1, String frame2, String frame3,
      String expected) throws Exception {
    OWLOntology onto = OWLManager.createOWLOntologyManager().loadOntologyFromOntologyDocument(
        new StringDocumentSource("Prefix: : <" + NS + ">\nOntology: <" + NS + "onto>\n"
            + String.join("\n", frame1, frame2, frame3) + "\n"));

    assertEquals(List.of(expected.split(" ")), ValidateProfileOperation.validProfiles(onto));
  }
}
