package com.eccenca.reasoner;

import org.semanticweb.HermiT.Configuration;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HermiT's reasoner factory, answering "inconsistent" where HermiT 1.4.5.519 crashes.
 *
 * HermiT normalizes an axiom stating that owl:Thing is empty (owl:Thing SubClassOf owl:Nothing,
 * or an equivalence of the two) to an empty union, which OWLAPI 5 rejects with a
 * NullPointerException ("operands cannot be null or empty"). Only such an axiom simplifies to
 * an empty union, so the ontology is inconsistent: the reasoner returned for it is one for an
 * inconsistent stand-in ontology. The explanation generator creates its reasoners through this
 * factory too, so it finds that axiom as the justification of the inconsistency.
 */
public class HermitReasonerFactory extends ReasonerFactory {

  private static final Logger logger = LoggerFactory.getLogger(HermitReasonerFactory.class);

  @Override
  protected OWLReasoner createHermiTOWLReasoner(Configuration configuration, OWLOntology ontology) {
    try {
      return super.createHermiTOWLReasoner(configuration, ontology);
    } catch (NullPointerException e) {
      if (!"operands cannot be null or empty".equals(e.getMessage())) {
        throw e;
      }
      logger.debug("The ontology states that owl:Thing is empty: it is inconsistent.");
      return super.createHermiTOWLReasoner(configuration, inconsistentOntology());
    }
  }

  /** An ontology that is inconsistent the simplest way: an individual of owl:Nothing. */
  private static OWLOntology inconsistentOntology() {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    try {
      OWLOntology ontology = manager.createOntology();
      manager.addAxiom(ontology, df.getOWLClassAssertionAxiom(df.getOWLNothing(),
          df.getOWLNamedIndividual(IRI.create("urn:eccenca-reasoner:inconsistent"))));
      return ontology;
    } catch (OWLOntologyCreationException e) {
      throw new IllegalStateException(e);
    }
  }
}
