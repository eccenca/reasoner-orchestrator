package com.eccenca.reasoner.orchestrator.util;

import org.eclipse.rdf4j.model.BNode;
import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Model;
import org.eclipse.rdf4j.model.Resource;
import org.eclipse.rdf4j.model.Statement;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.model.ValueFactory;
import org.eclipse.rdf4j.model.impl.LinkedHashModel;
import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
import org.eclipse.rdf4j.model.util.Models;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.Rio;
import org.eclipse.rdf4j.rio.helpers.StatementCollector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for {@link Skolemizer}. */
class SkolemizerTest {

  private static final String OWL = "http://www.w3.org/2002/07/owl#";
  private static final String RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";

  /** A ⊑ ∃p.B and C ⊑ ∃p.B as OWLAPI writes them: one restriction blank node per axiom. */
  private static final String TWO_RESTRICTIONS = String.join("\n",
      "<http://ex.org/A> <http://www.w3.org/2000/01/rdf-schema#subClassOf> _:r1 .",
      "_:r1 <http://www.w3.org/1999/02/22-rdf-syntax-ns#type> <" + OWL + "Restriction> .",
      "_:r1 <" + OWL + "onProperty> <http://ex.org/p> .",
      "_:r1 <" + OWL + "someValuesFrom> <http://ex.org/B> .",
      "<http://ex.org/C> <http://www.w3.org/2000/01/rdf-schema#subClassOf> _:r2 .",
      "_:r2 <http://www.w3.org/1999/02/22-rdf-syntax-ns#type> <" + OWL + "Restriction> .",
      "_:r2 <" + OWL + "onProperty> <http://ex.org/p> .",
      "_:r2 <" + OWL + "someValuesFrom> <http://ex.org/B> .",
      "");

  /** A ⊑ ∃p.(B ⊓ C): restriction -> intersection -> two RDF list cells. */
  private static final String NESTED = String.join("\n",
      "<http://ex.org/A> <http://www.w3.org/2000/01/rdf-schema#subClassOf> _:r .",
      "_:r <" + RDF + "type> <" + OWL + "Restriction> .",
      "_:r <" + OWL + "onProperty> <http://ex.org/p> .",
      "_:r <" + OWL + "someValuesFrom> _:i .",
      "_:i <" + RDF + "type> <" + OWL + "Class> .",
      "_:i <" + OWL + "intersectionOf> _:l1 .",
      "_:l1 <" + RDF + "first> <http://ex.org/B> .",
      "_:l1 <" + RDF + "rest> _:l2 .",
      "_:l2 <" + RDF + "first> <http://ex.org/C> .",
      "_:l2 <" + RDF + "rest> <" + RDF + "nil> .",
      "");

  private static final ValueFactory VF = SimpleValueFactory.getInstance();

  private static Model parse(String nt) throws Exception {
    return Rio.parse(new StringReader(nt), "", RDFFormat.NTRIPLES);
  }

  private static Set<IRI> skolemIris(Model model, String base) {
    return model.stream()
        .flatMap(st -> java.util.stream.Stream.of(st.getSubject(), st.getObject()))
        .filter(v -> v instanceof IRI && v.stringValue().startsWith(base))
        .map(v -> (IRI) v)
        .collect(Collectors.toSet());
  }

  /** Turns skolem IRIs back into blank nodes, to compare with the original model. */
  private static Model deskolemize(Model model, String base) {
    Map<Value, BNode> bnodes = new HashMap<>();
    Model result = new LinkedHashModel();
    for (Statement st : model) {
      result.add((Resource) back(st.getSubject(), base, bnodes), st.getPredicate(),
          back(st.getObject(), base, bnodes));
    }
    return result;
  }

  private static Value back(Value v, String base, Map<Value, BNode> bnodes) {
    if (v instanceof IRI && v.stringValue().startsWith(base)) {
      return bnodes.computeIfAbsent(v, k -> VF.createBNode());
    }
    return v;
  }

  // --- UUID version 5 -------------------------------------------------------------------------

  @Test
  void uuid5_matchesReferenceImplementation() {
    // Reference values from Python's uuid.uuid5.
    assertEquals(UUID.fromString("fdb420ba-c7a0-5bc0-b348-39fd508cc82c"),
        Skolemizer.uuid5(Skolemizer.NAMESPACE_URL, "https://example.org/x"));
    assertEquals(UUID.fromString("b4971758-d8b5-5cae-b898-55e5df380a78"), Skolemizer.NAMESPACE);
    assertEquals(UUID.fromString("acc09490-def2-5af3-b455-484501439fb1"),
        Skolemizer.uuid5(Skolemizer.NAMESPACE, "v1:test"));
  }

  // --- replacing blank nodes --------------------------------------------------------------------

  @Test
  void noBlankNodesRemain_andNothingIsLost() throws Exception {
    Model original = parse(TWO_RESTRICTIONS);
    Model result = new Skolemizer(null, null).skolemize(original);

    assertTrue(result.stream().noneMatch(
        st -> st.getSubject() instanceof BNode || st.getObject() instanceof BNode));
    assertEquals(original.size(), result.size());
    assertTrue(Models.isomorphic(original, deskolemize(result, Skolemizer.DEFAULT_BASE)));
  }

  @Test
  void irisAreUuidsUnderTheBase() throws Exception {
    String base = "https://ns.example.org/.well-known/genid/";
    Model result = new Skolemizer(base, null).skolemize(parse(TWO_RESTRICTIONS));

    Set<IRI> iris = skolemIris(result, base);
    assertEquals(2, iris.size());
    for (IRI iri : iris) {
      UUID uuid = UUID.fromString(iri.stringValue().substring(base.length()));
      assertEquals(5, uuid.version());
    }
  }

  @Test
  void irisAreStableAcrossRunsAndBlankNodeLabels() throws Exception {
    Model first = new Skolemizer(null, "g").skolemize(parse(TWO_RESTRICTIONS));
    Model relabelled = new Skolemizer(null, "g").skolemize(
        parse(TWO_RESTRICTIONS.replace("_:r1", "_:x9").replace("_:r2", "_:x3")));
    assertEquals(first, relabelled);
  }

  @Test
  void sameContentUnderDifferentSubjects_getsDifferentIris() throws Exception {
    // _:r1 and _:r2 have identical content but are referenced from A and C respectively.
    Model result = new Skolemizer(null, null).skolemize(parse(TWO_RESTRICTIONS));
    assertEquals(2, skolemIris(result, Skolemizer.DEFAULT_BASE).size());
  }

  @Test
  void sameContentAndContext_isMergedIntoDuplicateTriples() throws Exception {
    String twice = TWO_RESTRICTIONS.replace("<http://ex.org/C>", "<http://ex.org/A>");
    Model result = new Skolemizer(null, null).skolemize(parse(twice));
    assertEquals(1, skolemIris(result, Skolemizer.DEFAULT_BASE).size());
    assertEquals(4, result.size(), "the two copies collapse into one");
  }

  @Test
  void differentScopes_getDifferentIris() throws Exception {
    Set<IRI> a = skolemIris(new Skolemizer(null, "graph-a").skolemize(parse(TWO_RESTRICTIONS)),
        Skolemizer.DEFAULT_BASE);
    Set<IRI> b = skolemIris(new Skolemizer(null, "graph-b").skolemize(parse(TWO_RESTRICTIONS)),
        Skolemizer.DEFAULT_BASE);
    assertTrue(java.util.Collections.disjoint(a, b));
  }

  @Test
  void nestedBlankNodes_areReplacedConsistently() throws Exception {
    // A ⊑ ∃p.(B ⊓ C): restriction -> intersection -> two RDF list cells, 4 blank nodes.
    Model original = Rio.parse(new StringReader(String.join("\n",
        "@prefix owl: <" + OWL + "> .",
        "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
        "<http://ex.org/A> rdfs:subClassOf [ a owl:Restriction ; owl:onProperty <http://ex.org/p> ;",
        "  owl:someValuesFrom [ a owl:Class ;",
        "    owl:intersectionOf ( <http://ex.org/B> <http://ex.org/C> ) ] ] .",
        "")), "", RDFFormat.TURTLE);
    Model result = new Skolemizer(null, null).skolemize(original);

    assertTrue(Models.isomorphic(original, deskolemize(result, Skolemizer.DEFAULT_BASE)));
    assertEquals(4, skolemIris(result, Skolemizer.DEFAULT_BASE).size());
  }

  @Test
  void irisDoNotChangeWithoutANewVersionPrefix() throws Exception {
    // Computed by version 0.0.3. A change of the implementation must not change the IRIs,
    // unless it also changes the version prefix of the hashed names.
    String expected = NESTED
        .replace("_:r", "<urn:uuid:4f4a26e1-ee4e-5ccf-bebd-f876b8352f10>")
        .replace("_:i", "<urn:uuid:cb9a73e9-8a1a-5ec0-b99b-23a6803b5dd5>")
        .replace("_:l1", "<urn:uuid:ca5c5121-efb4-52c9-94f7-aa8993d672ff>")
        .replace("_:l2", "<urn:uuid:097ed951-05bd-588a-9e66-c951397fb652>");
    assertEquals(parse(expected), new Skolemizer(null, "g").skolemize(parse(NESTED)));
  }

  @Test
  void cycleOfBlankNodes_getsRandomIrisWithoutLosingTriples() throws Exception {
    Model original = parse(String.join("\n",
        "_:a <http://ex.org/knows> _:b .",
        "_:b <http://ex.org/knows> _:a .",
        ""));
    Model result = new Skolemizer(null, null).skolemize(original);

    assertEquals(2, result.size());
    assertTrue(Models.isomorphic(original, deskolemize(result, Skolemizer.DEFAULT_BASE)));
  }

  @Test
  void blankNodesInDifferentCycles_doNotGetTheSameIri() throws Exception {
    // _:b1 and _:b2 differ only in the cycles they are in.
    String nt = String.join("\n",
        "_:a1 <http://ex.org/knows> _:b1 .",
        "_:b1 <http://ex.org/knows> _:a1 .",
        "_:a1 <http://ex.org/likes> <http://ex.org/x> .",
        "_:a2 <http://ex.org/knows> _:b2 .",
        "_:b2 <http://ex.org/knows> _:a2 .",
        "_:a2 <http://ex.org/likes> <http://ex.org/y> .",
        "");
    // Whether they got the same IRI used to depend on the order they were visited in, i.e. on
    // the blank node labels, which differ in each parse.
    for (int i = 0; i < 20; i++) {
      Model original = parse(nt);
      Model result = new Skolemizer(null, null).skolemize(original);
      assertTrue(Models.isomorphic(original, deskolemize(result, Skolemizer.DEFAULT_BASE)),
          result.toString());
    }
  }

  // --- serialized documents ---------------------------------------------------------------------

  // --- streaming two-pass variant -------------------------------------------------------------

  @TempDir
  Path tmp;

  /** Streams the N-Triples through the two-pass skolemizer and parses the result. */
  private Model streamed(Skolemizer skolemizer, String nt, RDFFormat format) throws Exception {
    Path in = tmp.resolve("in.nt");
    Files.writeString(in, nt);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    skolemizer.skolemize(in, out, format, Map.of("owl", OWL));
    String document = out.toString(StandardCharsets.UTF_8);
    assertFalse(document.contains("_:"), document);
    return Rio.parse(new StringReader(document), "", format);
  }

  @ParameterizedTest
  @EnumSource(names = {"NTRIPLES", "TURTLE", "RDFXML"}, value = Format.class)
  void streaming_givesTheSameGraphAsTheModelVariant(Format format) throws Exception {
    String nested = TWO_RESTRICTIONS + String.join("\n",
        "<http://ex.org/E> <http://www.w3.org/2000/01/rdf-schema#subClassOf> _:n .",
        "_:n <" + OWL + "someValuesFrom> _:m .",
        "_:m <" + OWL + "intersectionOf> _:l1 .",
        "_:l1 <http://www.w3.org/1999/02/22-rdf-syntax-ns#first> <http://ex.org/B> .",
        "_:l1 <http://www.w3.org/1999/02/22-rdf-syntax-ns#rest> "
            + "<http://www.w3.org/1999/02/22-rdf-syntax-ns#nil> .",
        "<http://ex.org/plain> <http://ex.org/p> \"no blank node\" .",
        "");
    Skolemizer skolemizer = new Skolemizer("https://ns.example.org/.well-known/genid/", "g");

    Model expected = skolemizer.skolemize(parse(nested));
    // Identical IRIs, not just an isomorphic graph: the result contains no blank nodes.
    assertEquals(expected, streamed(skolemizer, nested, format.rdf));
  }

  @Test
  void streaming_writesMergedTriplesOnce() throws Exception {
    String twice = TWO_RESTRICTIONS.replace("<http://ex.org/C>", "<http://ex.org/A>");
    Path in = tmp.resolve("in.nt");
    Files.writeString(in, twice);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new Skolemizer(null, null).skolemize(in, out, RDFFormat.NTRIPLES, Map.of());
    long lines = out.toString(StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank()).count();
    assertEquals(4, lines, "the two copies of the restriction collapse into one");
  }

  @Test
  void handler_passesTriplesWithoutBlankNodesOnAtOnce_andTheOthersOnFinish() throws Exception {
    Statement plain = VF.createStatement(VF.createIRI("http://ex.org/plain"),
        VF.createIRI("http://ex.org/p"), VF.createLiteral("no blank node"));
    StatementCollector collected = new StatementCollector();
    Skolemizer.Handler handler = new Skolemizer(null, null).handler(collected, Map.of());

    handler.startRDF();
    for (Statement st : parse(TWO_RESTRICTIONS)) {
      handler.handleStatement(st);
    }
    handler.handleStatement(plain);
    handler.endRDF();
    assertEquals(java.util.List.of(plain), collected.getStatements(),
        "only the triple without a blank node is written before finish()");

    handler.finish();
    Model expected = new Skolemizer(null, null).skolemize(parse(TWO_RESTRICTIONS));
    expected.add(plain);
    assertEquals(expected, new LinkedHashModel(collected.getStatements()));
  }

  @Test
  void streaming_cycle_keepsAllTriples() throws Exception {
    String cycle = "_:a <http://ex.org/knows> _:b .\n_:b <http://ex.org/knows> _:a .\n";
    Model result = streamed(new Skolemizer(null, null), cycle, RDFFormat.NTRIPLES);
    assertTrue(Models.isomorphic(parse(cycle), deskolemize(result, Skolemizer.DEFAULT_BASE)));
  }

  @Test
  void longList_doesNotOverflowTheStack() throws Exception {
    // An RDF list nests one blank node per element.
    int n = 20000;
    StringBuilder nt = new StringBuilder("<http://ex.org/C> <" + OWL + "oneOf> _:l0 .\n");
    for (int i = 0; i < n; i++) {
      nt.append("_:l" + i + " <" + RDF + "first> <http://ex.org/i" + i + "> .\n");
      nt.append("_:l" + i + " <" + RDF + "rest> "
          + (i + 1 < n ? "_:l" + (i + 1) : "<" + RDF + "nil>") + " .\n");
    }
    Skolemizer skolemizer = new Skolemizer(null, "g");
    Model result = skolemizer.skolemize(parse(nt.toString()));

    assertEquals(2 * n + 1, result.size());
    assertEquals(n, skolemIris(result, Skolemizer.DEFAULT_BASE).size());
    assertEquals(result, streamed(skolemizer, nt.toString(), RDFFormat.NTRIPLES));
  }

  enum Format {
    NTRIPLES(RDFFormat.NTRIPLES), TURTLE(RDFFormat.TURTLE), RDFXML(RDFFormat.RDFXML);

    final RDFFormat rdf;

    Format(RDFFormat rdf) {
      this.rdf = rdf;
    }
  }

  // --- base validation --------------------------------------------------------------------------

  @Test
  void checkBase_acceptsAbsoluteIriPrefixes() {
    Skolemizer.checkBase("urn:uuid:");
    Skolemizer.checkBase("https://ns.example.org/.well-known/genid/");
  }

  @Test
  void checkBase_rejectsRelativeOrInvalidPrefixes() {
    assertThrows(IllegalArgumentException.class, () -> Skolemizer.checkBase("genid/"));
    assertThrows(IllegalArgumentException.class, () -> Skolemizer.checkBase(""));
    assertThrows(IllegalArgumentException.class, () -> Skolemizer.checkBase("http://ex org/"));
  }

  @Test
  void defaultBaseAndNoScope_differFromExplicitScope() throws Exception {
    Set<IRI> none = skolemIris(new Skolemizer(null, null).skolemize(parse(TWO_RESTRICTIONS)),
        Skolemizer.DEFAULT_BASE);
    Set<IRI> scoped = skolemIris(new Skolemizer(null, "g").skolemize(parse(TWO_RESTRICTIONS)),
        Skolemizer.DEFAULT_BASE);
    assertNotEquals(none, scoped);
  }
}
