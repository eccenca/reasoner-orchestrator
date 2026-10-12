package com.eccenca.reasoner.util;

import org.eclipse.rdf4j.model.BNode;
import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Model;
import org.eclipse.rdf4j.model.Resource;
import org.eclipse.rdf4j.model.Statement;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.model.ValueFactory;
import org.eclipse.rdf4j.model.impl.LinkedHashModel;
import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.RDFHandler;
import org.eclipse.rdf4j.rio.RDFParser;
import org.eclipse.rdf4j.rio.RDFWriter;
import org.eclipse.rdf4j.rio.Rio;
import org.eclipse.rdf4j.rio.helpers.AbstractRDFHandler;
import org.eclipse.rdf4j.rio.helpers.BasicParserSettings;
import org.eclipse.rdf4j.rio.helpers.NTriplesUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Replaces the blank nodes of an RDF document with IRIs ("skolemization", RDF 1.1 section 3.5),
 * so that no information is lost when a consumer cannot keep blank nodes.
 *
 * Each blank node gets the IRI {@code <base><uuid>}, with a name-based UUID (version 5) in the
 * namespace {@link #NAMESPACE}. The name is computed from
 * <ul>
 *   <li>the node's content: its outgoing triples, with nested blank nodes replaced by their
 *       own content, so the same class expression always gets the same content;</li>
 *   <li>its context: the triples pointing to it, so content shared by unrelated nodes (e.g. two
 *       anonymous individuals with the same property values but different subjects referring
 *       to them) is not merged;</li>
 *   <li>the scope, an arbitrary string (the cmem plugin passes the output graph IRI), so that
 *       different scopes never share IRIs.</li>
 * </ul>
 * The IRIs are therefore stable across runs: the same output always gets the same IRIs. Two
 * blank nodes only get the same IRI when they have the same content and the same context, i.e.
 * when they only produce duplicate triples.
 *
 * Blank nodes in a reference cycle (which OWLAPI does not produce for class expressions) have no
 * well-defined content; they get random UUIDs instead, and a warning is logged.
 */
public final class Skolemizer {

  private static final Logger logger = LoggerFactory.getLogger(Skolemizer.class);

  /** The default IRI prefix: plain {@code urn:uuid:} IRIs, independent of any domain. */
  public static final String DEFAULT_BASE = "urn:uuid:";

  /** RFC 4122 namespace for names that are URLs. */
  static final UUID NAMESPACE_URL = UUID.fromString("6ba7b811-9dad-11d1-80b4-00c04fd430c8");

  /**
   * The namespace of all skolem UUIDs, itself derived from a URL so anyone can recompute it:
   * uuid5(NAMESPACE_URL, "https://vocab.eccenca.com/reasoner/skolem"). Changing it changes
   * every generated IRI.
   */
  static final UUID NAMESPACE = uuid5(NAMESPACE_URL, "https://vocab.eccenca.com/reasoner/skolem");

  /** Version prefix of the hashed names; bump it if the canonical form ever changes. */
  private static final String VERSION = "v1";

  private static final ValueFactory VF = SimpleValueFactory.getInstance();

  private final String base;
  private final String scope;

  /**
   * @param base IRI prefix the UUID is appended to, e.g. {@code urn:uuid:} or
   *     {@code https://example.org/.well-known/genid/}; null for {@link #DEFAULT_BASE}
   * @param scope separates the IRIs of different outputs; null or empty for none
   */
  public Skolemizer(String base, String scope) {
    this.base = base != null ? base : DEFAULT_BASE;
    this.scope = scope != null ? scope : "";
  }

  /**
   * Throws if base followed by a UUID is not an absolute IRI, e.g. for "genid/" or "".
   */
  public static void checkBase(String base) {
    try {
      if (new java.net.URI(base + NAMESPACE).isAbsolute()) {
        return;
      }
    } catch (java.net.URISyntaxException e) {
      // reported below
    }
    throw new IllegalArgumentException("Invalid value for --skolem-base: \"" + base
        + "\" (expected the start of an absolute IRI, e.g. urn:uuid: or "
        + "https://example.org/.well-known/genid/)");
  }

  /** A copy of the model in which every blank node is replaced by its skolem IRI. */
  public Model skolemize(Model model) {
    Map<BNode, IRI> iris = iris(model);
    Model result = new LinkedHashModel();
    model.getNamespaces().forEach(result::setNamespace);
    for (Statement st : model) {
      result.add(replace(st, iris));
    }
    return result;
  }

  /**
   * Read an N-Triples file and write it in the given format with its blank nodes replaced,
   * without holding the document in memory: the file is read twice, and only the triples
   * involving a blank node are kept (they are all the IRIs depend on). The result is the same
   * as {@link #skolemize(Model)}.
   *
   * @param ntriples the document, read twice
   * @param out receives the result
   * @param format the output format
   * @param namespaces prefix -> namespace, for formats that use prefixes
   */
  public void skolemize(Path ntriples, OutputStream out, RDFFormat format,
      Map<String, String> namespaces) throws IOException {
    // Pass 1: the triples with a blank node, enough to compute every IRI.
    List<Statement> blankNodeStatements = new ArrayList<>();
    parse(ntriples, new AbstractRDFHandler() {
      @Override
      public void handleStatement(Statement st) {
        if (st.getSubject() instanceof BNode || st.getObject() instanceof BNode) {
          blankNodeStatements.add(st);
        }
      }
    });
    Map<BNode, IRI> iris = iris(blankNodeStatements);
    blankNodeStatements.clear();

    // Pass 2: every triple, blank nodes replaced, streamed to the writer. Blank nodes that got
    // the same IRI produce the same triples; write those only once.
    Set<Statement> replacedWritten = new HashSet<>();
    RDFWriter writer = Rio.createWriter(format, out);
    writer.startRDF();
    namespaces.forEach(writer::handleNamespace);
    parse(ntriples, new AbstractRDFHandler() {
      @Override
      public void handleStatement(Statement st) {
        if (st.getSubject() instanceof BNode || st.getObject() instanceof BNode) {
          Statement replaced = replace(st, iris);
          if (replacedWritten.add(replaced)) {
            writer.handleStatement(replaced);
          }
        } else {
          writer.handleStatement(st);
        }
      }
    });
    writer.endRDF();
  }

  private static void parse(Path ntriples, RDFHandler handler) throws IOException {
    RDFParser parser = Rio.createParser(RDFFormat.NTRIPLES);
    // Both passes must see the same blank nodes for the same labels.
    parser.getParserConfig().set(BasicParserSettings.PRESERVE_BNODE_IDS, true);
    parser.setRDFHandler(handler);
    try (InputStream in = new BufferedInputStream(Files.newInputStream(ntriples))) {
      parser.parse(in, "");
    }
  }

  private static Statement replace(Statement st, Map<BNode, IRI> iris) {
    Resource subject = st.getSubject() instanceof BNode
        ? iris.get(st.getSubject())
        : st.getSubject();
    Value object = st.getObject() instanceof BNode ? iris.get(st.getObject()) : st.getObject();
    return VF.createStatement(subject, st.getPredicate(), object);
  }

  /** The skolem IRI of every blank node in the statements (other statements are ignored). */
  private Map<BNode, IRI> iris(Iterable<Statement> statements) {
    Map<BNode, String> ids = new Hashing(statements).run();
    Map<BNode, IRI> iris = new HashMap<>();
    ids.forEach((node, id) -> iris.put(node, VF.createIRI(base + id)));
    return iris;
  }

  /**
   * Computes the ids of the blank nodes in a set of statements. Only statements with a blank
   * node as subject or object are used.
   */
  private final class Hashing {
    private final Map<BNode, List<Statement>> outgoing = new HashMap<>();
    private final Map<BNode, List<Statement>> incoming = new HashMap<>();
    private final Map<BNode, String> content = new HashMap<>();
    private final Map<BNode, String> ids = new HashMap<>();
    private final Set<BNode> visitingContent = new HashSet<>();
    private final Set<BNode> visitingIds = new HashSet<>();
    private final Set<BNode> cyclic = new HashSet<>();

    Hashing(Iterable<Statement> statements) {
      for (Statement st : statements) {
        if (st.getSubject() instanceof BNode) {
          outgoing.computeIfAbsent((BNode) st.getSubject(), k -> new ArrayList<>()).add(st);
        }
        if (st.getObject() instanceof BNode) {
          incoming.computeIfAbsent((BNode) st.getObject(), k -> new ArrayList<>()).add(st);
        }
      }
    }

    /** Id (UUID string) of every blank node. */
    Map<BNode, String> run() {
      Set<BNode> nodes = new HashSet<>(outgoing.keySet());
      nodes.addAll(incoming.keySet());
      for (BNode node : nodes) {
        id(node);
      }
      if (!cyclic.isEmpty()) {
        logger.warn("{} blank node(s) are part of a reference cycle and got random UUIDs.",
            cyclic.size());
      }
      return ids;
    }

    /** Canonical content of a node: its outgoing triples, nested blank nodes by content. */
    private String content(BNode node) {
      String known = content.get(node);
      if (known != null) {
        return known;
      }
      if (!visitingContent.add(node)) {
        cyclic.add(node);
        return "cycle";
      }
      List<String> lines = new ArrayList<>();
      for (Statement st : outgoing.getOrDefault(node, Collections.emptyList())) {
        Value object = st.getObject();
        String o = object instanceof BNode
            ? "_:" + content((BNode) object)
            : NTriplesUtil.toNTriplesString(object);
        lines.add(NTriplesUtil.toNTriplesString(st.getPredicate()) + " " + o);
      }
      visitingContent.remove(node);
      Collections.sort(lines);
      String result = uuid5(NAMESPACE, VERSION + ":content\n" + String.join("\n", lines))
          .toString();
      content.put(node, result);
      return result;
    }

    /** Final id: content plus context (the triples pointing to the node) plus scope. */
    private String id(BNode node) {
      String known = ids.get(node);
      if (known != null) {
        return known;
      }
      if (!visitingIds.add(node)) {
        cyclic.add(node);
        return "cycle";
      }
      String nodeContent = content(node);
      List<String> lines = new ArrayList<>();
      for (Statement st : incoming.getOrDefault(node, Collections.emptyList())) {
        Resource subject = st.getSubject();
        String s = subject instanceof BNode
            ? "_:" + id((BNode) subject)
            : NTriplesUtil.toNTriplesString(subject);
        lines.add(s + " " + NTriplesUtil.toNTriplesString(st.getPredicate()));
      }
      visitingIds.remove(node);
      Collections.sort(lines);
      String result = cyclic.contains(node)
          ? UUID.randomUUID().toString()
          : uuid5(NAMESPACE, VERSION + ":node\n" + scope + "\n" + nodeContent + "\n"
              + String.join("\n", lines)).toString();
      ids.put(node, result);
      return result;
    }
  }

  /** A name-based UUID, version 5 (SHA-1), as defined by RFC 4122. */
  static UUID uuid5(UUID namespace, String name) {
    MessageDigest sha1;
    try {
      sha1 = MessageDigest.getInstance("SHA-1");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-1 not available", e);
    }
    ByteBuffer ns = ByteBuffer.allocate(16);
    ns.putLong(namespace.getMostSignificantBits());
    ns.putLong(namespace.getLeastSignificantBits());
    sha1.update(ns.array());
    sha1.update(name.getBytes(StandardCharsets.UTF_8));
    byte[] hash = sha1.digest();
    hash[6] = (byte) ((hash[6] & 0x0f) | 0x50); // version 5
    hash[8] = (byte) ((hash[8] & 0x3f) | 0x80); // IETF variant
    ByteBuffer bytes = ByteBuffer.wrap(hash, 0, 16);
    return new UUID(bytes.getLong(), bytes.getLong());
  }
}
