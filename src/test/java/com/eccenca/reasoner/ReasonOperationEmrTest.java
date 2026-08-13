package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
