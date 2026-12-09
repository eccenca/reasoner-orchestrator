package com.eccenca.reasoner.orchestrator;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link ReasonOperation#reasonCreateNewOntology}, driven against a real
 * ELK reasoner (already a project dependency) over small in-memory ontologies built with the
 * OWLAPI directly - no files, no IOHelper, no ReasonerFactoryHelper needed, since the method
 * under test takes an OWLReasonerFactory directly.
 *
 * Each test isolates a single option flag by starting from {@link ReasonOperation#getDefaultOptions()}
 * and overriding just the one under test, so a failure points at exactly one behavior.
 */
class ReasonOperationTest {

  private static final String NS = "http://example.org/test#";

  private static final OWLReasonerFactory REASONER_FACTORY = new ElkReasonerFactory();

  private static OWLClass cls(OWLDataFactory df, String name) {
    return df.getOWLClass(IRI.create(NS + name));
  }

  private static Map<String, String> optionsWith(String key, String value) {
    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put(key, value);
    return options;
  }

  // --- baseline: a clean, already-fully-asserted hierarchy produces nothing new -------------

  @Test
  void defaultOptions_onFullyAssertedHierarchy_producesEmptyOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(b, c));

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, ReasonOperation.getDefaultOptions());

    // Direct-only subclass generator re-derives only what's already asserted (excluded as
    // duplicates) and owl:Thing edges (excluded by exclude-owl-thing) - nothing survives.
    assertEquals(0, output.getAxiomCount());
  }

  // --- include-indirect: surfaces the transitively-implied edge -----------------------------

  @Test
  void includeIndirect_addsTransitivelyImpliedSubclassEdge() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(b, c));

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("include-indirect", "true");
    options.put("exclude-duplicate-axioms", "false");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    OWLSubClassOfAxiom aB = df.getOWLSubClassOfAxiom(a, b);
    OWLSubClassOfAxiom aC = df.getOWLSubClassOfAxiom(a, c);
    OWLSubClassOfAxiom bC = df.getOWLSubClassOfAxiom(b, c);

    assertTrue(output.containsAxiom(aB), "direct edge A subClassOf B should still be present");
    assertTrue(output.containsAxiom(aC), "transitively implied A subClassOf C should be surfaced");
    assertTrue(output.containsAxiom(bC), "direct edge B subClassOf C should still be present");

    // 3 logical axioms + declarations for A, B, C (none were declared explicitly in the input).
    assertEquals(6, output.getAxiomCount());
    assertEquals(3, output.getAxiomCount(AxiomType.DECLARATION));
  }

  // --- exclude-owl-thing: on/off ---------------------------------------------------------------

  @Test
  void excludeOwlThingTrue_dropsTheTopEdgeForAnIsolatedClass() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass d = cls(df, "D");
    manager.addAxiom(input, df.getOWLDeclarationAxiom(d)); // exists, but no asserted superclass

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, ReasonOperation.getDefaultOptions());

    assertEquals(0, output.getAxiomCount(),
        "D subClassOf owl:Thing is the only inferable axiom and should be filtered by default");
  }

  @Test
  void excludeOwlThingFalse_keepsTheTopEdgeForAnIsolatedClass() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass d = cls(df, "D");
    manager.addAxiom(input, df.getOWLDeclarationAxiom(d));

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, optionsWith("exclude-owl-thing", "false"));

    OWLSubClassOfAxiom dThing = df.getOWLSubClassOfAxiom(d, df.getOWLThing());
    assertTrue(output.containsAxiom(dThing));

    // D was already declared in the input, so addMissingDeclarations should not duplicate it.
    assertEquals(1, output.getAxiomCount());
    assertEquals(0, output.getAxiomCount(AxiomType.DECLARATION));
  }

  // --- exclude-duplicate-axioms: on/off --------------------------------------------------------

  @Test
  void excludeDuplicateAxiomsTrue_dropsAnAlreadyAssertedInference() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, ReasonOperation.getDefaultOptions());

    assertEquals(0, output.getAxiomCount(),
        "the only inferable axiom duplicates what's already asserted in the input");
  }

  @Test
  void excludeDuplicateAxiomsFalse_keepsTheReDerivedAssertedAxiom() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, optionsWith("exclude-duplicate-axioms", "false"));

    assertTrue(output.containsAxiom(df.getOWLSubClassOfAxiom(a, b)));
    // 1 logical axiom + declarations for A and B (neither was explicitly declared in the input).
    assertEquals(3, output.getAxiomCount());
    assertEquals(2, output.getAxiomCount(AxiomType.DECLARATION));
  }

  // --- the output ontology never contains the input's own asserted axioms verbatim -----------

  @Test
  void outputOntology_neverContainsInputsOwnAssertedAxioms_evenWhenKeptDueToOtherFlags() throws Exception {
    // "create-new-ontology" semantics: even when we deliberately re-derive an asserted axiom
    // (exclude-duplicate-axioms=false) the *input* ontology itself must remain untouched.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));
    long inputAxiomCountBefore = input.getAxiomCount();

    ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, optionsWith("exclude-duplicate-axioms", "false"));

    assertEquals(inputAxiomCountBefore, input.getAxiomCount(),
        "input ontology must never be mutated by reasoning");
  }

  // --- exclude-tautologies: "structural" and the HermiT-backed "true" mode ---------------------

  /**
   * "D subClassOf owl:Thing" is the textbook structural tautology (superclass is owl:Thing), and
   * with exclude-owl-thing switched off it is the one axiom the reasoner emits for an isolated
   * class - so it is exactly what the structural filter has to catch.
   */
  @Test
  void excludeTautologiesStructural_dropsTheOwlThingTautology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass d = cls(df, "D");
    manager.addAxiom(input, df.getOWLDeclarationAxiom(d));

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("exclude-owl-thing", "false"); // otherwise the axiom never reaches the filter
    options.put("exclude-tautologies", "structural");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    assertEquals(0, output.getAxiomCount(),
        "D subClassOf owl:Thing is structurally tautological and must be filtered");
  }

  /**
   * The same axiom via the other branch: any value other than "false"/"structural" means "use a
   * real reasoner (HermiT over an empty ontology) to decide entailment". A tautology is entailed
   * by the empty ontology by definition, so it must be dropped here too.
   */
  @Test
  void excludeTautologiesTrue_usesTheReasonerAndDropsTheOwlThingTautology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass d = cls(df, "D");
    manager.addAxiom(input, df.getOWLDeclarationAxiom(d));

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("exclude-owl-thing", "false");
    options.put("exclude-tautologies", "true");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    assertEquals(0, output.getAxiomCount(),
        "the HermiT tautology checker must recognise D subClassOf owl:Thing as entailed by nothing");
  }

  /**
   * Class assertions of a named class are decided without the reasoner: only an owl:Thing one is
   * a tautology; the type an individual has from a subclass is kept.
   */
  @Test
  void excludeTautologiesTrue_dropsOnlyTheOwlThingClassAssertion() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLNamedIndividual x = df.getOWLNamedIndividual(IRI.create(NS + "x"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(input, df.getOWLClassAssertionAxiom(a, x));

    Map<String, String> options = optionsWith("axiom-generators", "classassertion");
    options.put("include-indirect", "true");
    options.put("exclude-owl-thing", "false");
    options.put("exclude-tautologies", "true");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    assertTrue(output.containsAxiom(df.getOWLClassAssertionAxiom(b, x)),
        "B(x) follows from the input and is no tautology");
    assertFalse(output.containsAxiom(df.getOWLClassAssertionAxiom(df.getOWLThing(), x)),
        "owl:Thing(x) is a tautology and must be filtered");
  }

  @Test
  void excludeTautologiesFalse_keepsANonTautologicalInference() throws Exception {
    // Control for the two tests above: with the filter off, a genuine (non-tautological)
    // inference is of course still kept - the filter is not just dropping everything.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(b, c));

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("include-indirect", "true");
    options.put("exclude-tautologies", "structural");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    assertTrue(output.containsAxiom(df.getOWLSubClassOfAxiom(a, c)),
        "A subClassOf C says something about the ontology and is not a tautology");
  }

  // --- exclude-external-entities ----------------------------------------------------------------

  /**
   * The input signature is taken with imports INCLUDED, so entities from imported ontologies are
   * <em>not</em> external either - which leaves the OWL built-ins as the entities this filter can
   * actually catch. owl:Thing is not in the signature of an ontology that merely declares D, so
   * "D subClassOf owl:Thing" is the axiom to test with (again with exclude-owl-thing off, so that
   * the owl:Thing filter isn't the thing doing the work).
   */
  @Test
  void excludeExternalEntitiesTrue_dropsAnAxiomReferencingAnEntityOutsideTheInputSignature()
      throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass d = cls(df, "D");
    manager.addAxiom(input, df.getOWLDeclarationAxiom(d));
    assertFalse(input.getSignature().contains(df.getOWLThing()),
        "precondition: owl:Thing is not part of this input's signature");

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("exclude-owl-thing", "false");
    options.put("exclude-external-entities", "true");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    assertEquals(0, output.getAxiomCount(),
        "owl:Thing is outside the input signature, so the axiom must be filtered");
  }

  @Test
  void excludeExternalEntitiesTrue_keepsAxiomsWhoseEntitiesAreAllFromTheInput() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(b, c));

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("include-indirect", "true");
    options.put("exclude-external-entities", "true");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    assertTrue(output.containsAxiom(df.getOWLSubClassOfAxiom(a, c)),
        "A and C both come from the input, so the inference must survive the filter");
  }

  // --- axiom-generators: something other than subclass -----------------------------------------

  /**
   * A disjointness that is entailed but never asserted: A ⊑ B and B is disjoint from C, therefore
   * A is disjoint from C. Driven by HermiT rather than the class-level ELK factory, since ELK
   * (an EL reasoner) does not answer getDisjointClasses queries.
   */
  @Test
  void axiomGeneratorsDisjointclasses_emitsAnEntailedDisjointness() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(input, df.getOWLDisjointClassesAxiom(b, c));

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, new org.semanticweb.HermiT.ReasonerFactory(),
        optionsWith("axiom-generators", "disjointclasses"));

    assertTrue(output.containsAxiom(df.getOWLDisjointClassesAxiom(a, c)),
        "A is disjoint from C because A is a B and B is disjoint from C");
    assertFalse(output.containsAxiom(df.getOWLDisjointClassesAxiom(b, c)),
        "B disjoint C is asserted in the input and should be dropped as a duplicate");
  }

  // --- exclude-duplicate-axioms with annotated asserted axioms ------------------------------

  @Test
  void excludeDuplicates_ignoresAnnotationsOnTheAssertedAxiom() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    // An axiom annotation (e.g. oboInOwl:source) makes the asserted axiom unequal to the
    // plain A ⊑ B the reasoner infers.
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, b, java.util.Set.of(
        df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral("source: curated")))));

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, optionsWith("exclude-duplicate-axioms", "true"));

    assertFalse(output.containsAxiom(df.getOWLSubClassOfAxiom(a, b)),
        "asserted A ⊑ B must count as a duplicate despite its annotation");
  }

  // --- include-indirect with an unsatisfiable class -----------------------------------------

  @Test
  void includeIndirect_unsatisfiableClass_yieldsOnlySubClassOfNothing() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    OWLClass d = cls(df, "D");
    manager.addAxiom(input, df.getOWLDisjointClassesAxiom(a, b));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(c, a));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(c, b)); // C is unsatisfiable
    manager.addAxiom(input, df.getOWLDeclarationAxiom(d));    // unrelated class

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, optionsWith("include-indirect", "true"));

    assertTrue(output.containsAxiom(df.getOWLSubClassOfAxiom(c, df.getOWLNothing())));
    assertFalse(output.containsAxiom(df.getOWLSubClassOfAxiom(c, d)),
        "an unsatisfiable class must not be listed under every other class");
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "true"})
  void unsatisfiableClass_owlNothingIsNotStatedToBeItsOwnSubclass(String includeIndirect)
      throws Exception {
    // OWLAPI's direct generator states C ⊑ owl:Nothing for every unsatisfiable class C, and
    // stated owl:Nothing ⊑ owl:Nothing too.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));
    OWLClass a = cls(df, "A");
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, cls(df, "B")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(a, df.getOWLNothing()));

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, REASONER_FACTORY, optionsWith("include-indirect", includeIndirect));

    assertFalse(output.containsAxiom(
        df.getOWLSubClassOfAxiom(df.getOWLNothing(), df.getOWLNothing())),
        output.axioms().toList().toString());
  }

  @Test
  void reasoner_isDisposedWhenReasoningFails() throws Exception {
    OWLOntology input =
        OWLManager.createOWLOntologyManager().createOntology(IRI.create(NS + "onto"));
    boolean[] disposed = {false};
    OWLReasoner failing = (OWLReasoner) Proxy.newProxyInstance(
        OWLReasoner.class.getClassLoader(), new Class<?>[] {OWLReasoner.class},
        (proxy, method, args) -> {
          if (method.getName().equals("dispose")) {
            disposed[0] = true;
            return null;
          }
          throw new IllegalStateException("reasoning failed");
        });
    OWLReasonerFactory factory = new StructuralReasonerFactory() {
      @Override
      public OWLReasoner createReasoner(OWLOntology ontology) {
        return failing;
      }
    };

    assertThrows(IllegalStateException.class, () -> ReasonOperation.reasonCreateNewOntology(
        input, factory, ReasonOperation.getDefaultOptions()));
    assertTrue(disposed[0]);
  }

  // --- performance: collecting the inferred axioms must stay linear -------------------------

  /**
   * 3,000 individuals in a 10-class chain give 27,000 inferred class assertions. Collecting
   * them used to be quadratic (OWLAPI's InferredOntologyGenerator.fillOntology and an
   * annotation-ignoring duplicate check both scanned all axioms of a type per axiom): about
   * 100 seconds for 5,000 individuals. Linear, this takes well under a second.
   */
  @Test
  @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  void includeIndirect_manyClassAssertions_scalesLinearly() throws Exception {
    int individuals = 3_000;
    int depth = 10;
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));
    for (int d = 0; d + 1 < depth; d++) {
      manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "C" + d), cls(df, "C" + (d + 1))));
    }
    for (int i = 0; i < individuals; i++) {
      manager.addAxiom(input, df.getOWLClassAssertionAxiom(
          cls(df, "C0"), df.getOWLNamedIndividual(IRI.create(NS + "i" + i))));
    }
    Map<String, String> options = optionsWith("axiom-generators", "classassertion");
    options.put("include-indirect", "true");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, REASONER_FACTORY, options);

    // C1..C9 for every individual; C0 is asserted (a duplicate), owl:Thing excluded
    assertEquals(individuals * (depth - 1), output.getAxiomCount(AxiomType.CLASS_ASSERTION));
  }

  @Test
  void elk_logsTheConstructsItIgnores() throws Exception {
    // ELK reports what it ignores at INFO under this logger, which logback.xml lets through
    // (the rest of ELK stays at WARN); the cmem plugin shows these lines in the task log.
    ch.qos.logback.classic.Logger incompleteness = (ch.qos.logback.classic.Logger)
        LoggerFactory.getLogger("org.semanticweb.elk.reasoner.completeness.Incompleteness");
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    incompleteness.addAppender(appender);
    try {
      OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
      OWLDataFactory df = manager.getOWLDataFactory();
      OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
      OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
      manager.addAxiom(onto, df.getOWLSubClassOfAxiom(a, df.getOWLClass(IRI.create(NS + "B"))));
      manager.addAxiom(onto, df.getOWLHasKeyAxiom(a,
          df.getOWLObjectProperty(IRI.create(NS + "p"))));

      ReasonOperation.reasonCreateNewOntology(
          onto, new ElkReasonerFactory(), ReasonOperation.getDefaultOptions());

      assertTrue(appender.list.stream()
              .anyMatch(e -> e.getFormattedMessage().contains("occurrences of HasKey")),
          appender.list.toString());
    } finally {
      incompleteness.detachAppender(appender);
    }
    assertFalse(LoggerFactory.getLogger("org.semanticweb.elk.reasoner").isInfoEnabled(),
        "the rest of ELK stays at WARN");
  }

  // --- errors of the reasoner in an axiom generator ------------------------------------------

  /** ELK, except that getObjectPropertyValues throws the given exception. */
  private static OWLReasonerFactory failingPropertyValues(RuntimeException error) {
    InvocationHandler reasonerFactory = (proxy, method, args) -> {
      Object result = invoke(REASONER_FACTORY, method, args);
      if (!(result instanceof OWLReasoner)) {
        return result;
      }
      OWLReasoner reasoner = (OWLReasoner) result;
      return Proxy.newProxyInstance(OWLReasoner.class.getClassLoader(),
          new Class<?>[] {OWLReasoner.class}, (p, m, a) -> {
            if (m.getName().equals("getObjectPropertyValues")) {
              throw error;
            }
            return invoke(reasoner, m, a);
          });
    };
    return (OWLReasonerFactory) Proxy.newProxyInstance(OWLReasonerFactory.class.getClassLoader(),
        new Class<?>[] {OWLReasonerFactory.class}, reasonerFactory);
  }

  private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
    try {
      return method.invoke(target, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }

  /** x of type A with A ⊑ B, and a property assertion x p y. */
  private static OWLOntology individualsWithPropertyAssertion() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));
    OWLNamedIndividual x = df.getOWLNamedIndividual(IRI.create(NS + "x"));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    manager.addAxiom(input, df.getOWLClassAssertionAxiom(cls(df, "A"), x));
    manager.addAxiom(input, df.getOWLObjectPropertyAssertionAxiom(
        df.getOWLObjectProperty(IRI.create(NS + "p")), x,
        df.getOWLNamedIndividual(IRI.create(NS + "y"))));
    return input;
  }

  @Test
  void errorOfTheReasonerInAGenerator_failsTheRun() throws Exception {
    OWLOntology input = individualsWithPropertyAssertion();
    IllegalStateException e = assertThrows(IllegalStateException.class,
        () -> ReasonOperation.reasonCreateNewOntology(input,
            failingPropertyValues(new IllegalStateException("broken")),
            optionsWith("axiom-generators", "ClassAssertion PropertyAssertion")));
    assertTrue(e.getMessage().contains("Property assertions"), e.getMessage());
    assertTrue(e.getMessage().contains("broken"), e.getMessage());
  }

  @Test
  void generatorTheReasonerDoesNotSupport_isSkipped() throws Exception {
    OWLOntology input = individualsWithPropertyAssertion();
    // B(x) is an indirect type of x
    Map<String, String> options = optionsWith("axiom-generators", "ClassAssertion PropertyAssertion");
    options.put("include-indirect", "true");
    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input,
        failingPropertyValues(new UnsupportedOperationException()), options);
    assertEquals(1, output.getAxiomCount(AxiomType.CLASS_ASSERTION), output.toString());
    assertEquals(0, output.getAxiomCount(AxiomType.OBJECT_PROPERTY_ASSERTION), output.toString());
  }
}

