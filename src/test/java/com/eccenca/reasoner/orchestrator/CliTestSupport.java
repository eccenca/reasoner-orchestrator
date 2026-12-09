package com.eccenca.reasoner.orchestrator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Fixtures and helpers shared by the command-line tests (ReasonCommandTest, ExplainCommandTest,
 * MainTest).
 */
final class CliTestSupport {

  static final String NS = "http://example.org/test#";

  static final String PREFIXES = String.join("\n",
      "@prefix : <" + NS + "> .",
      "@prefix owl: <http://www.w3.org/2002/07/owl#> .",
      "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
      "<http://example.org/test> a owl:Ontology .",
      "");

  /** A ⊑ B ⊑ C: nothing new directly, A ⊑ C once indirect inferences are included. */
  static final String CHAIN_TTL = PREFIXES + String.join("\n",
      ":A a owl:Class ; rdfs:subClassOf :B .",
      ":B a owl:Class ; rdfs:subClassOf :C .",
      ":C a owl:Class .",
      "");

  private static final String SUBCLASS = "<http://www.w3.org/2000/01/rdf-schema#subClassOf>";

  private CliTestSupport() {}

  /** The N-Triples line for {@code NS:sub rdfs:subClassOf NS:sup}. */
  static String subClassTriple(String sub, String sup) {
    return "<" + NS + sub + "> " + SUBCLASS + " <" + NS + sup + "> .";
  }

  static String subClassOfThingTriple(String sub) {
    return "<" + NS + sub + "> " + SUBCLASS + " <http://www.w3.org/2002/07/owl#Thing> .";
  }

  static Path write(Path file, String content) throws Exception {
    Files.writeString(file, content);
    return file;
  }

  static String[] concat(String[]... parts) {
    return Arrays.stream(parts).flatMap(Arrays::stream).toArray(String[]::new);
  }

  /** The file's non-blank lines, trimmed. */
  static Set<String> lines(Path file) throws Exception {
    return Files.readAllLines(file).stream()
        .map(String::trim)
        .filter(l -> !l.isEmpty())
        .collect(Collectors.toSet());
  }
}
