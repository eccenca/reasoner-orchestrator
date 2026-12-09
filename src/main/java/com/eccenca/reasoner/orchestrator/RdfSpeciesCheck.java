package com.eccenca.reasoner.orchestrator;

import org.eclipse.rdf4j.model.Resource;
import org.eclipse.rdf4j.model.Statement;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.model.vocabulary.OWL;
import org.eclipse.rdf4j.model.vocabulary.RDF;
import org.eclipse.rdf4j.model.vocabulary.RDFS;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.RDFParser;
import org.eclipse.rdf4j.rio.Rio;
import org.eclipse.rdf4j.rio.helpers.AbstractRDFHandler;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.formats.RioRDFDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * The conditions OWL 2 puts on an RDF graph for it to be an OWL 2 DL ontology, which OWLAPI's
 * profile checkers can't see because OWLAPI's parser is lenient: it fills in missing
 * declarations and accepts documents without an ontology header.
 *
 * Checked, following "OWL 2 Mapping to RDF Graphs":
 *
 * - every RDF document has exactly one ontology header, a node of type owl:Ontology (section
 *   3.1.2: "It MUST be possible to match exactly one such pattern");
 * - every class, property and datatype is declared (Tables 6 and 7, including annotated
 *   declarations and the OWL 1 compatibility declarations); named individuals need not be.
 *
 * Each document is read once as a stream; only the declared IRIs and the ontology headers are
 * kept. Documents in other syntaxes, and documents not loaded from a file, are not read: their
 * declarations are taken from the loaded ontology.
 */
final class RdfSpeciesCheck {

  private static final Logger logger = LoggerFactory.getLogger(RdfSpeciesCheck.class);

  /** Table 7: the types that declare an entity, and the kind they declare. */
  private static final Map<String, EntityType<?>> DECLARATIONS = Map.of(
      OWL.CLASS.stringValue(), EntityType.CLASS,
      RDFS.DATATYPE.stringValue(), EntityType.DATATYPE,
      OWL.OBJECTPROPERTY.stringValue(), EntityType.OBJECT_PROPERTY,
      OWL.DATATYPEPROPERTY.stringValue(), EntityType.DATA_PROPERTY,
      OWL.ANNOTATIONPROPERTY.stringValue(), EntityType.ANNOTATION_PROPERTY,
      // Table 6: OWL 1 compatibility
      OWL.ONTOLOGYPROPERTY.stringValue(), EntityType.ANNOTATION_PROPERTY,
      OWL.INVERSEFUNCTIONALPROPERTY.stringValue(), EntityType.OBJECT_PROPERTY,
      OWL.TRANSITIVEPROPERTY.stringValue(), EntityType.OBJECT_PROPERTY,
      OWL.SYMMETRICPROPERTY.stringValue(), EntityType.OBJECT_PROPERTY);

  private RdfSpeciesCheck() {}

  /** Why the ontology's RDF graph is only OWL 2 Full; empty if these conditions hold. */
  static List<String> violations(OWLOntology ontology) {
    List<String> violations = new ArrayList<>();
    Set<String> declared = new HashSet<>();
    for (OWLOntology document : ontology.getImportsClosure()) {
      IRI documentIri = document.getOWLOntologyManager().getOntologyDocumentIRI(document);
      RDFFormat format = rdfFormat(document);
      if (format == null || !"file".equals(documentIri.getScheme())) {
        document.axioms(org.semanticweb.owlapi.model.AxiomType.DECLARATION)
            .forEach(d -> declared.add(key(d.getEntity())));
        continue;
      }
      File file = new File(documentIri.toURI());
      try {
        Document doc = read(file, format, documentIri.toString(), declared);
        if (doc.triples > 0 && doc.headers != 1) {
          violations.add(file.getName() + ": " + (doc.headers == 0
              ? "no ontology header (a node of type owl:Ontology)"
              : doc.headers + " ontology headers, but exactly one is allowed"));
        }
      } catch (IOException | RuntimeException e) {
        // OWLAPI read it, but RDF4J can't: don't judge what can't be read.
        logger.debug("Could not read {} for the RDF check: {}", file, e.getMessage());
        document.axioms(org.semanticweb.owlapi.model.AxiomType.DECLARATION)
            .forEach(d -> declared.add(key(d.getEntity())));
      }
    }
    ontology.signature(Imports.INCLUDED)
        .filter(e -> !e.isOWLNamedIndividual() && !e.isBuiltIn())
        .filter(e -> !declared.contains(key(e)))
        .sorted()
        .forEach(e -> violations.add("undeclared " + e.getEntityType().getPrintName()
            .toLowerCase(Locale.ROOT) + ": " + e.getIRI()));
    return violations;
  }

  private static String key(OWLEntity entity) {
    return key(entity.getEntityType(), entity.getIRI().toString());
  }

  private static String key(EntityType<?> type, String iri) {
    return type.getName() + " " + iri;
  }

  /** The RDF4J format of a document OWLAPI read from RDF; null for other syntaxes. */
  private static RDFFormat rdfFormat(OWLOntology document) {
    OWLDocumentFormat format = document.getOWLOntologyManager().getOntologyFormat(document);
    if (format instanceof RioRDFDocumentFormat) {
      // N-Triples, and the RDF formats OWLAPI detects with RDF4J's parsers
      return ((RioRDFDocumentFormat) format).getRioFormat();
    }
    if (format instanceof TurtleDocumentFormat) {
      return RDFFormat.TURTLE;
    }
    if (format instanceof RDFXMLDocumentFormat) {
      return RDFFormat.RDFXML;
    }
    return null;
  }

  private static final class Document {
    long triples;
    int headers;
  }

  /** Stream the document: count its ontology headers and collect its declarations. */
  private static Document read(File file, RDFFormat format, String baseIri, Set<String> declared)
      throws IOException {
    Document doc = new Document();
    Set<Resource> headers = new HashSet<>();
    // Annotated declarations (Table 7): an owl:Axiom node with annotatedSource x,
    // annotatedProperty rdf:type and annotatedTarget owl:Class etc.
    Map<Resource, Map<String, Value>> reified = new HashMap<>();
    RDFParser parser = Rio.createParser(format);
    parser.setRDFHandler(new AbstractRDFHandler() {
      @Override
      public void handleStatement(Statement st) {
        doc.triples++;
        if (st.getPredicate().equals(RDF.TYPE)) {
          if (st.getObject().equals(OWL.ONTOLOGY)) {
            headers.add(st.getSubject());
          }
          EntityType<?> type = DECLARATIONS.get(st.getObject().stringValue());
          if (type != null) {
            declared.add(key(type, st.getSubject().stringValue()));
          }
        } else if (st.getPredicate().equals(OWL.ANNOTATEDSOURCE)
            || st.getPredicate().equals(OWL.ANNOTATEDPROPERTY)
            || st.getPredicate().equals(OWL.ANNOTATEDTARGET)) {
          reified.computeIfAbsent(st.getSubject(), s -> new HashMap<>())
              .put(st.getPredicate().stringValue(), st.getObject());
        }
      }
    });
    try (InputStream in = open(file)) {
      parser.parse(in, baseIri);
    }
    for (Map<String, Value> axiom : reified.values()) {
      Value source = axiom.get(OWL.ANNOTATEDSOURCE.stringValue());
      Value target = axiom.get(OWL.ANNOTATEDTARGET.stringValue());
      if (source != null && target != null
          && RDF.TYPE.equals(axiom.get(OWL.ANNOTATEDPROPERTY.stringValue()))) {
        EntityType<?> type = DECLARATIONS.get(target.stringValue());
        if (type != null) {
          declared.add(key(type, source.stringValue()));
        }
      }
    }
    doc.headers = headers.size();
    return doc;
  }

  private static InputStream open(File file) throws IOException {
    InputStream in = new BufferedInputStream(new FileInputStream(file));
    return file.getName().endsWith(".gz") ? new GZIPInputStream(in) : in;
  }
}
