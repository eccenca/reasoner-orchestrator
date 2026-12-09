package com.eccenca.reasoner.orchestrator;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the "validate-profile" command line, and in particular its stdout contract: stdout
 * carries nothing but the names of the profiles the ontology is in, one per line, in the order
 * Full, DL, EL, QL, RL. Scripts read stdout directly, so any log line leaking onto it would
 * break them.
 */
class ValidateProfileCommandTest {

  private static final String NS = "http://example.org/test#";

  private static final String PREFIXES = String.join("\n",
      "@prefix : <" + NS + "> .",
      "@prefix owl: <http://www.w3.org/2002/07/owl#> .",
      "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
      "<http://example.org/test> a owl:Ontology .",
      "");

  /** A plain named-class hierarchy is in every profile. */
  private static final String SIMPLE_TTL = PREFIXES + String.join("\n",
      ":A a owl:Class ; rdfs:subClassOf :B .",
      ":B a owl:Class .",
      "");

  /** p ⊑ q⁻: inverse properties are in QL and RL but not in EL. */
  private static final String NOT_EL_TTL = PREFIXES + String.join("\n",
      ":p a owl:ObjectProperty ; rdfs:subPropertyOf [ owl:inverseOf :q ] .",
      ":q a owl:ObjectProperty .",
      "");

  @TempDir
  Path tmp;

  private PrintStream originalOut;
  private ByteArrayOutputStream stdout;

  @BeforeEach
  void captureStdout() {
    originalOut = System.out;
    stdout = new ByteArrayOutputStream();
    System.setOut(new PrintStream(stdout, true, StandardCharsets.UTF_8));
  }

  @AfterEach
  void restoreStdout() {
    System.setOut(originalOut);
  }

  private String input(String ttl) throws Exception {
    Path in = tmp.resolve("in.ttl");
    Files.writeString(in, ttl);
    return in.toString();
  }

  private List<String> stdoutLines() {
    String out = stdout.toString(StandardCharsets.UTF_8);
    return out.isEmpty() ? List.of() : List.of(out.split("\\R"));
  }

  @Test
  void allProfiles_stdoutIsExactlyTheProfileNamesInOrder() throws Exception {
    ValidateProfileCommand.run(new String[] {"--input", input(SIMPLE_TTL)});
    assertEquals(List.of("Full", "DL", "EL", "QL", "RL"), stdoutLines());
  }

  @Test
  void allProfiles_failingProfileIsLeftOut() throws Exception {
    ValidateProfileCommand.run(new String[] {"-i", input(NOT_EL_TTL)});
    assertEquals(List.of("Full", "DL", "QL", "RL"), stdoutLines());
  }

  @Test
  void singleProfile_inProfile_printsOnlyThatName() throws Exception {
    ValidateProfileCommand.run(new String[] {"--input", input(SIMPLE_TTL), "--profile", "EL"});
    assertEquals(List.of("EL"), stdoutLines());
  }

  @Test
  void singleProfile_nameIsPrintedInCanonicalSpelling() throws Exception {
    ValidateProfileCommand.run(new String[] {"--input", input(SIMPLE_TTL), "-p", "el"});
    assertEquals(List.of("EL"), stdoutLines());
  }

  @Test
  void localImportsOnly_isAccepted() throws Exception {
    ValidateProfileCommand.run(new String[] {"--input", input(SIMPLE_TTL), "-p", "EL",
        "--local-imports-only"});
    assertEquals(List.of("EL"), stdoutLines());
  }

  @Test
  void singleProfile_notInProfile_printsNothing() throws Exception {
    ValidateProfileCommand.run(new String[] {"--input", input(NOT_EL_TTL), "--profile", "EL"});
    assertEquals(List.of(), stdoutLines());
  }

  @Test
  void unknownProfile_isRejected() throws Exception {
    String in = input(SIMPLE_TTL);
    assertThrows(IllegalArgumentException.class,
        () -> ValidateProfileCommand.run(new String[] {"--input", in, "--profile", "XL"}));
    assertEquals(List.of(), stdoutLines());
  }

  @Test
  void missingInput_isRejected() {
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> ValidateProfileCommand.run(new String[] {"--profile", "EL"}));
    assertEquals("--input is required", e.getMessage());
  }

  @Test
  void unknownFlag_isRejectedAndStdoutStaysClean() throws Exception {
    String in = input(SIMPLE_TTL);
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> ValidateProfileCommand.run(new String[] {"--input", in, "--verbose"}));
    assertEquals("Unknown argument: --verbose", e.getMessage());
    assertEquals(List.of(), stdoutLines());
  }

  // --- what OWL 2 requires of the RDF graph itself (RdfSpeciesCheck) -------------------------

  @Test
  void withoutOntologyHeader_isOnlyFull() throws Exception {
    ValidateProfileCommand.run(new String[] {"--input",
        input(SIMPLE_TTL.replace("<http://example.org/test> a owl:Ontology .", ""))});
    assertEquals(List.of("Full"), stdoutLines());
  }

  @Test
  void withTwoOntologyHeaders_isOnlyFull() throws Exception {
    ValidateProfileCommand.run(new String[] {"--input",
        input(SIMPLE_TTL + "<http://example.org/other> a owl:Ontology .\n")});
    assertEquals(List.of("Full"), stdoutLines());
  }

  @Test
  void withAnUndeclaredClass_isOnlyFull() throws Exception {
    // OWLAPI's parser fills in the missing declaration of B; the RDF graph lacks it.
    ValidateProfileCommand.run(new String[] {"--input",
        input(PREFIXES + ":A a owl:Class ; rdfs:subClassOf :B .\n")});
    assertEquals(List.of("Full"), stdoutLines());
  }

  @Test
  void propertyDeclaredTheOwl1Way_isDeclared() throws Exception {
    // OWL 2 mapping, Table 6: owl:SymmetricProperty also declares an object property.
    ValidateProfileCommand.run(new String[] {"--input",
        input(PREFIXES + ":p a owl:SymmetricProperty .\n:x :p :y .\n")});
    assertTrue(stdoutLines().contains("DL"), stdoutLines().toString());
  }

  @Test
  void emptyImportedDocument_isNotOnlyFull() throws Exception {
    // The cmem plugin writes an empty file for a missing import it is told to ignore.
    Path empty = Files.writeString(tmp.resolve("missing.nt"), "");
    Path catalog = Files.writeString(tmp.resolve("catalog-v001.xml"), String.join("\n",
        "<catalog xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\">",
        "  <uri name=\"http://example.org/missing\" uri=\"" + empty.getFileName() + "\"/>",
        "</catalog>"));
    String ttl = SIMPLE_TTL.replace("<http://example.org/test> a owl:Ontology .",
        "<http://example.org/test> a owl:Ontology ; owl:imports <http://example.org/missing> .");

    ValidateProfileCommand.run(new String[] {"--input", input(ttl),
        "--catalog", catalog.toString()});

    assertEquals(List.of("Full", "DL", "EL", "QL", "RL"), stdoutLines());
  }

  @Test
  void turtleInAnOwlFile_isCheckedLikeATurtleFile() throws Exception {
    // .owl stands for RDF/XML; this one is read in the format OWLAPI detects.
    Path in = Files.writeString(tmp.resolve("in.owl"),
        SIMPLE_TTL.replace("<http://example.org/test> a owl:Ontology .", ""));
    ValidateProfileCommand.run(new String[] {"--input", in.toString()});
    assertEquals(List.of("Full"), stdoutLines());
  }

  @Test
  void singleProfile_respectsTheRdfConditionsToo() throws Exception {
    String noHeader = input(SIMPLE_TTL.replace("<http://example.org/test> a owl:Ontology .", ""));
    ValidateProfileCommand.run(new String[] {"--input", noHeader, "--profile", "DL"});
    assertEquals(List.of(), stdoutLines());
    ValidateProfileCommand.run(new String[] {"--input", noHeader, "--profile", "Full"});
    assertEquals(List.of("Full"), stdoutLines());
  }
}

