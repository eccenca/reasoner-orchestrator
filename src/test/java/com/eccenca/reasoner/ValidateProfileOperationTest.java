package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.owlapi.apibinding.OWLManager;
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
    OWLProfileReport report = ValidateProfileOperation.check(emptyOntology(), "EL");
    assertTrue(report.isInProfile());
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
}
