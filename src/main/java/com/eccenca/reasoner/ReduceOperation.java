package com.eccenca.reasoner;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.Node;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasoner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Reasoner-driven transitive reduction, equivalent to what "robot reduce --reasoner X" does:
 * it removes asserted subClassOf axioms of named classes that are redundant because they are
 * already implied indirectly through some other superclass.
 *
 * This mutates the ontology passed in (removes redundant axioms in place).
 *
 * Scope: SubClassOf axioms whose subclass is a named class, with a named superclass or an
 * anonymous one (such as the existential restrictions elk_emr infers: A ⊑ p some B is
 * redundant next to A ⊑ p some C with C ⊑ B). As in ROBOT, each anonymous superclass is
 * represented by a fresh named class the reasoner classifies. SubClassOf edges between
 * equivalent classes are kept. Object property hierarchies are not reduced.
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
    reduce(ontology, ontology, reasonerFactory);
  }

  /**
   * Remove the subClassOf axioms of the ontology that are redundant in the class hierarchy of
   * the ontology together with the input it was inferred from, in place. For a reason output,
   * which doesn't contain the input's asserted axioms, this is what ROBOT's "reason", "reduce"
   * and "unmerge" do: an inferred A ⊑ C is redundant if the input asserts A ⊑ B and B ⊑ C.
   * Only the ontology's own axioms are removed.
   *
   * @param ontology the ontology to reduce (modified in place)
   * @param input the ontology the axioms were inferred from (with its imports); not modified
   * @param reasonerFactory the reasoner factory to use for computing the direct hierarchy
   */
  public static void reduce(OWLOntology ontology, OWLOntology input,
      OWLReasonerFactory reasonerFactory) {
    // The candidates: asserted SubClassOf axioms of named classes. GCIs (anonymous subclasses)
    // and owl:Thing superclasses are left alone.
    Map<OWLClass, List<OWLSubClassOfAxiom>> candidates = new HashMap<>();
    ontology.axioms(AxiomType.SUBCLASS_OF)
        .filter(ax -> !ax.getSubClass().isAnonymous() && !ax.getSuperClass().isOWLThing())
        .forEach(ax -> candidates.computeIfAbsent(ax.getSubClass().asOWLClass(),
            c -> new ArrayList<>()).add(ax));
    if (candidates.isEmpty()) {
      // E.g. a reason output with only class and property assertions: nothing to reduce, and
      // building a reasoner over it would be expensive for nothing.
      logger.info("No subClassOf axioms of named classes, nothing to reduce.");
      return;
    }

    // The reasoner only classifies named classes: each anonymous superclass of a candidate gets
    // a named stand-in. So does each existential restriction the input asserts for the same
    // classes, since it can make a candidate redundant (the input's A ⊑ p some C with C ⊑ B
    // makes an inferred A ⊑ p some B redundant).
    OWLDataFactory df = ontology.getOWLOntologyManager().getOWLDataFactory();
    Set<OWLClass> withAnonymous = candidates.entrySet().stream()
        .filter(e -> e.getValue().stream().anyMatch(ax -> ax.getSuperClass().isAnonymous()))
        .map(Map.Entry::getKey)
        .collect(Collectors.toSet());
    Map<OWLClassExpression, OWLClass> standIns = new HashMap<>();
    Stream.concat(
            candidates.values().stream().flatMap(List::stream)
                .map(OWLSubClassOfAxiom::getSuperClass)
                .filter(OWLClassExpression::isAnonymous),
            input == ontology ? Stream.<OWLClassExpression>empty()
                : input.axioms(AxiomType.SUBCLASS_OF, Imports.INCLUDED)
                    .filter(ax -> !ax.getSubClass().isAnonymous()
                        && withAnonymous.contains(ax.getSubClass().asOWLClass())
                        && ax.getSuperClass() instanceof OWLObjectSomeValuesFrom)
                    .map(OWLSubClassOfAxiom::getSuperClass))
        .forEach(x -> standIns.computeIfAbsent(x,
            k -> df.getOWLClass(IRI.create("urn:uuid:" + UUID.randomUUID()))));
    Set<OWLClass> standInClasses = new HashSet<>(standIns.values());
    Set<OWLAxiom> definitions = standIns.entrySet().stream()
        .map(e -> df.getOWLEquivalentClassesAxiom(e.getValue(), e.getKey()))
        .collect(Collectors.toSet());

    OWLReasoner reasoner =
        reasonerFactory.createReasoner(hierarchyOntology(ontology, input, definitions));
    Predicate<OWLClass> anyClass = cls -> true;
    Predicate<OWLClass> realClass = cls -> !standInClasses.contains(cls);
    try {
      reasoner.precomputeInferences(InferenceType.CLASS_HIERARCHY);

      Set<OWLSubClassOfAxiom> toRemove = new HashSet<>();
      int checked = 0;
      Map<OWLClass, Set<OWLClass>> superClassCache = new HashMap<>();

      for (Map.Entry<OWLClass, List<OWLSubClassOfAxiom>> entry : candidates.entrySet()) {
        OWLClass c = entry.getKey();
        // Direct superclasses, plus c's equivalent classes: an edge inside an equivalence
        // (A ⊑ B with B ⊑ A) is never a direct superclass, but removing it would lose the
        // equivalence. A named superclass is only redundant through a real class in between,
        // not through a stand-in: the input's A ⊑ hasTopping some Mozzarella may imply
        // A ⊑ CheeseyPizza, but that inferred classification is what reasoning is for (ROBOT
        // keeps it too). An anonymous superclass may be redundant through either.
        Set<OWLClass> equivalents = reasoner.getEquivalentClasses(c).getEntities();
        Set<OWLClass> directNamed;
        Set<OWLClass> directAny = Set.of();
        if (withAnonymous.contains(c)) {
          directNamed = directSuperClasses(reasoner, c, realClass, superClassCache);
          directAny = directSuperClasses(reasoner, c, anyClass, superClassCache);
        } else if (standInClasses.isEmpty() && !(reasoner instanceof StructuralReasoner)) {
          directNamed = new HashSet<>();
          for (Node<OWLClass> node : reasoner.getSuperClasses(c, true)) {
            directNamed.addAll(node.getEntities());
          }
        } else {
          directNamed = directSuperClasses(reasoner, c, realClass, superClassCache);
        }

        for (OWLSubClassOfAxiom axiom : entry.getValue()) {
          checked++;
          OWLClassExpression superClass = axiom.getSuperClass();
          OWLClass sup = superClass.isAnonymous() ? standIns.get(superClass) : superClass.asOWLClass();
          Set<OWLClass> direct = superClass.isAnonymous() ? directAny : directNamed;
          // An anonymous superclass equivalent to a named class says the same as c's edge to
          // that class (in pizza, hasBase some PizzaBase is equivalent to Pizza: hasBase's
          // domain is Pizza).
          boolean sameAsANamedClass = superClass.isAnonymous() && !equivalents.contains(sup)
              && reasoner.getEquivalentClasses(sup).entities().anyMatch(realClass);
          if (sameAsANamedClass || (!direct.contains(sup) && !equivalents.contains(sup))
              || (superClass.isAnonymous() && !equivalents.contains(sup)
                  && hasMoreSpecificEquivalent(superClass, entry.getValue(), standIns, reasoner))) {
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
   * Whether another of c's candidates is an equivalent existential restriction on the same
   * property with a more specific named filler. With hasTopping's range PizzaTopping,
   * hasTopping some Food is equivalent to hasTopping some PizzaTopping; only the latter is kept.
   */
  private static boolean hasMoreSpecificEquivalent(OWLClassExpression superClass,
      List<OWLSubClassOfAxiom> candidates, Map<OWLClassExpression, OWLClass> standIns,
      OWLReasoner reasoner) {
    if (!(superClass instanceof OWLObjectSomeValuesFrom)) {
      return false;
    }
    OWLObjectSomeValuesFrom some = (OWLObjectSomeValuesFrom) superClass;
    if (some.getFiller().isAnonymous()) {
      return false;
    }
    Set<OWLClass> equivalentStandIns =
        reasoner.getEquivalentClasses(standIns.get(superClass)).getEntities();
    for (OWLSubClassOfAxiom other : candidates) {
      if (other.getSuperClass() instanceof OWLObjectSomeValuesFrom
          && !other.getSuperClass().equals(superClass)) {
        OWLObjectSomeValuesFrom otherSome = (OWLObjectSomeValuesFrom) other.getSuperClass();
        if (otherSome.getProperty().equals(some.getProperty())
            && !otherSome.getFiller().isAnonymous()
            && equivalentStandIns.contains(standIns.get(otherSome))
            && reasoner.getSuperClasses(otherSome.getFiller().asOWLClass(), false)
                .containsEntity(some.getFiller().asOWLClass())) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * c's direct superclasses among the classes the filter accepts: those that are not a
   * superclass of another one (unless equivalent to it). Computed from the full superclass sets
   * rather than asked from the reasoner, which counts the stand-ins too - and, for the
   * structural reasoner, every told superclass, including the very edges being reduced (an
   * output with A ⊑ B, B ⊑ C and A ⊑ C).
   */
  private static Set<OWLClass> directSuperClasses(OWLReasoner reasoner, OWLClass c,
      Predicate<OWLClass> filter, Map<OWLClass, Set<OWLClass>> cache) {
    Set<OWLClass> superClasses = allSuperClasses(reasoner, c, cache).stream()
        .filter(filter)
        .collect(Collectors.toSet());
    Set<OWLClass> direct = new HashSet<>(superClasses);
    for (OWLClass sup : superClasses) {
      Set<OWLClass> equivalents = reasoner.getEquivalentClasses(sup).getEntities();
      for (OWLClass implied : allSuperClasses(reasoner, sup, cache)) {
        if (!equivalents.contains(implied)) {
          direct.remove(implied);
        }
      }
    }
    return direct;
  }

  private static Set<OWLClass> allSuperClasses(OWLReasoner reasoner, OWLClass c,
      Map<OWLClass, Set<OWLClass>> cache) {
    return cache.computeIfAbsent(c, k -> reasoner.getSuperClasses(k, false).getFlattened());
  }

  /**
   * The ontology to compute the class hierarchy from: the input the ontology was inferred from
   * (with its imports), plus the ontology's class axioms if it is another one. The class axioms
   * are what is reduced and the input entails them anyway; the ontology's other axioms are left
   * out, since they could combine with the input into something a reasoner rejects (e.g. an
   * inferred characteristic of a property the input restricts).
   *
   * Assertions about individuals don't change the class hierarchy of a consistent ontology,
   * unless class axioms refer to individuals (nominals such as {@code C EquivalentTo: {a}}). So
   * without such references this is just the class and property axioms, which spares the
   * reasoner all the individuals; otherwise it is all logical axioms (the ontology itself if it
   * is its own input).
   */
  static OWLOntology hierarchyOntology(OWLOntology ontology, OWLOntology input) {
    return hierarchyOntology(ontology, input, Set.of());
  }

  /**
   * As {@link #hierarchyOntology(OWLOntology, OWLOntology)}, plus the given definitions of the
   * named classes standing for anonymous superclasses. They never go into the ontology itself.
   */
  static OWLOntology hierarchyOntology(OWLOntology ontology, OWLOntology input,
      Set<OWLAxiom> definitions) {
    Set<OWLAxiom> classAxioms = ontology == input ? Set.of()
        : ontology.axioms(Imports.INCLUDED)
            .filter(ax -> ax instanceof OWLClassAxiom)
            .collect(Collectors.toSet());
    Set<OWLAxiom> axioms = logicalAxioms(input)
        .filter(ax -> !AxiomType.ABoxAxiomTypes.contains(ax.getAxiomType()))
        .collect(Collectors.toCollection(HashSet::new));
    axioms.addAll(classAxioms);
    if (axioms.stream().anyMatch(ax -> ax.individualsInSignature().findAny().isPresent())) {
      if (ontology == input && definitions.isEmpty()) {
        return ontology;
      }
      axioms = logicalAxioms(input).collect(Collectors.toCollection(HashSet::new));
      axioms.addAll(classAxioms);
    }
    axioms.addAll(definitions);
    try {
      return OWLManager.createOWLOntologyManager().createOntology(axioms);
    } catch (OWLOntologyCreationException e) {
      throw new IllegalStateException("Could not create the class hierarchy ontology", e);
    }
  }

  private static Stream<OWLAxiom> logicalAxioms(OWLOntology ontology) {
    return ontology.axioms(Imports.INCLUDED).filter(OWLAxiom::isLogicalAxiom);
  }
}
