package com.eccenca.reasoner;

import com.eccenca.reasoner.emr.ExpressionMaterializingReasoner;
import com.eccenca.reasoner.emr.ExpressionMaterializingReasonerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;
import uk.ac.manchester.cs.jfact.JFactFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link ReasonerFactoryHelper}, the single source of truth mapping a --reasoner
 * name to a concrete OWLReasonerFactory.
 */
class ReasonerFactoryHelperTest {

  // --- getReasonerFactory: each documented reasoner name --------------------------------------

  @Test
  void elk_resolvesToElkReasonerFactory() {
    assertInstanceOf(ElkReasonerFactory.class, ReasonerFactoryHelper.getReasonerFactory("elk"));
  }

  @Test
  void hermit_resolvesToHermitReasonerFactory() {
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
   * ELK underneath - confirmed here by creating a real reasoner over an empty ontology rather
   * than just trusting the factory's declared type.
   */
  @Test
  void elkEmr_createsReasonerIsAnExpressionMaterializingReasoner() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLOntology onto = manager.createOntology(IRI.create("http://example.org/test#onto"));

    OWLReasonerFactory factory = ReasonerFactoryHelper.getReasonerFactory("elk_emr");
    OWLReasoner reasoner = factory.createReasoner(onto);
    try {
      assertInstanceOf(ExpressionMaterializingReasoner.class, reasoner);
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
}
