package com.eccenca.reasoner;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.Node;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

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
    // The candidates: asserted SubClassOf axioms between two named classes. Complex
    // expressions and owl:Thing are left alone.
    Map<OWLClass, List<OWLSubClassOfAxiom>> candidates = new HashMap<>();
    ontology.axioms(AxiomType.SUBCLASS_OF)
        .filter(ax -> !ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()
            && !ax.getSuperClass().isOWLThing())
        .forEach(ax -> candidates.computeIfAbsent(ax.getSubClass().asOWLClass(),
            c -> new ArrayList<>()).add(ax));
    if (candidates.isEmpty()) {
      // E.g. a reason output with only class and property assertions: nothing to reduce, and
      // building a reasoner over it would be expensive for nothing.
      logger.info("No subClassOf axioms between named classes, nothing to reduce.");
      return;
    }

    OWLReasoner reasoner = reasonerFactory.createReasoner(hierarchyOntology(ontology));
    try {
      reasoner.precomputeInferences(InferenceType.CLASS_HIERARCHY);

      Set<OWLSubClassOfAxiom> toRemove = new HashSet<>();
      int checked = 0;

      for (Map.Entry<OWLClass, List<OWLSubClassOfAxiom>> entry : candidates.entrySet()) {
        OWLClass c = entry.getKey();
        // Direct named superclasses per the reasoner, plus c's equivalent classes: an edge
        // inside an equivalence (A ⊑ B with B ⊑ A) is never a direct superclass, but removing
        // it would lose the equivalence.
        Set<OWLClass> directSuperClasses = new HashSet<>();
        for (Node<OWLClass> node : reasoner.getSuperClasses(c, true)) {
          directSuperClasses.addAll(node.getEntities());
        }
        directSuperClasses.addAll(reasoner.getEquivalentClasses(c).getEntities());

        for (OWLSubClassOfAxiom axiom : entry.getValue()) {
          checked++;
          if (!directSuperClasses.contains(axiom.getSuperClass().asOWLClass())) {
            // Asserted, but the reasoner says it's not a direct superclass - i.e. it's implied
            // transitively via some other asserted edge, so it's redundant.
            logger.debug("Redundant subClassOf axiom (implied transitively): {}", axiom);
            toRemove.add(axiom);
          }
        }
      }

      logger.info("Checked {} subClassOf axioms, removing {} redundant ones.", checked, toRemove.size());
      ontology.getOWLOntologyManager().removeAxioms(ontology, toRemove);
    } finally {
      reasoner.dispose();
    }
  }

  /**
   * The ontology to compute the class hierarchy from. Assertions about individuals don't change
   * the class hierarchy of a consistent ontology, unless class axioms refer to individuals
   * (nominals such as {@code C EquivalentTo: {a}}). So without such references this is just
   * the class and property axioms, which spares the reasoner all the individuals; otherwise it
   * is the whole imports closure.
   */
  static OWLOntology hierarchyOntology(OWLOntology ontology) {
    List<OWLAxiom> tbox = ontology.axioms(Imports.INCLUDED)
        .filter(ax -> ax.isLogicalAxiom() && !AxiomType.ABoxAxiomTypes.contains(ax.getAxiomType()))
        .collect(Collectors.toList());
    if (tbox.stream().anyMatch(ax -> ax.individualsInSignature().findAny().isPresent())) {
      return ontology;
    }
    try {
      return OWLManager.createOWLOntologyManager().createOntology(tbox);
    } catch (OWLOntologyCreationException e) {
      throw new IllegalStateException("Could not create the class hierarchy ontology", e);
    }
  }
}
