package com.eccenca.reasoner;

import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.Node;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.Set;

/**
 * Reasoner-driven transitive reduction, equivalent to what "robot reduce --reasoner X" does
 * for the common case: it removes asserted named-class subClassOf axioms that are redundant
 * because they are already implied indirectly through some other asserted superclass.
 *
 * This mutates the ontology passed in (removes redundant axioms in place).
 *
 * Scope: this reduces the named-class subsumption hierarchy (SubClassOf axioms between two
 * OWLClass entities). SubClassOf edges between equivalent classes are kept. It does not
 * attempt to reduce object property hierarchies or equivalent-classes cycles - if you need that too, it's a straightforward extension of the
 * same pattern (ask the reasoner for the direct hierarchy and drop asserted edges that
 * aren't part of it).
 */
public final class ReduceOperation {

  private static final Logger logger = LoggerFactory.getLogger(ReduceOperation.class);

  private ReduceOperation() {}

  /**
   * Remove redundant asserted subClassOf axioms from the ontology, in place.
   *
   * @param ontology the ontology to reduce (modified in place)
   * @param reasonerFactory the reasoner factory to use for computing the direct hierarchy
   */
  public static void reduce(OWLOntology ontology, OWLReasonerFactory reasonerFactory) {
    OWLOntologyManager manager = ontology.getOWLOntologyManager();
    OWLReasoner reasoner = reasonerFactory.createReasoner(ontology);

    try {
      reasoner.precomputeInferences(InferenceType.CLASS_HIERARCHY);

      Set<OWLSubClassOfAxiom> toRemove = new HashSet<>();
      int checked = 0;

      for (OWLClass c : ontology.getClassesInSignature(Imports.INCLUDED)) {
        // Direct named superclasses per the reasoner, plus c's equivalent classes: an edge
        // inside an equivalence (A ⊑ B with B ⊑ A) is never a direct superclass, but removing
        // it would lose the equivalence.
        Set<OWLClass> directSuperClasses = new HashSet<>();
        for (Node<OWLClass> node : reasoner.getSuperClasses(c, true)) {
          directSuperClasses.addAll(node.getEntities());
        }
        directSuperClasses.addAll(reasoner.getEquivalentClasses(c).getEntities());

        for (OWLSubClassOfAxiom axiom : ontology.getSubClassAxiomsForSubClass(c)) {
          checked++;
          OWLClassExpression superExpr = axiom.getSuperClass();
          if (superExpr.isAnonymous() || superExpr.isOWLThing()) {
            // Only reducing named-class-to-named-class edges; leave complex expressions alone.
            continue;
          }
          OWLClass superClass = superExpr.asOWLClass();
          if (!directSuperClasses.contains(superClass)) {
            // Asserted, but the reasoner says it's not a direct superclass - i.e. it's implied
            // transitively via some other asserted edge, so it's redundant.
            logger.debug("Redundant subClassOf axiom (implied transitively): {}", axiom);
            toRemove.add(axiom);
          }
        }
      }

      logger.info("Checked {} subClassOf axioms, removing {} redundant ones.", checked, toRemove.size());
      manager.removeAxioms(ontology, toRemove);
    } finally {
      reasoner.dispose();
    }
  }
}
