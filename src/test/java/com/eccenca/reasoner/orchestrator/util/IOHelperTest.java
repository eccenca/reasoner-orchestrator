package com.eccenca.reasoner.orchestrator.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.io.UnparsableOntologyException;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.parameters.Imports;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link IOHelper} and {@link CatalogXmlIRIMapper}: catalog-driven import resolution,
 * gzip input and output, and the output format picked from the file extension. Everything runs on temp files; no test reaches the
 * network (every import used here is mapped by a catalog, or refused by localImportsOnly).
 */
class IOHelperTest {

  private static final String NS = "http://example.org/test#";

  private static final String OWL = "http://www.w3.org/2002/07/owl#";

  private static final String RDF_TYPE = "<http://www.w3.org/1999/02/22-rdf-syntax-ns#type>";

  private static final String SUBCLASS = "<http://www.w3.org/2000/01/rdf-schema#subClassOf>";

  @TempDir
  Path tmp;

  private static OWLClass cls(OWLDataFactory df, String name) {
    return df.getOWLClass(IRI.create(NS + name));
  }

  /** N-Triples document declaring an ontology, optionally importing another, plus one class. */
  private static String ntOntology(String ontologyIri, String importIri, String className) {
    StringBuilder sb = new StringBuilder();
    sb.append("<").append(ontologyIri).append("> ").append(RDF_TYPE)
        .append(" <").append(OWL).append("Ontology> .\n");
    if (importIri != null) {
      sb.append("<").append(ontologyIri).append("> <").append(OWL).append("imports> <")
          .append(importIri).append("> .\n");
    }
    sb.append("<").append(NS).append(className).append("> ").append(RDF_TYPE)
        .append(" <").append(OWL).append("Class> .\n");
    return sb.toString();
  }

  private static String catalog(String... nameUriPairs) {
    StringBuilder sb = new StringBuilder(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<catalog xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\" prefer=\"public\">\n");
    for (int i = 0; i < nameUriPairs.length; i += 2) {
      sb.append("  <uri name=\"").append(nameUriPairs[i])
          .append("\" uri=\"").append(nameUriPairs[i + 1]).append("\"/>\n");
    }
    return sb.append("</catalog>\n").toString();
  }

  private static boolean declaresClassInClosure(OWLOntology onto, String name) {
    return onto.containsClassInSignature(IRI.create(NS + name), Imports.INCLUDED);
  }

  // --- catalog ------------------------------------------------------------------------------

  @Test
  void catalog_resolvesImportChainListedInReverseDependencyOrder() throws Exception {
    // top -> a -> b, with the catalog listing a before b and all files in N-Triples.
    Files.writeString(tmp.resolve("top.nt"),
        ntOntology("http://example.org/top", "http://example.org/a", "Top"));
    Files.writeString(tmp.resolve("a.nt"),
        ntOntology("http://example.org/a", "http://example.org/b", "FromA"));
    Files.writeString(tmp.resolve("b.nt"),
        ntOntology("http://example.org/b", null, "FromB"));
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog(
        "http://example.org/top", "top.nt",
        "http://example.org/a", "a.nt",
        "http://example.org/b", "b.nt"));

    OWLOntology onto = IOHelper.loadOntology(tmp.resolve("top.nt").toString(), catalog.toString());

    assertEquals(IRI.create("http://example.org/top"), onto.getOntologyID().getOntologyIRI().get());
    assertTrue(declaresClassInClosure(onto, "Top"));
    assertTrue(declaresClassInClosure(onto, "FromA"));
    assertTrue(declaresClassInClosure(onto, "FromB"));
  }

  @Test
  void catalog_emptyImportedDocument_loads() throws Exception {
    // a imports b, and b.nt is empty, so b loads as an anonymous ontology. It still has to
    // satisfy a's owl:imports of the catalog IRI.
    Files.writeString(tmp.resolve("top.nt"),
        ntOntology("http://example.org/top", "http://example.org/a", "Top"));
    Files.writeString(tmp.resolve("a.nt"),
        ntOntology("http://example.org/a", "http://example.org/b", "FromA"));
    Files.writeString(tmp.resolve("b.nt"), "");
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog(
        "http://example.org/a", "a.nt",
        "http://example.org/b", "b.nt"));

    OWLOntology onto = IOHelper.loadOntology(tmp.resolve("top.nt").toString(), catalog.toString());

    assertTrue(declaresClassInClosure(onto, "FromA"));
  }

  // --- local imports only ------------------------------------------------------------------

  /** The messages of the exception and its causes, one per line. */
  private static String messages(Throwable t) {
    StringBuilder sb = new StringBuilder();
    for (Throwable c = t; c != null; c = c.getCause()) {
      sb.append(c).append('\n');
    }
    return sb.toString();
  }

  @Test
  void localImportsOnly_importsFromTheCatalogLoad() throws Exception {
    Files.writeString(tmp.resolve("top.nt"),
        ntOntology("http://example.org/top", "http://example.org/a", "Top"));
    Files.writeString(tmp.resolve("a.nt"), ntOntology("http://example.org/a", null, "FromA"));
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog("http://example.org/a", "a.nt"));

    OWLOntology onto =
        IOHelper.loadOntology(tmp.resolve("top.nt").toString(), catalog.toString(), true);

    assertTrue(declaresClassInClosure(onto, "FromA"));
  }

  @Test
  void localImportsOnly_importNotInTheCatalog_isAnErrorWithoutARequest() throws Exception {
    // 127.0.0.1:1 refuses connections: a request would fail with a ConnectException instead.
    Files.writeString(tmp.resolve("top.nt"),
        ntOntology("http://example.org/top", "http://127.0.0.1:1/remote.owl", "Top"));

    IOException e = assertThrows(IOException.class,
        () -> IOHelper.loadOntology(tmp.resolve("top.nt").toString(), null, true));

    String messages = messages(e);
    assertTrue(messages.contains("http://127.0.0.1:1/remote.owl is neither in the catalog nor a "
        + "local file (--local-imports-only)"), messages);
    assertFalse(messages.contains("ConnectException"), messages);
  }

  /** OWLAPI fails on these with a NullPointerException ("operands cannot be null or empty"). */
  @ParameterizedTest
  @CsvSource({"unionOf, ttl", "intersectionOf, ttl", "unionOf, owl"})
  void emptyUnionOrIntersection_isAnErrorNamingTheCause(String construct, String extension)
      throws Exception {
    Path input = tmp.resolve("empty." + extension);
    Files.writeString(input, extension.equals("ttl")
        ? "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
            + "<urn:t> a owl:Ontology .\n<urn:t#E> a owl:Class ; owl:" + construct + " () .\n"
        : "<?xml version=\"1.0\"?>\n<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\" "
            + "xmlns:owl=\"http://www.w3.org/2002/07/owl#\">\n<owl:Ontology rdf:about=\"urn:t\"/>\n"
            + "<owl:Class rdf:about=\"urn:t#E\"><owl:" + construct
            + " rdf:parseType=\"Collection\"/></owl:Class>\n</rdf:RDF>\n");
    IOException e = assertThrows(IOException.class,
        () -> IOHelper.loadOntology(input.toString(), null));
    assertTrue(e.getMessage().contains("has an empty list"), e.getMessage());
    assertTrue(e.getMessage().contains(input.toString()), e.getMessage());
  }

  @Test
  void catalog_relativePathsResolveAgainstCatalogDirectory() throws Exception {
    // The test JVM's working directory is the project root, so these paths only resolve if
    // they are taken relative to the catalog's own directory.
    Path ontDir = Files.createDirectories(tmp.resolve("ontologies"));
    Files.writeString(ontDir.resolve("top.nt"),
        ntOntology("http://example.org/top", "http://example.org/a", "Top"));
    Files.writeString(ontDir.resolve("a.nt"),
        ntOntology("http://example.org/a", null, "FromA"));
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog(
        "http://example.org/top", "ontologies/top.nt",
        "http://example.org/a", "ontologies/a.nt"));

    OWLOntology onto = IOHelper.loadOntology(ontDir.resolve("top.nt").toString(), catalog.toString());

    assertTrue(declaresClassInClosure(onto, "FromA"));
  }

  @Test
  void catalog_inputNotListedInCatalog_stillLoadsWithImports() throws Exception {
    Files.writeString(tmp.resolve("top.nt"),
        ntOntology("http://example.org/top", "http://example.org/a", "Top"));
    Files.writeString(tmp.resolve("a.nt"), ntOntology("http://example.org/a", null, "FromA"));
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog("http://example.org/a", "a.nt"));

    OWLOntology onto = IOHelper.loadOntology(tmp.resolve("top.nt").toString(), catalog.toString());

    assertTrue(declaresClassInClosure(onto, "FromA"));
  }

  @Test
  void catalog_unusedEntryWithMissingFile_doesNotFailTheLoad() throws Exception {
    Files.writeString(tmp.resolve("top.nt"), ntOntology("http://example.org/top", null, "Top"));
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog(
        "http://example.org/top", "top.nt",
        "http://example.org/unused", "missing.nt"));

    OWLOntology onto = IOHelper.loadOntology(tmp.resolve("top.nt").toString(), catalog.toString());

    assertTrue(declaresClassInClosure(onto, "Top"));
  }

  @Test
  void catalog_importedEntryWithMissingFile_failsNamingTheEntry() throws Exception {
    Files.writeString(tmp.resolve("top.nt"),
        ntOntology("http://example.org/top", "http://example.org/a", "Top"));
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog(
        "http://example.org/top", "top.nt",
        "http://example.org/a", "missing.nt"));

    IOException e = assertThrows(IOException.class,
        () -> IOHelper.loadOntology(tmp.resolve("top.nt").toString(), catalog.toString()));
    assertTrue(e.getMessage().startsWith("Failed to load ontology"), e.getMessage());
    assertTrue(e.getMessage().contains("http://example.org/a -> no local file mapped"),
        e.getMessage());
  }

  @Test
  void catalog_missingCatalogFile_isRejected() throws Exception {
    Files.writeString(tmp.resolve("top.nt"), ntOntology("http://example.org/top", null, "Top"));

    FileNotFoundException e = assertThrows(FileNotFoundException.class,
        () -> IOHelper.loadOntology(tmp.resolve("top.nt").toString(),
            tmp.resolve("does-not-exist.xml").toString()));
    assertTrue(e.getMessage().startsWith("Catalog file not found"), e.getMessage());
  }

  @Test
  void missingInputFile_isRejected() {
    FileNotFoundException e = assertThrows(FileNotFoundException.class,
        () -> IOHelper.loadOntology(tmp.resolve("nope.ttl").toString()));
    assertTrue(e.getMessage().startsWith("Input file not found"), e.getMessage());
  }

  @Test
  void catalog_withDoctype_isRejected() throws Exception {
    // A DOCTYPE could declare external entities (XXE), so catalogs with one are refused.
    Files.writeString(tmp.resolve("top.nt"), ntOntology("http://example.org/top", null, "Top"));
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, "<?xml version=\"1.0\"?>\n"
        + "<!DOCTYPE catalog [<!ENTITY e SYSTEM \"file:///etc/hostname\">]>\n"
        + "<catalog><uri name=\"http://example.org/a\" uri=\"&e;\"/></catalog>\n");

    IOException e = assertThrows(IOException.class,
        () -> IOHelper.loadOntology(tmp.resolve("top.nt").toString(), catalog.toString()));
    assertTrue(e.getMessage().startsWith("Failed to parse catalog"), e.getMessage());
  }

  @Test
  void catalogMapper_mapsExactIrisToFilesInCatalogDirectory() throws Exception {
    Path catalog = tmp.resolve("catalog-v001.xml");
    Files.writeString(catalog, catalog("http://example.org/onto", "sub/onto.ttl"));
    CatalogXmlIRIMapper mapper = new CatalogXmlIRIMapper(catalog.toFile());

    assertEquals(IRI.create(tmp.resolve("sub/onto.ttl").toFile()),
        mapper.getDocumentIRI(IRI.create("http://example.org/onto")));
    // No prefix matching: an IRI that merely starts with a mapped one is not mapped.
    assertNull(mapper.getDocumentIRI(IRI.create("http://example.org/onto-ext")));
  }

  // --- gzip ---------------------------------------------------------------------------------

  @Test
  void gzippedInput_isDecompressedAndParsedByInnerExtension() throws Exception {
    Path gz = tmp.resolve("in.nt.gz");
    try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(gz))) {
      out.write(ntOntology("http://example.org/top", null, "Top").getBytes(StandardCharsets.UTF_8));
    }

    OWLOntology onto = IOHelper.loadOntology(gz.toString());

    assertTrue(declaresClassInClosure(onto, "Top"));
  }

  @Test
  void gzOutput_isCompressedAndReadsBack() throws Exception {
    Path out = tmp.resolve("out.nt.gz");
    IOHelper.saveOntology(sampleOntology(), out.toString());

    String content;
    try (InputStream in = new GZIPInputStream(Files.newInputStream(out))) {
      content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    assertTrue(content.contains(SUBCLASS), content);

    OWLOntology reloaded = IOHelper.loadOntology(out.toString());
    OWLDataFactory df = reloaded.getOWLOntologyManager().getOWLDataFactory();
    assertTrue(reloaded.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B"))));
  }

  // --- input format -------------------------------------------------------------------------

  @ParameterizedTest
  @CsvSource({
      "saved.owx, in.owl",
      "saved.ofn, in.owl",
      "saved.omn, in.owl",
      "saved.ttl, in.owl",
      "saved.nt,  in.owl",
      "saved.ofn, in.unknown",
      "saved.owx, in.owl.gz",
  })
  void inputThatIsNotRdfXml_isReadInItsFormat(String saved, String input) throws Exception {
    // .owl and extensions that name no format stand for RDF/XML, but Protégé, for example, also
    // saves OWL/XML or functional syntax as .owl.
    Path savedFile = tmp.resolve(saved);
    IOHelper.saveOntology(sampleOntology(), savedFile.toString());
    Path in = tmp.resolve(input);
    try (OutputStream out = input.endsWith(".gz")
        ? new GZIPOutputStream(Files.newOutputStream(in))
        : Files.newOutputStream(in)) {
      out.write(Files.readAllBytes(savedFile));
    }

    OWLOntology loaded = IOHelper.loadOntology(in.toString());

    OWLDataFactory df = loaded.getOWLOntologyManager().getOWLDataFactory();
    assertTrue(loaded.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B"))));
  }

  @Test
  void turtleInput_readsTheEscapesInStrings() throws Exception {
    // OWLAPI's own Turtle parser read e.g. "a\nb" as "anb".
    Path in = Files.writeString(tmp.resolve("in.ttl"), String.join("\n",
        "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
        "<" + NS + "A> a <" + OWL + "Class> ;",
        "  rdfs:comment \"a\\nb\\tc\\rd\\\\e\\\"f\\u00e9\\U0001F600\" , \"\"\"g\\nh\"\"\" .",
        ""));

    OWLOntology onto = IOHelper.loadOntology(in.toString());

    OWLDataFactory df = onto.getOWLOntologyManager().getOWLDataFactory();
    for (String comment : List.of("a\nb\tc\rd\\e\"fé😀", "g\nh")) {
      assertTrue(onto.containsAxiom(df.getOWLAnnotationAssertionAxiom(cls(df, "A").getIRI(),
          df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral(comment)))),
          onto.axioms().toList().toString());
    }
  }

  @Test
  void brokenRdfXml_reportsOnlyTheRdfXmlError() throws Exception {
    // Not the errors of every format tried, which would bury it.
    Path in = tmp.resolve("in.owl");
    IOHelper.saveOntology(sampleOntology(), in.toString());
    String rdfXml = Files.readString(in);
    Files.writeString(in, rdfXml.substring(0, rdfXml.indexOf("</rdf:RDF>")));

    IOException e = assertThrows(IOException.class, () -> IOHelper.loadOntology(in.toString()));

    UnparsableOntologyException cause =
        assertInstanceOf(UnparsableOntologyException.class, e.getCause());
    assertEquals(1, cause.getExceptions().size(), cause.getMessage());
  }

  @Test
  void extensionNamingAFormat_isNotSecondGuessed() throws Exception {
    Path saved = tmp.resolve("saved.ofn");
    IOHelper.saveOntology(sampleOntology(), saved.toString());
    Path in = Files.copy(saved, tmp.resolve("in.ttl"));

    IOException e = assertThrows(IOException.class, () -> IOHelper.loadOntology(in.toString()));

    UnparsableOntologyException cause =
        assertInstanceOf(UnparsableOntologyException.class, e.getCause());
    assertEquals(1, cause.getExceptions().size(), cause.getMessage());
  }

  // --- output format by extension -----------------------------------------------------------

  private static OWLOntology sampleOntology() throws Exception {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create("http://example.org/out"));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(cls(df, "A")));
    manager.addAxiom(onto, df.getOWLDeclarationAxiom(cls(df, "B")));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B")));
    return onto;
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "out.nt       | " + SUBCLASS,
      "out.ttl      | @prefix",
      "out.owl      | <rdf:RDF",
      "out.xml      | <rdf:RDF",
      "out.unknown  | <rdf:RDF",
      "out          | <rdf:RDF",
      "out.ofn      | SubClassOf(",
      "out.omn      | SubClassOf:",
      "out.owx      | <SubClassOf>",
      "OUT.TTL      | @prefix",
  })
  void outputFormat_isChosenFromExtension(String fileName, String marker) throws Exception {
    Path out = tmp.resolve(fileName);
    IOHelper.saveOntology(sampleOntology(), out.toString());
    String content = Files.readString(out);
    assertTrue(content.contains(marker), fileName + " should contain " + marker + ":\n" + content);
  }

  @ParameterizedTest
  @CsvSource({"out.nt", "out.ttl", "out.owl", "out.ofn", "out.owx"})
  void savedOutput_roundTripsSubClassAxiom(String fileName) throws Exception {
    Path out = tmp.resolve(fileName);
    IOHelper.saveOntology(sampleOntology(), out.toString());

    OWLOntology reloaded = IOHelper.loadOntology(out.toString());
    OWLDataFactory df = reloaded.getOWLOntologyManager().getOWLDataFactory();
    assertTrue(reloaded.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), cls(df, "B"))));
  }

  @Test
  void nTriplesOutput_hasNoOntologyHeaderTripleOrComments() throws Exception {
    Path out = tmp.resolve("out.nt");
    IOHelper.saveOntology(sampleOntology(), out.toString());

    List<String> lines = Files.readAllLines(out);
    assertTrue(lines.contains("<" + NS + "A> " + SUBCLASS + " <" + NS + "B> ."), lines.toString());
    for (String line : lines) {
      assertFalse(line.contains(OWL + "Ontology>"), line);
      assertFalse(line.trim().startsWith("#"), line);
    }
  }

  @Test
  void turtleOutput_keepsMultiLineLiteralIntact() throws Exception {
    // Only N-Triples is cleaned up line by line; in Turtle a "#" line can be literal content.
    OWLOntology onto = sampleOntology();
    OWLOntologyManager manager = onto.getOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    String comment = "Intro\n\n\n# Usage\nmore";
    manager.addAxiom(onto, df.getOWLAnnotationAssertionAxiom(
        cls(df, "A").getIRI(), df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral(comment))));

    Path out = tmp.resolve("out.ttl");
    IOHelper.saveOntology(onto, out.toString());

    OWLOntology reloaded = IOHelper.loadOntology(out.toString());
    OWLDataFactory rdf = reloaded.getOWLOntologyManager().getOWLDataFactory();
    assertTrue(reloaded.containsAxiom(rdf.getOWLAnnotationAssertionAxiom(cls(rdf, "A").getIRI(),
        rdf.getOWLAnnotation(rdf.getRDFSComment(), rdf.getOWLLiteral(comment)))),
        Files.readString(out));
  }

  @Test
  void rdfOutput_givesEachAxiomItsOwnBlankNodes() throws Exception {
    // One restriction object in two axioms (as elk_emr materializes them) must not become one
    // blank node shared by both, which OWL 2's mapping to RDF does not allow.
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    OWLOntology onto = manager.createOntology(IRI.create(NS + "onto"));
    OWLClassExpression someC = df.getOWLObjectSomeValuesFrom(
        df.getOWLObjectProperty(IRI.create(NS + "p")), cls(df, "C"));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "A"), someC));
    manager.addAxiom(onto, df.getOWLSubClassOfAxiom(cls(df, "B"), someC));
    Path out = tmp.resolve("unshared.nt");

    IOHelper.saveOntology(onto, out.toString());

    long restrictions = Files.readAllLines(out).stream()
        .filter(line -> line.contains(OWL + "someValuesFrom>"))
        .map(line -> line.substring(0, line.indexOf(' ')))
        .distinct()
        .count();
    assertEquals(2, restrictions);
    OWLOntology reloaded = IOHelper.loadOntology(out.toString());
    assertTrue(reloaded.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "A"), someC)));
    assertTrue(reloaded.containsAxiom(df.getOWLSubClassOfAxiom(cls(df, "B"), someC)));
  }
}
