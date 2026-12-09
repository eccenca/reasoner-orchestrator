package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.util.OptionsHelper;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.model.parameters.AxiomAnnotations;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.*;
import org.semanticweb.owlapi.util.InferredAxiomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.function.BiConsumer;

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
    return reasonCreateNewOntology(inputOntology, reasonerFactory, options, null);
  }

  /**
   * As {@link #reasonCreateNewOntology(OWLOntology, OWLReasonerFactory, Map)}, and passes the
   * output and the reasoner, which has classified the input, to {@code beforeDispose} before
   * disposing of the reasoner, e.g. to reduce the output with its class hierarchy.
   */
  public static OWLOntology reasonCreateNewOntology(OWLOntology inputOntology,
      OWLReasonerFactory reasonerFactory, Map<String, String> options,
      BiConsumer<OWLOntology, OWLReasoner> beforeDispose)
      throws OWLOntologyCreationException {

    logger.info("Input ontology has {} axioms.", inputOntology.getAxiomCount());

    OWLReasoner reasoner = reasonerFactory.createReasoner(inputOntology);
    try {
      long startTime = System.currentTimeMillis();
      logger.info("Starting reasoning...");

      // The object property hierarchy is computed when a generator asks for it: with HermiT and
      // individuals referred to in class expressions, each of its tests covers the whole ABox.
      reasoner.precomputeInferences(InferenceType.CLASS_HIERARCHY);

      logger.info("Reasoning took {} ms.", System.currentTimeMillis() - startTime);

      List<InferredAxiomGenerator<? extends OWLAxiom>> gens = getInferredAxiomGenerators(options);

      // Collect the inferred axioms (including EMR expressions if applicable), then filter
      // them into a brand new, independent ontology.
      Set<OWLAxiom> inferred = getInferredAxioms(inputOntology, reasoner, gens, options);

      OWLOntology newOntology = createOutputOntology(inputOntology);
      copyFilteredAxioms(inputOntology, inferred, newOntology, options);
      inferred.clear();
      addMissingDeclarations(inputOntology, newOntology);

      logger.info("Output ontology has {} inferred axioms.", newOntology.getAxiomCount());
      if (beforeDispose != null) {
        beforeDispose.accept(newOntology, reasoner);
      }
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
   * Run the axiom generators against the reasoner (plus EMR expression materialization if the
   * reasoner supports it) and collect the inferred axioms in a set.
   *
   * This deliberately doesn't use OWLAPI's InferredOntologyGenerator.fillOntology: it adds the
   * axioms one by one and checks each against the ontology being filled with
   * containsAxiom(..., IGNORE_AXIOM_ANNOTATIONS), which scans all axioms of the same type. That
   * is quadratic in the number of inferred axioms (hours for a few million class assertions).
   * A hash set removes the duplicates in constant time; generated axioms carry no annotations.
   */
  private static Set<OWLAxiom> getInferredAxioms(OWLOntology inputOntology, OWLReasoner reasoner,
      List<InferredAxiomGenerator<? extends OWLAxiom>> gens, Map<String, String> options) {

    OWLDataFactory dataFactory = inputOntology.getOWLOntologyManager().getOWLDataFactory();
    boolean direct = !OptionsHelper.optionIsTrue(options, "include-indirect");

    Set<OWLAxiom> inferred = new HashSet<>();
    for (InferredAxiomGenerator<? extends OWLAxiom> gen : gens) {
      try {
        inferred.addAll(gen.createAxioms(dataFactory, reasoner));
      } catch (UnsupportedOperationException | UnsupportedEntailmentTypeException e) {
        // A reasoner that doesn't support a generator (e.g. ELK and property assertions) only
        // skips that generator, as fillOntology does.
        logger.warn("{} does not support generating {} axioms; skipped.", reasoner.getReasonerName(),
            gen.getLabel());
      } catch (RuntimeException e) {
        // Anything else is an error of the reasoner: the result would be incomplete.
        throw new IllegalStateException("Error generating " + gen.getLabel() + " axioms using "
            + reasoner.getReasonerName() + ", version " + reasoner.getReasonerVersion() + ": " + e,
            e);
      }
    }

    if (reasoner instanceof com.eccenca.reasoner.orchestrator.emr.ExpressionMaterializingReasoner) {
      logger.info("Expression materializing reasoner detected (elk_emr) - materializing expressions.");
      com.eccenca.reasoner.orchestrator.emr.ExpressionMaterializingReasoner emr =
          (com.eccenca.reasoner.orchestrator.emr.ExpressionMaterializingReasoner) reasoner;
      // Classes from imported ontologies are fillers too: in the cmem plugin the input is the
      // data graph, which imports the ontology with the actual class axioms.
      emr.setIncludeImports(true);
      // Only properties used in class or property axioms can occur in an inferred "p some C";
      // properties used only between individuals would just add (classes x properties) helpers.
      emr.materializeExpressions(tboxObjectProperties(inputOntology));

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
            inferred.add(ax);
          }
        }
      }
    }

    return inferred;
  }

  /**
   * Declare the object and data properties the ontology uses. The output is written without
   * OWLAPI's missing types (they would type every individual); but an undeclared property makes
   * a property assertion or sub-property axiom read as an annotation when the output is loaded
   * on its own.
   */
  public static void declareProperties(OWLOntology ontology) {
    OWLDataFactory df = ontology.getOWLOntologyManager().getOWLDataFactory();
    List<OWLAxiom> declarations = new ArrayList<>();
    ontology.objectPropertiesInSignature()
        .filter(p -> !p.isBuiltIn())
        .forEach(p -> declarations.add(df.getOWLDeclarationAxiom(p)));
    ontology.dataPropertiesInSignature()
        .filter(p -> !p.isBuiltIn())
        .forEach(p -> declarations.add(df.getOWLDeclarationAxiom(p)));
    ontology.getOWLOntologyManager().addAxioms(ontology, declarations);
  }

  /** Object properties in the signature of the logical class and property axioms (no ABox). */
  static Set<OWLObjectProperty> tboxObjectProperties(OWLOntology ontology) {
    Set<OWLObjectProperty> properties = new HashSet<>();
    ontology.logicalAxioms(Imports.INCLUDED)
        .filter(ax -> !AxiomType.ABoxAxiomTypes.contains(ax.getAxiomType()))
        .forEach(ax -> ax.objectPropertiesInSignature().forEach(properties::add));
    return properties;
  }

  /**
   * Copy the inferred axioms into the final output ontology, applying all the exclude-*
   * filters against the original input ontology.
   */
  private static void copyFilteredAxioms(OWLOntology inputOntology, Set<OWLAxiom> inferred,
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
    // OWLAPI's containsAxiom(..., IGNORE_AXIOM_ANNOTATIONS) scans all axioms of the type, which
    // is quadratic over all inferred axioms. Look up exact matches by hash instead, and keep the
    // (usually few) annotated input axioms without their annotations for the rest.
    Set<OWLAxiom> annotatedInputAxioms = new HashSet<>();
    if (excludeDuplicates) {
      inputOntology.axioms(Imports.INCLUDED).filter(OWLAxiom::isAnnotated)
          .forEach(ax -> annotatedInputAxioms.add(ax.getAxiomWithoutAnnotations()));
    }

    // added all at once: adding them one by one went through OWLAPI's change handling, with a
    // write lock, for each axiom (8% of the time for 1.8 million class assertions)
    List<OWLAxiom> filtered = new ArrayList<>();
    try {
      for (OWLAxiom axiom : inferred) {
        // Axiom equality includes annotations, so an asserted axiom carrying annotations would
        // never equal its plain inferred twin - compare with annotations ignored instead.
        if (excludeDuplicates && (inputOntology.containsAxiom(axiom, Imports.INCLUDED,
            AxiomAnnotations.CONSIDER_AXIOM_ANNOTATIONS)
            || annotatedInputAxioms.contains(axiom.getAxiomWithoutAnnotations()))) {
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

        filtered.add(axiom);
      }
      newManager.addAxioms(newOntology, filtered);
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
      // The most common inferred axioms are decided without the checker, which HermiT answers
      // the same way but with a test for each axiom: on the empty ontology, a named class is
      // owl:Thing only if it is owl:Thing, and below another one only if they are the same, it
      // is owl:Nothing or the other is owl:Thing.
      if (axiom instanceof OWLClassAssertionAxiom
          && !((OWLClassAssertionAxiom) axiom).getClassExpression().isAnonymous()) {
        return ((OWLClassAssertionAxiom) axiom).getClassExpression().isOWLThing();
      }
      if (axiom instanceof OWLSubClassOfAxiom
          && !((OWLSubClassOfAxiom) axiom).getSubClass().isAnonymous()
          && !((OWLSubClassOfAxiom) axiom).getSuperClass().isAnonymous()) {
        OWLSubClassOfAxiom subClassOfAxiom = (OWLSubClassOfAxiom) axiom;
        return subClassOfAxiom.getSuperClass().isOWLThing()
            || subClassOfAxiom.getSubClass().isOWLNothing()
            || subClassOfAxiom.getSubClass().equals(subClassOfAxiom.getSuperClass());
      }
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
