package com.eccenca.reasoner;

import com.eccenca.reasoner.util.OptionsHelper;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.model.parameters.AxiomAnnotations;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.*;
import org.semanticweb.owlapi.util.InferredAxiomGenerator;
import org.semanticweb.owlapi.util.InferredOntologyGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Perform reasoning on an ontology and produce a new ontology containing the (filtered)
 * inferred axioms. This always behaves like ROBOT's "reason --create-new-ontology true":
 * the input ontology's own asserted axioms are never touched or merged into the output;
 * the output ontology contains only the inferred axioms that survive filtering.
 */
public class ReasonOperation {

  private static final Logger logger = LoggerFactory.getLogger(ReasonOperation.class);

  /**
   * Reason over an ontology and return a brand new ontology with only the filtered
   * inferred axioms (create-new-ontology behaviour, hard-coded).
   *
   * @param inputOntology the source ontology to reason over (never modified)
   * @param reasonerFactory the reasoner factory to use
   * @param options reasoning options, see {@link #getDefaultOptions()} for keys/defaults
   * @return a new OWLOntology containing only the filtered inferred axioms
   */
  public static OWLOntology reasonCreateNewOntology(OWLOntology inputOntology,
      OWLReasonerFactory reasonerFactory, Map<String, String> options)
      throws OWLOntologyCreationException {

    logger.info("Input ontology has {} axioms.", inputOntology.getAxiomCount());

    OWLReasoner reasoner = reasonerFactory.createReasoner(inputOntology);
    long startTime = System.currentTimeMillis();
    logger.info("Starting reasoning...");

    reasoner.precomputeInferences(InferenceType.CLASS_HIERARCHY);
    reasoner.precomputeInferences(InferenceType.OBJECT_PROPERTY_HIERARCHY);

    logger.info("Reasoning took {} ms.", System.currentTimeMillis() - startTime);

    try {
      List<InferredAxiomGenerator<? extends OWLAxiom>> gens = getInferredAxiomGenerators(options);

      // Materialize inferred axioms (including EMR expressions if applicable) into a
      // scratch ontology using the input's own manager, then filter + copy into a
      // brand new, independent ontology.
      OWLOntology scratch = getInferredAxioms(inputOntology, reasoner, gens, options);

      OWLOntology newOntology = createOutputOntology(inputOntology);
      copyFilteredAxioms(inputOntology, scratch, newOntology, options);
      addMissingDeclarations(inputOntology, newOntology);

      // Clean up the scratch ontology so it doesn't linger in the input's manager.
      inputOntology.getOWLOntologyManager().removeOntology(scratch);

      logger.info("Output ontology has {} inferred axioms.", newOntology.getAxiomCount());
      return newOntology;
    } finally {
      reasoner.dispose();
    }
  }

  /**
   * Default options for reasoning.
   */
  public static Map<String, String> getDefaultOptions() {
    Map<String, String> options = new HashMap<>();
    options.put("axiom-generators", "subclass");
    options.put("include-indirect", "false");
    options.put("exclude-duplicate-axioms", "true");
    options.put("exclude-owl-thing", "true");
    options.put("exclude-tautologies", "false");
    options.put("exclude-external-entities", "false");
    return options;
  }

  private static OWLOntology createOutputOntology(OWLOntology inputOntology)
        throws OWLOntologyCreationException {
      OWLOntologyManager outputManager = OWLManager.createOWLOntologyManager();
      return outputManager.createOntology();
    }

  /**
   * Run the reasoner-driven InferredOntologyGenerator (plus EMR expression materialization
   * if the reasoner supports it) into a scratch ontology living in the input's own manager.
   */
  private static OWLOntology getInferredAxioms(OWLOntology inputOntology, OWLReasoner reasoner,
      List<InferredAxiomGenerator<? extends OWLAxiom>> gens, Map<String, String> options)
      throws OWLOntologyCreationException {

    OWLOntologyManager manager = inputOntology.getOWLOntologyManager();
    OWLDataFactory dataFactory = manager.getOWLDataFactory();
    boolean direct = !OptionsHelper.optionIsTrue(options, "include-indirect");

    OWLOntology scratch = manager.createOntology();
    InferredOntologyGenerator generator = new InferredOntologyGenerator(reasoner, gens);
    generator.fillOntology(dataFactory, scratch);

    if (reasoner instanceof com.eccenca.reasoner.emr.ExpressionMaterializingReasoner) {
      logger.info("Expression materializing reasoner detected (elk_emr) - materializing expressions.");
      com.eccenca.reasoner.emr.ExpressionMaterializingReasoner emr =
          (com.eccenca.reasoner.emr.ExpressionMaterializingReasoner) reasoner;
      emr.materializeExpressions();

      for (OWLClass c : inputOntology.getClassesInSignature(Imports.INCLUDED)) {
        Set<OWLClassExpression> sces = emr.getSuperClassExpressions(c, direct);
        for (OWLClassExpression sce : sces) {
          // getSuperClassExpressions() returns every superclass of c, named or
          // anonymous - only the anonymous ones are genuinely new EMR
          // materializations. Plain named superclasses are already covered
          // (or not) by the "subclass" axiom generator, controlled
          // independently via the axiom-generators option; re-adding them
          // here would leak class-hierarchy axioms even when "subclass" was
          // never requested.
          if (sce.isAnonymous() && !sce.getSignature().contains(dataFactory.getOWLThing())) {
            OWLAxiom ax = dataFactory.getOWLSubClassOfAxiom(c, sce);
            logger.debug("Adding EMR expression axiom: {}", ax);
            manager.addAxiom(scratch, ax);
          }
        }
      }
    }

    return scratch;
  }

  /**
   * Copy axioms from the scratch (raw inferred) ontology into the final output ontology,
   * applying all the exclude-* filters against the original input ontology.
   */
  private static void copyFilteredAxioms(OWLOntology inputOntology, OWLOntology scratch,
      OWLOntology newOntology, Map<String, String> options) {

    OWLOntologyManager newManager = newOntology.getOWLOntologyManager();
    OWLDataFactory dataFactory = newManager.getOWLDataFactory();

    String tautologiesOption = OptionsHelper.getOption(options, "exclude-tautologies", "false");
    boolean excludeTautologies = !tautologiesOption.equalsIgnoreCase("false");
    boolean structural = tautologiesOption.equalsIgnoreCase("structural");

    // Only the HermiT-based mode needs a checker; "structural" is a purely syntactic test.
    OWLReasoner tautologyChecker = null;
    if (excludeTautologies && !structural) {
      try {
        tautologyChecker = getTautologyChecker();
      } catch (OWLOntologyCreationException e) {
        logger.warn("Could not create tautology checker, skipping tautology filtering", e);
      }
    }

    boolean excludeDuplicates = OptionsHelper.optionIsTrue(options, "exclude-duplicate-axioms");
    boolean excludeOwlThing = OptionsHelper.optionIsTrue(options, "exclude-owl-thing");
    boolean excludeExternalEntities = OptionsHelper.optionIsTrue(options, "exclude-external-entities");

    Set<OWLEntity> inputSignature = inputOntology.getSignature(Imports.INCLUDED);

    try {
      for (OWLAxiom axiom : scratch.getAxioms()) {
        // Axiom equality includes annotations, so an asserted axiom carrying annotations would
        // never equal its plain inferred twin - compare with annotations ignored instead.
        if (excludeDuplicates && inputOntology.containsAxiom(
            axiom, Imports.INCLUDED, AxiomAnnotations.IGNORE_AXIOM_ANNOTATIONS)) {
          logger.debug("Skipping duplicate axiom: {}", axiom);
          continue;
        }

        if (excludeOwlThing && axiom.containsEntityInSignature(dataFactory.getOWLThing())) {
          logger.debug("Skipping axiom with owl:Thing: {}", axiom);
          continue;
        }

        if (excludeExternalEntities && !inputSignature.containsAll(axiom.getSignature())) {
          logger.debug("Skipping axiom referencing entities external to the input ontology: {}", axiom);
          continue;
        }

        if (excludeTautologies && isTautological(axiom, tautologyChecker, structural)) {
          logger.debug("Skipping tautology: {}", axiom);
          continue;
        }

        newManager.addAxiom(newOntology, axiom);
      }
    } finally {
      if (tautologyChecker != null) {
        tautologyChecker.dispose();
      }
    }
  }

  private static void addMissingDeclarations(OWLOntology inputOntology, OWLOntology newOntology) {
    OWLOntologyManager newManager = newOntology.getOWLOntologyManager();
    OWLDataFactory df = newManager.getOWLDataFactory();

    Set<OWLEntity> declaredInInput = new HashSet<>();
    for (OWLDeclarationAxiom decl :
        inputOntology.getAxioms(AxiomType.DECLARATION, Imports.INCLUDED)) {
      declaredInInput.add(decl.getEntity());
    }

    for (OWLEntity entity : new HashSet<>(newOntology.getSignature())) {
      if (entity.isBuiltIn()) continue;
      if (declaredInInput.contains(entity)) continue;
      if (!newOntology.getDeclarationAxioms(entity).isEmpty()) continue;
      newManager.addAxiom(newOntology, df.getOWLDeclarationAxiom(entity));
    }
}

  private static OWLReasoner getTautologyChecker() throws OWLOntologyCreationException {
    OWLOntology empty = OWLManager.createOWLOntologyManager().createOntology();
    return new org.semanticweb.HermiT.ReasonerFactory().createReasoner(empty);
  }

  private static boolean isTautological(OWLAxiom axiom, OWLReasoner tautologyChecker,
      boolean structural) {
    if (structural) {
      if (axiom instanceof OWLSubClassOfAxiom) {
        OWLSubClassOfAxiom subClassOfAxiom = (OWLSubClassOfAxiom) axiom;
        return subClassOfAxiom.getSuperClass().isOWLThing()
            || subClassOfAxiom.getSubClass().isOWLNothing()
            || subClassOfAxiom.getSubClass().equals(subClassOfAxiom.getSuperClass());
      } else if (axiom instanceof OWLEquivalentClassesAxiom) {
        OWLEquivalentClassesAxiom equivAxiom = (OWLEquivalentClassesAxiom) axiom;
        return equivAxiom.getClassExpressions().size() < 2;
      } else if (axiom instanceof OWLDeclarationAxiom) {
        OWLDeclarationAxiom declaration = (OWLDeclarationAxiom) axiom;
        return declaration.getEntity().isBuiltIn();
      }
    } else if (tautologyChecker != null) {
      if (!(axiom instanceof OWLDeclarationAxiom) && axiom instanceof OWLLogicalAxiom) {
        return tautologyChecker.isEntailed(axiom);
      }
    }
    return false;
  }

  private static List<InferredAxiomGenerator<? extends OWLAxiom>> getInferredAxiomGenerators(
      Map<String, String> options) {
    String axGeneratorString = OptionsHelper.getOption(options, "axiom-generators", "subclass");
    List<String> axGenerators = Arrays.asList(axGeneratorString.trim().split("\\s+"));
    boolean direct = !OptionsHelper.optionIsTrue(options, "include-indirect");

    return ReasonerHelper.getInferredAxiomGenerators(axGenerators, direct);
  }
}
