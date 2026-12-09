package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.emr.ExpressionMaterializingReasoner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.elk.owlapi.ElkReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.util.InferredAxiomGenerator;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test for the "elk_emr" reasoner end to end, exactly the way ReasonCommand wires
 * it: {@code ReasonerFactoryHelper.getReasonerFactory("elk_emr")} feeding straight into
 * {@link ReasonOperation#reasonCreateNewOntology}. This is what --reasoner elk_emr in the
 * README actually delivers - existential-restriction ("R some C") superclasses that are only
 * entailed indirectly get materialized and surfaced as ordinary SubClassOf axioms in the
 * output, exactly like ROBOT's --reasoner emr.
 */
class ReasonOperationEmrTest {

  private static final String NS = "http://example.org/test#";

  private static OWLClass cls(OWLDataFactory df, String name) {
    return df.getOWLClass(IRI.create(NS + name));
  }

  @Test
  void elkEmr_materializesAnIndirectlyEntailedExistentialRestriction() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass e = cls(df, "E");
    OWLClass e2 = cls(df, "E2");
    OWLClass f = cls(df, "F");
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));

    // E2 SubClassOf (p some F) [asserted]; E SubClassOf E2 [asserted].
    // "E SubClassOf (p some F)" is therefore entailed for E only transitively, through E2 -
    // it is never asserted verbatim, so it should survive exclude-duplicate-axioms (on by
    // default) and show up in the output purely because of EMR materialization.
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(e2, df.getOWLObjectSomeValuesFrom(p, f)));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(e, e2));

    OWLReasonerFactory factory = ReasonerFactoryHelper.getReasonerFactory("elk_emr");

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("include-indirect", "true"); // needed so E's *indirect* ancestor stub surfaces

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(input, factory, options);

    assertTrue(
        output.containsAxiom(df.getOWLSubClassOfAxiom(e, df.getOWLObjectSomeValuesFrom(p, f))),
        "the transitively entailed existential restriction should be materialized for E");

    // E2's own version is identical to what's already literally asserted, so the duplicate
    // filter (on by default) should still catch and drop it even though it came out of EMR.
    assertFalse(
        output.containsAxiom(df.getOWLSubClassOfAxiom(e2, df.getOWLObjectSomeValuesFrom(p, f))),
        "E2's version duplicates an axiom already asserted in the input and should be filtered");
  }

  @Test
  void elkEmr_directOnly_doesNotSurfaceTheIndirectRestriction() throws Exception {
    // Same fixture as above, but WITHOUT include-indirect: the materialized stub sits strictly
    // between Mid and the restriction for E's ancestor chain, so with direct=true (the default)
    // it must not appear for E.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));

    OWLClass e = cls(df, "E");
    OWLClass e2 = cls(df, "E2");
    OWLClass f = cls(df, "F");
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));

    manager.addAxiom(input, df.getOWLSubClassOfAxiom(e2, df.getOWLObjectSomeValuesFrom(p, f)));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(e, e2));

    OWLReasonerFactory factory = ReasonerFactoryHelper.getReasonerFactory("elk_emr");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        input, factory, ReasonOperation.getDefaultOptions());

    assertFalse(
        output.containsAxiom(df.getOWLSubClassOfAxiom(e, df.getOWLObjectSomeValuesFrom(p, f))),
        "direct-only mode should not surface an ancestor restriction reachable only via E2");
  }

  /**
   * The EMR wrapper answers as if there were no helper classes, also after materializing: the
   * axiom generators give the same axioms as with plain ELK, whether they run before or after.
   * Z's only named superclass is the domain D of p, above the helper class for "p some X".
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void elkEmr_afterMaterializing_answersAsWithoutHelperClasses(boolean direct) throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology input = manager.createOntology(IRI.create(NS + "onto"));
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLClassExpression pSomeX = df.getOWLObjectSomeValuesFrom(p, cls(df, "X"));
    manager.addAxiom(input, df.getOWLObjectPropertyDomainAxiom(p, cls(df, "D")));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "Z"), pSomeX));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "Y"), cls(df, "Z")));
    manager.addAxiom(input, df.getOWLEquivalentClassesAxiom(cls(df, "E"),
        df.getOWLObjectSomeValuesFrom(p, cls(df, "A"))));
    manager.addAxiom(input, df.getOWLSubClassOfAxiom(cls(df, "B"), cls(df, "A")));
    manager.addAxiom(input, df.getOWLClassAssertionAxiom(
        pSomeX, df.getOWLNamedIndividual(IRI.create(NS + "i"))));
    List<InferredAxiomGenerator<? extends OWLAxiom>> gens =
        ReasonerHelper.getInferredAxiomGenerators(
            List.of("subclass", "equivalentclass", "classassertion"), direct);

    Set<OWLAxiom> expected = new HashSet<>();
    OWLReasoner elk = new ElkReasonerFactory().createReasoner(input);
    gens.forEach(gen -> expected.addAll(gen.createAxioms(df, elk)));
    elk.dispose();
    ExpressionMaterializingReasoner emr = (ExpressionMaterializingReasoner)
        ReasonerFactoryHelper.getReasonerFactory("elk_emr").createReasoner(input);
    emr.materializeExpressions();
    Set<OWLAxiom> actual = new HashSet<>();
    gens.forEach(gen -> actual.addAll(gen.createAxioms(df, emr)));
    emr.dispose();

    assertTrue(expected.contains(df.getOWLSubClassOfAxiom(cls(df, "Z"), cls(df, "D"))),
        expected.toString());
    assertEquals(expected, actual);
  }

  /**
   * In the cmem plugin the input is the data graph, which imports the ontology with the class
   * axioms. Classes that only occur in the import must be fillers of the materialized
   * expressions too.
   */
  @Test
  void elkEmr_materializesExpressionsOverClassesFromImports() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    IRI vocabIri = IRI.create(NS + "vocab");
    OWLOntology vocab = manager.createOntology(vocabIri);
    OWLOntology data = manager.createOntology(IRI.create(NS + "data"));
    manager.applyChange(new AddImport(data, df.getOWLImportsDeclaration(vocabIri)));

    OWLClass a = cls(df, "A");
    OWLClass b = cls(df, "B");
    OWLClass c = cls(df, "C");
    OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(NS + "p"));
    manager.addAxiom(vocab, df.getOWLSubClassOfAxiom(a, b));
    manager.addAxiom(vocab, df.getOWLSubClassOfAxiom(b, df.getOWLObjectSomeValuesFrom(p, c)));
    manager.addAxiom(data, df.getOWLClassAssertionAxiom(
        a, df.getOWLNamedIndividual(IRI.create(NS + "x"))));

    Map<String, String> options = new HashMap<>(ReasonOperation.getDefaultOptions());
    options.put("include-indirect", "true");

    OWLOntology output = ReasonOperation.reasonCreateNewOntology(
        data, ReasonerFactoryHelper.getReasonerFactory("elk_emr"), options);

    assertTrue(output.containsAxiom(
        df.getOWLSubClassOfAxiom(a, df.getOWLObjectSomeValuesFrom(p, c))),
        "A SubClassOf p some C, with B, C and p only in the imported ontology");
  }

  /**
   * EMR creates a helper class per class and materialized property. Properties used only
   * between individuals can't occur in an inferred existential, so they get none.
   */
  @Test
  void tboxObjectProperties_leavesOutPropertiesUsedOnlyInAssertions() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    IRI vocabIri = IRI.create(NS + "vocab");
    OWLOntology vocab = manager.createOntology(vocabIri);
    OWLOntology data = manager.createOntology(IRI.create(NS + "data"));
    manager.applyChange(new AddImport(data, df.getOWLImportsDeclaration(vocabIri)));

    OWLObjectProperty inClassAxiom = df.getOWLObjectProperty(IRI.create(NS + "p"));
    OWLObjectProperty inPropertyAxiom = df.getOWLObjectProperty(IRI.create(NS + "q"));
    OWLObjectProperty superProperty = df.getOWLObjectProperty(IRI.create(NS + "r"));
    OWLObjectProperty onlyInData = df.getOWLObjectProperty(IRI.create(NS + "d"));
    manager.addAxiom(vocab, df.getOWLSubClassOfAxiom(
        cls(df, "A"), df.getOWLObjectSomeValuesFrom(inClassAxiom, cls(df, "B"))));
    manager.addAxiom(vocab, df.getOWLSubObjectPropertyOfAxiom(inPropertyAxiom, superProperty));
    manager.addAxiom(data, df.getOWLObjectPropertyAssertionAxiom(onlyInData,
        df.getOWLNamedIndividual(IRI.create(NS + "x")),
        df.getOWLNamedIndividual(IRI.create(NS + "y"))));

    assertEquals(Set.of(inClassAxiom, inPropertyAxiom, superProperty),
        ReasonOperation.tboxObjectProperties(data));
  }
}
