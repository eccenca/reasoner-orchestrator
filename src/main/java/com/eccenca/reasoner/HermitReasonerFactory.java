package com.eccenca.reasoner;

import org.semanticweb.HermiT.Configuration;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.ReasonerInternalException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HermiT's reasoner factory, answering "inconsistent" where HermiT 1.4.5.519 crashes on an
 * ontology stating that owl:Thing is empty.
 *
 * HermiT simplifies a union whose operands all simplify to owl:Nothing to an empty union, which
 * OWLAPI 5 rejects with a NullPointerException ("operands cannot be null or empty"). An axiom
 * stating that owl:Thing is empty (owl:Thing SubClassOf owl:Nothing, or an equivalence of the
 * two) becomes such a union, and so does a nested one, e.g. in
 * {@code A SubClassOf p some (owl:Nothing or (q some owl:Nothing))}, which only makes A
 * unsatisfiable. So the crash alone doesn't tell that the ontology is inconsistent: only if the
 * ontology states that owl:Thing is empty, which makes it inconsistent whatever else caused the
 * crash, the reasoner returned is one for an inconsistent stand-in ontology. The explanation
 * generator creates its reasoners through this factory too, so it finds that axiom as the
 * justification of the inconsistency. Otherwise the crash becomes an error.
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
      if (!statesThingIsEmpty(ontology)) {
        throw new ReasonerInternalException("HermiT can't process this ontology: a union in it "
            + "simplifies to an empty one, e.g. owl:Nothing or (p some owl:Nothing), which HermiT "
            + "1.4.5.519 rejects. Replace such a union with owl:Nothing, or use jfact.", e);
      }
      logger.debug("The ontology states that owl:Thing is empty: it is inconsistent.");
      return super.createHermiTOWLReasoner(configuration, inconsistentOntology());
    }
  }

  /** Whether the ontology, with its imports, states that owl:Thing is empty. */
  static boolean statesThingIsEmpty(OWLOntology ontology) {
    return ontology.axioms(AxiomType.SUBCLASS_OF, Imports.INCLUDED)
            .anyMatch(ax -> ax.getSubClass().isOWLThing() && ax.getSuperClass().isOWLNothing())
        || ontology.axioms(AxiomType.EQUIVALENT_CLASSES, Imports.INCLUDED)
            .anyMatch(ax -> ax.classExpressions().anyMatch(OWLClassExpression::isOWLThing)
                && ax.classExpressions().anyMatch(OWLClassExpression::isOWLNothing));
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
