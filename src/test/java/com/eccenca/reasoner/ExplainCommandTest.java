package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static com.eccenca.reasoner.CliTestSupport.NS;
import static com.eccenca.reasoner.CliTestSupport.PREFIXES;
import static com.eccenca.reasoner.CliTestSupport.concat;
import static com.eccenca.reasoner.CliTestSupport.lines;
import static com.eccenca.reasoner.CliTestSupport.subClassTriple;
import static com.eccenca.reasoner.CliTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the "explain" command line. {@link ExplainCommand#parse} is tested directly for
 * defaults, aliases and validation; {@link ExplainCommand#run} end to end over real temp files.
 * ExplainOperationTest covers the explanations themselves.
 */
class ExplainCommandTest {

  private static final String[] REQUIRED = {"--input", "in.ttl", "--explanation", "out.md"};

  /** A ⊑ C has two justifications: via B and via D. */
  private static final String TWO_PATHS_TTL = PREFIXES + String.join("\n",
      ":A a owl:Class ; rdfs:subClassOf :B , :D .",
      ":B a owl:Class ; rdfs:subClassOf :C .",
      ":D a owl:Class ; rdfs:subClassOf :C .",
      ":C a owl:Class .",
      "");

  @TempDir
  Path tmp;

  private Path input() throws Exception {
    Path in = tmp.resolve("in.ttl");
    return Files.exists(in) ? in : write(in, TWO_PATHS_TTL);
  }

  /** Runs explain against the two-paths ontology, writing the Markdown to md. */
  private void explain(Path md, String... extraArgs) throws Exception {
    ExplainCommand.run(concat(
        new String[] {"--input", input().toString(), "--explanation", md.toString()}, extraArgs));
  }

  /** Number of "## <entailment> ##" explanation blocks in the Markdown. */
  private static long explanationCount(Path md) throws Exception {
    return Files.readAllLines(md).stream()
        .filter(l -> l.startsWith("## ") && l.endsWith(" ##"))
        .count();
  }

  private static ExplainCommand.Options parse(String... extraArgs) {
    return ExplainCommand.parse(concat(REQUIRED, extraArgs));
  }

  private static IllegalArgumentException parseError(String... extraArgs) {
    return assertThrows(IllegalArgumentException.class, () -> parse(extraArgs));
  }

  // --- parse: defaults and aliases ----------------------------------------------------------

  @Test
  void parse_defaults() {
    ExplainCommand.Options o = parse();
    assertEquals("in.ttl", o.inputPath);
    assertEquals("out.md", o.explanationPath);
    assertEquals("hermit", o.reasonerName);
    assertEquals(ExplainOperation.Mode.ENTAILMENT, o.mode);
    assertNull(o.axiom);
    assertEquals(1, o.max);
    assertNull(o.catalogPath);
    assertNull(o.outputPath);
    assertEquals("nt", o.format);
  }

  @Test
  void parse_shortAliases() {
    ExplainCommand.Options o = ExplainCommand.parse(new String[] {"-i", "a.ttl", "-r", "elk",
        "-M", "unsatisfiability", "-a", "A SubClassOf: C", "-m", "3", "-e", "x.md",
        "-o", "x.nt"});
    assertEquals("a.ttl", o.inputPath);
    assertEquals("elk", o.reasonerName);
    assertEquals(ExplainOperation.Mode.UNSATISFIABILITY, o.mode);
    assertEquals("A SubClassOf: C", o.axiom);
    assertEquals(3, o.max);
    assertEquals("x.md", o.explanationPath);
    assertEquals("x.nt", o.outputPath);
  }

  @Test
  void parse_mode_isCaseInsensitive() {
    assertEquals(ExplainOperation.Mode.INCONSISTENCY, parse("-M", "Inconsistency").mode);
  }

  @Test
  void parse_legacyExplainMarkerFlag_isAccepted() {
    assertEquals("in.ttl", parse("--explain").inputPath);
  }

  // --- parse: validation --------------------------------------------------------------------

  @Test
  void parse_unknownFlag_isRejected() {
    assertEquals("Unknown argument: --maximum", parseError("--maximum", "5").getMessage());
  }

  @Test
  void parse_missingInput_isRejected() {
    assertEquals("--input is required", assertThrows(IllegalArgumentException.class,
        () -> ExplainCommand.parse(new String[] {"--explanation", "o.md"})).getMessage());
  }

  @Test
  void parse_missingExplanation_isRejected() {
    assertEquals("--explanation is required", assertThrows(IllegalArgumentException.class,
        () -> ExplainCommand.parse(new String[] {"--input", "i.ttl"})).getMessage());
  }

  @Test
  void parse_maxBelowOne_isRejected() {
    assertEquals("--max must be >= 1", parseError("--max", "0").getMessage());
  }

  @Test
  void parse_maxNotANumber_isRejected() {
    assertEquals("--max must be an integer, got \"abc\"", parseError("--max", "abc").getMessage());
  }

  @Test
  void parse_unknownMode_isRejected() {
    assertTrue(parseError("-M", "nope").getMessage().startsWith("Unknown explanation mode"));
  }

  @Test
  void parse_format_isOnlyCheckedWithOutput() {
    assertEquals("bogus", parse("--format", "bogus").format);
    assertEquals("--format must be nt or ttl",
        parseError("--output", "x.nt", "--format", "bogus").getMessage());
  }

  // --- run: end to end ----------------------------------------------------------------------

  @Test
  void run_defaultMax_returnsOneExplanation() throws Exception {
    Path md = tmp.resolve("out.md");
    explain(md, "--axiom", "A SubClassOf: C");
    assertEquals(1, explanationCount(md));
  }

  @Test
  void run_max_returnsMoreExplanations() throws Exception {
    Path md = tmp.resolve("out.md");
    explain(md, "--axiom", "A SubClassOf: C", "--max", "5");
    assertEquals(2, explanationCount(md));
  }

  @Test
  void run_entailmentWithoutAxiom_isRejected() {
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> explain(tmp.resolve("out.md")));
    assertTrue(e.getMessage().startsWith("--axiom is required"), e.getMessage());
  }

  @Test
  void run_explanationParentDirectories_areCreated() throws Exception {
    Path md = tmp.resolve("a/b/out.md");
    explain(md, "--axiom", "A SubClassOf: C");
    assertTrue(Files.exists(md));
  }

  @Test
  void run_shortAndLongForms_giveSameOutput() throws Exception {
    Path in = input();
    Path mdLong = tmp.resolve("long.md");
    Path mdShort = tmp.resolve("short.md");
    Path ntLong = tmp.resolve("long.nt");
    Path ntShort = tmp.resolve("short.nt");

    ExplainCommand.run(new String[] {"--input", in.toString(), "--reasoner", "hermit",
        "--mode", "entailment", "--axiom", "A SubClassOf: C", "--max", "5",
        "--explanation", mdLong.toString(), "--output", ntLong.toString()});
    ExplainCommand.run(new String[] {"-i", in.toString(), "-r", "hermit",
        "-M", "entailment", "-a", "A SubClassOf: C", "-m", "5",
        "-e", mdShort.toString(), "-o", ntShort.toString()});

    assertEquals(2, explanationCount(mdLong));
    assertEquals(Files.readString(mdLong), Files.readString(mdShort));
    assertEquals(lines(ntLong), lines(ntShort));
  }

  @Test
  void run_withoutOutput_onlyMarkdownIsWritten() throws Exception {
    explain(tmp.resolve("out.md"), "--axiom", "A SubClassOf: C");
    try (var files = Files.list(tmp)) {
      assertEquals(2, files.count(), "expected only in.ttl and out.md");
    }
  }

  @Test
  void run_output_defaultsToNTriples() throws Exception {
    // --max 5 so both justifications (via B and via D) are in the output, independent of
    // which one the generator returns first.
    Path nt = tmp.resolve("axioms.out");
    explain(tmp.resolve("out.md"), "--axiom", "A SubClassOf: C", "--max", "5",
        "--output", nt.toString());
    String content = Files.readString(nt);
    assertTrue(lines(nt).containsAll(java.util.List.of(
        subClassTriple("A", "B"), subClassTriple("B", "C"),
        subClassTriple("A", "D"), subClassTriple("D", "C"))), content);
    assertFalse(content.contains("@prefix"), content);
  }

  @Test
  void run_output_formatTtl_writesTurtle() throws Exception {
    Path ttl = tmp.resolve("axioms.out");
    explain(tmp.resolve("out.md"), "--axiom", "A SubClassOf: C",
        "--output", ttl.toString(), "--format", "TTL");
    assertTrue(Files.readString(ttl).contains("@prefix"));
  }

  /** The exact argument shape the cmem plugin uses, on an inconsistent ontology. */
  @Test
  void run_pluginInvocation_explainsInconsistency() throws Exception {
    String rdfType = "<http://www.w3.org/1999/02/22-rdf-syntax-ns#type>";
    String owl = "http://www.w3.org/2002/07/owl#";
    Path data = write(tmp.resolve("data.nt"), String.join("\n",
        "<http://example.org/data> " + rdfType + " <" + owl + "Ontology> .",
        "<" + NS + "A> " + rdfType + " <" + owl + "Class> .",
        "<" + NS + "B> " + rdfType + " <" + owl + "Class> .",
        "<" + NS + "A> <" + owl + "disjointWith> <" + NS + "B> .",
        "<" + NS + "x> " + rdfType + " <" + owl + "NamedIndividual> .",
        "<" + NS + "x> " + rdfType + " <" + NS + "A> .",
        "<" + NS + "x> " + rdfType + " <" + NS + "B> .",
        ""));
    Path catalog = write(tmp.resolve("catalog-v001.xml"), String.join("\n",
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
        "<catalog xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\" prefer=\"public\">",
        "  <uri name=\"http://example.org/data\" uri=\"data.nt\"/>",
        "</catalog>",
        ""));
    Path md = tmp.resolve("mdfile.md");

    ExplainCommand.run(new String[] {"--input", data.toString(), "--reasoner", "hermit",
        "-M", "inconsistency", "--max", "1", "--catalog", catalog.toString(),
        "--explanation", md.toString()});

    String markdown = Files.readString(md);
    assertEquals(1, explanationCount(md), markdown);
    assertTrue(markdown.contains("DisjointWith") || markdown.contains("DisjointClasses"), markdown);
  }

  @Test
  void run_unsatisfiabilityOnInconsistentOntology_isRejectedWithHint() throws Exception {
    Path in = write(tmp.resolve("inconsistent.ttl"), PREFIXES + String.join("\n",
        ":A a owl:Class ; owl:disjointWith :B .",
        ":B a owl:Class .",
        ":x a owl:NamedIndividual , :A , :B .",
        ""));
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> ExplainCommand.run(new String[] {"--input", in.toString(),
            "-M", "unsatisfiability", "--explanation", tmp.resolve("out.md").toString()}));
    assertTrue(e.getMessage().contains("-M inconsistency"), e.getMessage());
  }

  @Test
  void run_structuralReasoner_isRejected() throws Exception {
    Path in = input();
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> ExplainCommand.run(new String[] {"--input", in.toString(), "--reasoner", "structural",
            "--axiom", "A SubClassOf: C", "--explanation", tmp.resolve("out.md").toString()}));
    assertTrue(e.getMessage().startsWith("The structural reasoner cannot compute explanations"),
        e.getMessage());
  }

  // --- --skolemize ----------------------------------------------------------------------------

  @Test
  void run_skolemize_replacesBlankNodesInOutput() throws Exception {
    // The justification of A ⊑ ∃p.C contains the restriction A ⊑ ∃p.B, a blank node in RDF.
    Path in = write(tmp.resolve("restriction.ttl"), PREFIXES + String.join("\n",
        ":p a owl:ObjectProperty .",
        ":A a owl:Class ; rdfs:subClassOf [ a owl:Restriction ; owl:onProperty :p ;",
        "    owl:someValuesFrom :B ] .",
        ":B a owl:Class ; rdfs:subClassOf :C .",
        ":C a owl:Class .",
        ""));
    Path plain = tmp.resolve("plain.nt");
    Path skolemized = tmp.resolve("skolemized.nt");
    String[] common = {"--input", in.toString(), "--axiom", "A SubClassOf: p some C"};

    ExplainCommand.run(concat(common, new String[] {
        "--explanation", tmp.resolve("a.md").toString(), "--output", plain.toString()}));
    ExplainCommand.run(concat(common, new String[] {
        "--explanation", tmp.resolve("b.md").toString(), "--output", skolemized.toString(),
        "--skolemize"}));

    assertTrue(Files.readString(plain).contains("_:"));
    String content = Files.readString(skolemized);
    assertFalse(content.contains("_:"), content);
    assertTrue(content.contains("<urn:uuid:"), content);
  }

  @Test
  void parse_skolemOptionsWithoutSkolemize_areRejected() {
    assertEquals("--skolem-base and --skolem-scope require --skolemize",
        parseError("--skolem-scope", "g").getMessage());
  }
}
