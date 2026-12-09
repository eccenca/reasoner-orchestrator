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
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.RDFHandler;
import org.eclipse.rdf4j.rio.RDFParser;
import org.eclipse.rdf4j.rio.Rio;
import org.eclipse.rdf4j.rio.helpers.AbstractRDFHandler;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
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
 * well-defined content. Random UUIDs stand in for it, so the IRIs of these blank nodes, and of the
 * blank nodes connected to them, differ between runs; a warning is logged.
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
   * A handler that passes the statements it receives on to the writer with their blank nodes
   * replaced (see {@link #handler(RDFHandler, Map)}).
   */
  public final class Handler extends AbstractRDFHandler {
    private final RDFHandler writer;
    private final Map<String, String> namespaces;
    private final List<Statement> blankNodeStatements = new ArrayList<>();

    private Handler(RDFHandler writer, Map<String, String> namespaces) {
      this.writer = writer;
      this.namespaces = namespaces;
    }

    @Override
    public void startRDF() {
      writer.startRDF();
      namespaces.forEach(writer::handleNamespace);
    }

    @Override
    public void handleStatement(Statement st) {
      if (st.getSubject() instanceof BNode || st.getObject() instanceof BNode) {
        blankNodeStatements.add(st);
      } else {
        writer.handleStatement(st);
      }
    }

    /** Does nothing: the replaced statements are written by {@link #finish()}. */
    @Override
    public void endRDF() {
    }

    /** Writes the statements involving blank nodes, replaced, and ends the writer's document. */
    public void finish() {
      Map<BNode, IRI> iris = iris(blankNodeStatements);
      // Blank nodes that got the same IRI produce the same triples; write those only once.
      Set<Statement> replacedWritten = new HashSet<>();
      for (Statement st : blankNodeStatements) {
        Statement replaced = replace(st, iris);
        if (replacedWritten.add(replaced)) {
          writer.handleStatement(replaced);
        }
      }
      blankNodeStatements.clear();
      writer.endRDF();
    }
  }

  /**
   * A handler that passes the statements it receives on to the writer with their blank nodes
   * replaced, without holding the document in memory: statements without a blank node are passed
   * on at once, and only those involving a blank node are kept (they are all the IRIs depend on).
   * {@link Handler#finish()}, called once the source is done, writes these, replaced, and ends the
   * writer's document. The result is the same as {@link #skolemize(Model)}, except that the
   * replaced statements come last.
   *
   * The work is left to finish() rather than endRDF() so that it can run after the source has
   * released its own memory: OWLAPI's renderer keeps every statement it rendered until endRDF()
   * returns.
   *
   * Namespaces and comments from the source are dropped; the writer gets the given namespaces.
   *
   * @param writer receives the result, including startRDF and endRDF
   * @param namespaces prefix -> namespace, for formats that use prefixes
   */
  public Handler handler(RDFHandler writer, Map<String, String> namespaces) {
    return new Handler(writer, namespaces);
  }

  /**
   * Read an N-Triples file and write it in the given format with its blank nodes replaced (see
   * {@link #handler(RDFHandler, Map)}).
   *
   * @param ntriples the document
   * @param out receives the result
   * @param format the output format
   * @param namespaces prefix -> namespace, for formats that use prefixes
   */
  public void skolemize(Path ntriples, OutputStream out, RDFFormat format,
      Map<String, String> namespaces) throws IOException {
    Handler handler = handler(Rio.createWriter(format, out), namespaces);
    RDFParser parser = Rio.createParser(RDFFormat.NTRIPLES);
    parser.setRDFHandler(handler);
    try (InputStream in = new BufferedInputStream(Files.newInputStream(ntriples))) {
      parser.parse(in, "");
    }
    handler.finish();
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
   *
   * Contents and ids are computed depth-first with an explicit stack instead of recursion: an RDF
   * list nests one blank node per element, so a recursion overflows the call stack on long lists.
   */
  private final class Hashing {
    private final Map<BNode, List<Statement>> outgoing = new HashMap<>();
    private final Map<BNode, List<Statement>> incoming = new HashMap<>();
    private final Map<BNode, String> content = new HashMap<>();
    private final Map<BNode, String> ids = new HashMap<>();
    private final Set<BNode> visitingContent = new HashSet<>();
    private final Set<BNode> visitingIds = new HashSet<>();
    /** Random ids of the nodes found in a reference cycle. */
    private final Map<BNode, String> cyclic = new HashMap<>();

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
        logger.warn("Some blank nodes form a reference cycle: their IRIs, and those of the blank "
            + "nodes connected to them, are random and differ between runs.");
      }
      return ids;
    }

    /** Canonical content of a node: its outgoing triples, nested blank nodes by content. */
    private String content(BNode node) {
      Deque<Frame> stack = new ArrayDeque<>();
      String result = enterContent(node, stack);
      while (!stack.isEmpty()) {
        Frame frame = stack.peek();
        if (result != null) {
          // The content of the blank node object of the statement visited last.
          frame.lines.add(predicate(frame.statements.get(frame.next - 1)) + " _:" + result);
          result = null;
        }
        if (frame.next < frame.statements.size()) {
          Statement st = frame.statements.get(frame.next++);
          if (st.getObject() instanceof BNode) {
            result = enterContent((BNode) st.getObject(), stack);
          } else {
            frame.lines.add(predicate(st) + " " + NTriplesUtil.toNTriplesString(st.getObject()));
          }
        } else {
          stack.pop();
          visitingContent.remove(frame.node);
          Collections.sort(frame.lines);
          result = uuid5(NAMESPACE, VERSION + ":content\n" + String.join("\n", frame.lines))
              .toString();
          content.put(frame.node, result);
        }
      }
      return result;
    }

    /**
     * The content of a node if it is known, or the node's random id if it is being visited (it is
     * in a cycle); otherwise null, after pushing a frame that computes it.
     */
    private String enterContent(BNode node, Deque<Frame> stack) {
      String known = content.get(node);
      if (known != null) {
        return known;
      }
      if (!visitingContent.add(node)) {
        // Unique, so that blank nodes in different cycles don't get the same content.
        return cyclic.computeIfAbsent(node, k -> UUID.randomUUID().toString());
      }
      stack.push(new Frame(node, outgoing.getOrDefault(node, Collections.emptyList()), null));
      return null;
    }

    /** Final id: content plus context (the triples pointing to the node) plus scope. */
    private String id(BNode node) {
      Deque<Frame> stack = new ArrayDeque<>();
      String result = enterId(node, stack);
      while (!stack.isEmpty()) {
        Frame frame = stack.peek();
        if (result != null) {
          // The id of the blank node subject of the statement visited last.
          frame.lines.add("_:" + result + " " + predicate(frame.statements.get(frame.next - 1)));
          result = null;
        }
        if (frame.next < frame.statements.size()) {
          Statement st = frame.statements.get(frame.next++);
          if (st.getSubject() instanceof BNode) {
            result = enterId((BNode) st.getSubject(), stack);
          } else {
            frame.lines.add(NTriplesUtil.toNTriplesString(st.getSubject()) + " " + predicate(st));
          }
        } else {
          stack.pop();
          visitingIds.remove(frame.node);
          Collections.sort(frame.lines);
          result = cyclic.containsKey(frame.node)
              ? cyclic.get(frame.node)
              : uuid5(NAMESPACE, VERSION + ":node\n" + scope + "\n" + frame.content + "\n"
                  + String.join("\n", frame.lines)).toString();
          ids.put(frame.node, result);
        }
      }
      return result;
    }

    /**
     * The id of a node if it is known, or its random id if it is being visited (it is in a
     * cycle); otherwise null, after pushing a frame that computes it.
     */
    private String enterId(BNode node, Deque<Frame> stack) {
      String known = ids.get(node);
      if (known != null) {
        return known;
      }
      if (!visitingIds.add(node)) {
        return cyclic.computeIfAbsent(node, k -> UUID.randomUUID().toString());
      }
      stack.push(new Frame(node, incoming.getOrDefault(node, Collections.emptyList()),
          content(node)));
      return null;
    }
  }

  private static String predicate(Statement st) {
    return NTriplesUtil.toNTriplesString(st.getPredicate());
  }

  /** A node being visited: the lines for its statements so far, and the next statement. */
  private static final class Frame {
    final BNode node;
    final List<Statement> statements;
    /** The node's content, for its id; null for its content. */
    final String content;
    final List<String> lines = new ArrayList<>();
    int next;

    Frame(BNode node, List<Statement> statements, String content) {
      this.node = node;
      this.statements = statements;
      this.content = content;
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
