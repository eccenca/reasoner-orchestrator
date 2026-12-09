package com.eccenca.reasoner.orchestrator;

import com.eccenca.reasoner.orchestrator.util.IOHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLOntology;

import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import static com.eccenca.reasoner.orchestrator.CliTestSupport.CHAIN_TTL;
import static com.eccenca.reasoner.orchestrator.CliTestSupport.NS;
import static com.eccenca.reasoner.orchestrator.CliTestSupport.concat;
import static com.eccenca.reasoner.orchestrator.CliTestSupport.lines;
import static com.eccenca.reasoner.orchestrator.CliTestSupport.subClassOfThingTriple;
import static com.eccenca.reasoner.orchestrator.CliTestSupport.subClassTriple;
import static com.eccenca.reasoner.orchestrator.CliTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the "reason" command line. {@link ReasonCommand#parse} is tested directly for
 * defaults, aliases and validation; {@link ReasonCommand#run} end to end over real temp files,
 * asserting on the N-Triples it writes. ReasonOperationTest covers the option semantics
 * themselves; these cover the mapping from command-line flags onto those options.
 */
class ReasonCommandTest {

  private static final String[] REQUIRED = {"--input", "in.ttl", "--output", "out.nt"};

  @TempDir
  Path tmp;

  private Path input() throws Exception {
    Path in = tmp.resolve("in.ttl");
    return Files.exists(in) ? in : write(in, CHAIN_TTL);
  }

  /** Runs reason with the given extra args against the chain ontology, returns output lines. */
  private Set<String> reason(String name, String... extraArgs) throws Exception {
    Path out = tmp.resolve(name + ".nt");
    ReasonCommand.run(concat(
        new String[] {"--input", input().toString(), "--output", out.toString()}, extraArgs));
    return lines(out);
  }

  private static ReasonCommand.Options parse(String... extraArgs) {
    return ReasonCommand.parse(concat(REQUIRED, extraArgs));
  }

  private static IllegalArgumentException parseError(String... extraArgs) {
    return assertThrows(IllegalArgumentException.class, () -> parse(extraArgs));
  }

  // --- parse: defaults and aliases ----------------------------------------------------------

  @Test
  void parse_defaults() {
    ReasonCommand.Options o = parse();
    assertEquals("in.ttl", o.inputPath);
    assertEquals("out.nt", o.outputPath);
    assertEquals("elk", o.reasonerName);
    assertEquals("subclass", o.axiomGenerators);
    assertFalse(o.includeIndirect);
    assertTrue(o.excludeDuplicateAxioms);
    assertTrue(o.excludeOwlThing);
    assertEquals("false", o.excludeTautologies);
    assertFalse(o.excludeExternalEntities);
    assertNull(o.catalogPath);
    assertFalse(o.reduce);
    assertEquals("elk", o.effectiveReduceReasonerName());
  }

  @Test
  void parse_shortAliases() {
    ReasonCommand.Options o = ReasonCommand.parse(
        new String[] {"-i", "a.ttl", "-r", "hermit", "-A", "equivalentclass", "-o", "b.nt"});
    assertEquals("a.ttl", o.inputPath);
    assertEquals("hermit", o.reasonerName);
    assertEquals("equivalentclass", o.axiomGenerators);
    assertEquals("b.nt", o.outputPath);
  }

  @Test
  void parse_legacyReasonMarkerFlag_isAccepted() {
    assertEquals("in.ttl", parse("--reason").inputPath);
  }

  @Test
  void parse_axiomGenerators_separateArgumentsAndOneQuotedArgumentAreEquivalent() {
    assertEquals("ClassAssertion PropertyAssertion",
        parse("--axiom-generators", "ClassAssertion", "PropertyAssertion").axiomGenerators);
    assertEquals("ClassAssertion PropertyAssertion",
        parse("--axiom-generators", "ClassAssertion PropertyAssertion").axiomGenerators);
  }

  @Test
  void parse_axiomGenerators_stopsAtNextFlag() {
    ReasonCommand.Options o = parse("-A", "subclass", "classassertion", "--include-indirect");
    assertEquals("subclass classassertion", o.axiomGenerators);
    assertTrue(o.includeIndirect);
  }

  // --- parse: booleans ----------------------------------------------------------------------

  @Test
  void parse_booleanFlags_bareMeansTrue() {
    ReasonCommand.Options o = parse("--include-indirect", "--exclude-external-entities",
        "--reduce", "--local-imports-only");
    assertTrue(o.includeIndirect);
    assertTrue(o.excludeExternalEntities);
    assertTrue(o.reduce);
    assertTrue(o.localImportsOnly);
  }

  @Test
  void parse_booleanFlags_explicitValuesAreCaseInsensitive() {
    ReasonCommand.Options o = parse("--include-indirect", "TRUE",
        "--exclude-duplicate-axioms", "false", "--exclude-owl-thing", "False");
    assertTrue(o.includeIndirect);
    assertFalse(o.excludeDuplicateAxioms);
    assertFalse(o.excludeOwlThing);
  }

  @Test
  void parse_booleanFlag_nonBooleanValue_isRejected() {
    assertEquals("Invalid value for --include-indirect: \"yes\" (expected true or false, "
        + "or no value)", parseError("--include-indirect", "yes").getMessage());
  }

  // --- parse: --exclude-tautologies ---------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"true", "all", "ALL"})
  void parse_excludeTautologies_allIsTrue(String value) {
    assertEquals("true", parse("--exclude-tautologies", value).excludeTautologies);
  }

  @Test
  void parse_excludeTautologies_structural() {
    assertEquals("structural", parse("--exclude-tautologies", "Structural").excludeTautologies);
  }

  @Test
  void parse_excludeTautologies_unknownValue_isRejected() {
    assertTrue(parseError("--exclude-tautologies", "maybe").getMessage()
        .startsWith("Invalid value for --exclude-tautologies: \"maybe\""));
  }

  @Test
  void parse_excludeTautologies_requiresValue() {
    assertEquals("Missing value for --exclude-tautologies",
        parseError("--exclude-tautologies").getMessage());
  }

  // --- parse: --reduce-reasoner -------------------------------------------------------------

  @Test
  void parse_reduceReasoner_overridesReasonerForReduceStep() {
    ReasonCommand.Options o = parse("--reasoner", "elk", "--reduce", "--reduce-reasoner", "hermit");
    assertEquals("elk", o.reasonerName);
    assertEquals("hermit", o.effectiveReduceReasonerName());
  }

  @Test
  void parse_withoutReduceReasoner_reduceReusesReasoner() {
    assertEquals("jfact", parse("--reasoner", "jfact", "--reduce").effectiveReduceReasonerName());
  }

  @Test
  void parse_reduceReasonerWithoutReduce_isRejected() {
    assertEquals("--reduce-reasoner requires --reduce",
        parseError("--reduce-reasoner", "hermit").getMessage());
    assertEquals("--reduce-reasoner requires --reduce",
        parseError("--reduce", "false", "--reduce-reasoner", "hermit").getMessage());
  }

  // Before the input (here a file that doesn't exist) is loaded, which can take long.
  @Test
  void parse_unknownReasoner_isRejected() {
    assertTrue(parseError("--reasoner", "nope").getMessage().startsWith("Unknown reasoner: nope"));
    assertTrue(parseError("--reduce", "--reduce-reasoner", "nope").getMessage()
        .startsWith("Unknown reasoner: nope"));
  }

  // --- parse: errors ------------------------------------------------------------------------

  @Test
  void parse_unknownFlag_isRejected() {
    assertEquals("Unknown argument: --include-indirekt",
        parseError("--include-indirekt", "true").getMessage());
  }

  @Test
  void parse_missingInput_isRejected() {
    assertEquals("--input is required", assertThrows(IllegalArgumentException.class,
        () -> ReasonCommand.parse(new String[] {"--output", "o.nt"})).getMessage());
  }

  @Test
  void parse_missingOutput_isRejected() {
    assertEquals("--output is required", assertThrows(IllegalArgumentException.class,
        () -> ReasonCommand.parse(new String[] {"--input", "i.ttl"})).getMessage());
  }

  @Test
  void parse_flagWithoutValue_isRejected() {
    assertEquals("Missing value for --input", assertThrows(IllegalArgumentException.class,
        () -> ReasonCommand.parse(new String[] {"--output", "o.nt", "--input"})).getMessage());
  }

  // --- run: end to end ----------------------------------------------------------------------

  @Test
  void run_defaults_directSubclassOnly_producesNothingNew() throws Exception {
    // Defaults: elk, subclass, direct only, duplicates and owl:Thing excluded.
    assertTrue(reason("defaults").isEmpty());
  }

  @Test
  void run_includeIndirect_addsImpliedEdge() throws Exception {
    assertEquals(Set.of(subClassTriple("A", "C")), reason("indirect", "--include-indirect"));
  }

  @Test
  void run_shortAndLongForms_giveSameOutput() throws Exception {
    Path in = input();
    Path outLong = tmp.resolve("long.nt");
    Path outShort = tmp.resolve("short.nt");

    ReasonCommand.run(new String[] {"--input", in.toString(), "--reasoner", "hermit",
        "--axiom-generators", "subclass", "--include-indirect", "true",
        "--output", outLong.toString()});
    ReasonCommand.run(new String[] {"-i", in.toString(), "-r", "hermit",
        "-A", "subclass", "--include-indirect", "true",
        "-o", outShort.toString()});

    assertEquals(Set.of(subClassTriple("A", "C")), lines(outLong));
    assertEquals(lines(outLong), lines(outShort));
  }

  /** With duplicates kept and indirect included, the output holds A⊑B, B⊑C and redundant A⊑C. */
  private static final String[] REDUNDANT_OUTPUT =
      {"--include-indirect", "--exclude-duplicate-axioms", "false"};

  @Test
  void run_excludeTautologiesAll_dropsTheOwlThingEdge() throws Exception {
    // With owl:Thing no longer filtered, C ⊑ owl:Thing (a tautology) shows up - unless
    // tautologies are excluded ("all", as the cmem plugin passes; the other modes are covered in
    // ReasonOperationTest).
    assertTrue(reason("taut-false", "--exclude-owl-thing", "false",
        "--exclude-tautologies", "false").contains(subClassOfThingTriple("C")));
    assertFalse(reason("taut-all", "--exclude-owl-thing", "false",
        "--exclude-tautologies", "all").contains(subClassOfThingTriple("C")));
  }

  @Test
  void run_reduce_removesTheRedundantEdge() throws Exception {
    assertEquals(
        Set.of(subClassTriple("A", "B"), subClassTriple("B", "C"), subClassTriple("A", "C")),
        reason("no-reduce", REDUNDANT_OUTPUT));
    assertEquals(Set.of(subClassTriple("A", "B"), subClassTriple("B", "C")),
        reason("reduce", concat(REDUNDANT_OUTPUT, new String[] {"--reduce"})));
  }

  @Test
  void run_reduce_takesTheInputsAssertedEdgesIntoAccount() throws Exception {
    // As the cmem plugin calls it: duplicates excluded, so the output only has the inferred
    // A⊑C, which is redundant given the asserted A⊑B and B⊑C (ROBOT: reason, reduce, unmerge).
    assertEquals(Set.of(subClassTriple("A", "C")), reason("indirect", "--include-indirect"));
    assertEquals(Set.of(), reason("indirect-reduce", "--include-indirect", "--reduce"));
  }

  @Test
  void run_unknownReasoner_isRejected() {
    assertThrows(IllegalArgumentException.class, () -> reason("bad-reasoner", "--reasoner", "nope"));
  }

  @Test
  void run_missingCatalogFile_isRejected() {
    FileNotFoundException e = assertThrows(FileNotFoundException.class,
        () -> reason("no-catalog", "--catalog", tmp.resolve("does-not-exist.xml").toString()));
    assertTrue(e.getMessage().startsWith("Catalog file not found"), e.getMessage());
  }

  private static final String RDF_TYPE = "<http://www.w3.org/1999/02/22-rdf-syntax-ns#type>";

  /**
   * Writes the plugin-style fixture: N-Triples data whose vocabulary (A ⊑ B, p ⊑ q) comes in
   * through an owl:imports resolved by the catalog. Returns the catalog path.
   */
  private Path pluginFixture() throws Exception {
    String owl = "http://www.w3.org/2002/07/owl#";
    String rdfs = "http://www.w3.org/2000/01/rdf-schema#";
    write(tmp.resolve("vocab.nt"), String.join("\n",
        "<http://example.org/vocab> " + RDF_TYPE + " <" + owl + "Ontology> .",
        "<" + NS + "A> " + RDF_TYPE + " <" + owl + "Class> .",
        "<" + NS + "B> " + RDF_TYPE + " <" + owl + "Class> .",
        "<" + NS + "A> <" + rdfs + "subClassOf> <" + NS + "B> .",
        "<" + NS + "p> " + RDF_TYPE + " <" + owl + "ObjectProperty> .",
        "<" + NS + "q> " + RDF_TYPE + " <" + owl + "ObjectProperty> .",
        "<" + NS + "p> <" + rdfs + "subPropertyOf> <" + NS + "q> .",
        ""));
    write(tmp.resolve("data.nt"), String.join("\n",
        "<http://example.org/data> " + RDF_TYPE + " <" + owl + "Ontology> .",
        "<http://example.org/data> <" + owl + "imports> <http://example.org/vocab> .",
        "<" + NS + "x> " + RDF_TYPE + " <" + owl + "NamedIndividual> .",
        "<" + NS + "y> " + RDF_TYPE + " <" + owl + "NamedIndividual> .",
        "<" + NS + "x> " + RDF_TYPE + " <" + NS + "A> .",
        "<" + NS + "x> <" + NS + "p> <" + NS + "y> .",
        ""));
    return write(tmp.resolve("catalog-v001.xml"), String.join("\n",
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
        "<catalog xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\" prefer=\"public\">",
        "  <uri name=\"http://example.org/data\" uri=\"data.nt\"/>",
        "  <uri name=\"http://example.org/vocab\" uri=\"vocab.nt\"/>",
        "</catalog>",
        ""));
  }

  /**
   * The exact argument shape the cmem plugin uses: two axiom generators as separate
   * arguments, and bare boolean flags directly before other flags.
   */
  private Set<String> pluginReason(String reasoner) throws Exception {
    Path catalog = pluginFixture();
    Path out = tmp.resolve("result.nt");
    ReasonCommand.run(new String[] {"--input", tmp.resolve("data.nt").toString(),
        "--reasoner", reasoner, "--axiom-generators", "ClassAssertion", "PropertyAssertion",
        "--include-indirect", "true", "--exclude-duplicate-axioms", "true",
        "--exclude-owl-thing", "true", "--exclude-tautologies", "all",
        "--exclude-external-entities", "--catalog", catalog.toString(),
        "--output", out.toString(), "--reduce"});
    return lines(out);
  }

  private static final String X_TYPE_A = "<" + NS + "x> " + RDF_TYPE + " <" + NS + "A> .";
  private static final String X_TYPE_B = "<" + NS + "x> " + RDF_TYPE + " <" + NS + "B> .";
  private static final String X_Q_Y = "<" + NS + "x> <" + NS + "q> <" + NS + "y> .";

  @Test
  void run_pluginInvocation_hermit_infersClassAndPropertyAssertions() throws Exception {
    Set<String> result = pluginReason("hermit");
    assertTrue(result.contains(X_TYPE_B), result.toString());
    assertTrue(result.contains(X_Q_Y), result.toString());
    assertFalse(result.contains(X_TYPE_A), "asserted type is a duplicate: " + result);
  }

  @Test
  void run_pluginInvocation_elk_infersClassAssertionsOnly() throws Exception {
    // ELK does not implement getObjectPropertyValues: ReasonOperation skips the generator on the
    // UnsupportedOperationException with a warning and produces no property assertions. The run
    // itself still succeeds.
    Set<String> result = pluginReason("elk");
    assertTrue(result.contains(X_TYPE_B), result.toString());
    assertFalse(result.contains(X_Q_Y), result.toString());
  }

  // --- --skolemize ----------------------------------------------------------------------------

  /** hasStudent ⊑ studentOf⁻ is written with a blank node for the inverse property. */
  private static final String INVERSE_TTL = CliTestSupport.PREFIXES + String.join("\n",
      ":studentOf a owl:ObjectProperty .",
      ":hasStudent a owl:ObjectProperty .",
      ":enrolledIn a owl:ObjectProperty ; rdfs:subPropertyOf :studentOf ; owl:inverseOf :hasStudent .",
      "");

  private Path reasonInverse(String name, String... extraArgs) throws Exception {
    Path in = write(tmp.resolve("inverse.ttl"), INVERSE_TTL);
    Path out = tmp.resolve(name + ".nt");
    ReasonCommand.run(concat(new String[] {"--input", in.toString(), "--output", out.toString(),
        "--reasoner", "hermit", "--axiom-generators", "SubObjectProperty"}, extraArgs));
    return out;
  }

  @Test
  void run_withoutSkolemize_outputHasBlankNodes() throws Exception {
    assertTrue(Files.readString(reasonInverse("plain")).contains("_:"));
  }

  @Test
  void run_skolemize_replacesBlankNodesWithStableIris() throws Exception {
    String first = Files.readString(reasonInverse("first", "--skolemize"));
    String second = Files.readString(reasonInverse("second", "--skolemize"));

    assertFalse(first.contains("_:"), first);
    assertTrue(first.contains("<urn:uuid:"), first);
    assertTrue(first.contains("<http://www.w3.org/2002/07/owl#inverseOf> <" + NS + "studentOf>"),
        first);
    assertEquals(first, second, "the same output must get the same IRIs");
  }

  @Test
  void run_skolemize_writesOnlyTheOutputFile() throws Exception {
    Path out = reasonInverse("only", "--skolemize");
    try (var files = Files.list(out.getParent())) {
      assertEquals(Set.of("inverse.ttl", "only.nt"),
          files.map(f -> f.getFileName().toString()).collect(Collectors.toSet()));
    }
  }

  @Test
  void run_skolemBaseAndScope_areUsed() throws Exception {
    String base = "https://ns.example.org/.well-known/genid/";
    String a = Files.readString(reasonInverse("a", "--skolemize", "--skolem-base", base,
        "--skolem-scope", "https://ns.example.org/graph-a/"));
    String b = Files.readString(reasonInverse("b", "--skolemize", "--skolem-base", base,
        "--skolem-scope", "https://ns.example.org/graph-b/"));

    assertTrue(a.contains("<" + base), a);
    assertFalse(a.equals(b), "different scopes must give different IRIs");
  }

  @Test
  void parse_skolemOptionsWithoutSkolemize_areRejected() {
    assertEquals("--skolem-base and --skolem-scope require --skolemize",
        parseError("--skolem-base", "urn:uuid:").getMessage());
    assertEquals("--skolem-base and --skolem-scope require --skolemize",
        parseError("--skolem-scope", "g").getMessage());
  }

  @Test
  void parse_skolemizeWithNonRdfOutput_isRejected() {
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> ReasonCommand.parse(new String[] {"--input", "in.ttl", "--output", "out.ofn",
            "--skolemize"}));
    assertTrue(e.getMessage().startsWith("Blank nodes can only be replaced in RDF output"),
        e.getMessage());
  }

  @Test
  void parse_invalidSkolemBase_isRejected() {
    assertTrue(parseError("--skolemize", "--skolem-base", "genid/").getMessage()
        .startsWith("Invalid value for --skolem-base"));
  }

  @Test
  void run_outputDeclaresItsProperties() throws Exception {
    // Without the declarations, the output loaded on its own would read enrolledIn ⊑ studentOf
    // as an annotation property axiom.
    Path out = reasonInverse("declared");

    assertTrue(Files.readString(out).contains(
        "<" + NS + "studentOf> <http://www.w3.org/1999/02/22-rdf-syntax-ns#type> "
            + "<http://www.w3.org/2002/07/owl#ObjectProperty> ."));
    OWLOntology reloaded = IOHelper.loadOntology(out.toString());
    assertTrue(reloaded.axioms(AxiomType.SUB_OBJECT_PROPERTY).findAny().isPresent());
    assertFalse(reloaded.axioms(AxiomType.SUB_ANNOTATION_PROPERTY_OF).findAny().isPresent());
  }
}
