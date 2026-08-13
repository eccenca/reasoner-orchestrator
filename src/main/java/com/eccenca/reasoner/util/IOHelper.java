package com.eccenca.reasoner.util;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.formats.*;
import org.semanticweb.owlapi.io.FileDocumentSource;
import org.semanticweb.owlapi.io.StreamDocumentSource;
import org.semanticweb.owlapi.io.OWLOntologyDocumentSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * Helper methods for ontology I/O.
 */
public class IOHelper {

    /**
     * Load an ontology from a file path with optional catalog.
     *
     * If a catalog is given, every OTHER document listed in it (i.e. everything
     * except the requested top-level file itself) is pre-loaded into the same
     * manager first, each with an explicitly determined format (OWL API's
     * auto-detection does not reliably recognize N-Triples).
     *
     * This ordering matters: OWL API's RDF-based parser resolves owl:imports
     * EAGERLY, mid-parse, via the manager's own internal loadOntology(IRI) call
     * - which has no format information and falls back to auto-detection. If
     * the top-level file were preloaded first (or not excluded), parsing it
     * would trigger that eager, un-formatted import load before its own import
     * targets ever got a chance to be preloaded with an explicit format. By
     * preloading only the *other* catalog entries first, every import target
     * is already registered in the manager (matched by ontology IRI) by the
     * time the top-level document is finally parsed, so the eager import
     * resolution reuses the already-loaded ontology instead of re-parsing
     * (and mis-detecting the format of) the raw file itself.
     *
     * Import chains may be arbitrarily deep (e.g. data -> vocab -> vocab2 ->
     * vocab3) and entries are not necessarily listed in dependency order in
     * the catalog, so preloading is done in repeated passes: an entry whose
     * own imports aren't registered yet will fail this pass and is retried
     * once its dependencies have loaded in a later pass. If nothing can make
     * further progress and entries remain unresolved, that's a genuine error
     * (missing file, malformed content, or an import target with no catalog
     * entry at all) and is reported loudly rather than silently ignored.
     */
    public static OWLOntology loadOntology(String ontologyPath, String catalogPath) throws IOException {
        File ontologyFile = new File(ontologyPath);
        File catalogFile = catalogPath != null ? new File(catalogPath) : null;

        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();

        try {
            String requestedIri = null;

            if (catalogFile != null && catalogFile.isFile()) {
                manager.setIRIMappers(java.util.Collections
                        .singleton(new CatalogXmlIRIMapper(catalogFile)));

                Map<String, File> entries = parseCatalogEntries(catalogFile);
                requestedIri = findIriForFile(entries, ontologyFile);

                // Exclude the top-level requested document itself - it must be
                // loaded last, via the explicit path below, so that everything
                // it might import (directly or transitively) is already
                // registered in the manager first.
                Map<String, File> toPreload = new LinkedHashMap<>(entries);
                if (requestedIri != null) {
                    toPreload.remove(requestedIri);
                }
                preloadCatalogEntries(manager, toPreload);
            }

            // If the requested file was already pulled in during preload (e.g.
            // because something else imports it too), reuse that instance
            // instead of loading it a second time.
            if (requestedIri != null) {
                OWLOntology existing = manager.getOntology(IRI.create(requestedIri));
                if (existing != null) {
                    return existing;
                }
            }

            String formatName = getFormatName(ontologyFile);
            OWLDocumentFormat format = getFormat(formatName);

            if (ontologyFile.getPath().endsWith(".gz")) {
                try (FileInputStream fis = new FileInputStream(ontologyFile);
                        GZIPInputStream gis = new GZIPInputStream(fis)) {
                    OWLOntologyDocumentSource source =
                            new StreamDocumentSource(gis, IRI.create(ontologyFile), format, null);
                    return manager.loadOntologyFromOntologyDocument(source);
                }
            }

            OWLOntologyDocumentSource source = new FileDocumentSource(ontologyFile, format);
            return manager.loadOntologyFromOntologyDocument(source);
        } catch (OWLOntologyCreationException e) {
            throw new IOException("Failed to load ontology: " + ontologyPath, e);
        }
    }

    /**
     * Load ontology from file only.
     */
    public static OWLOntology loadOntology(String ontologyPath) throws IOException {
        return loadOntology(ontologyPath, null);
    }

    /**
     * Parse a simple OASIS XML catalog (as produced by the Python plugin side)
     * into a map of ontology IRI -> resolved local file.
     */
    private static Map<String, File> parseCatalogEntries(File catalogFile) throws IOException {
        Map<String, File> entries = new LinkedHashMap<>();
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder builder = dbf.newDocumentBuilder();
            Document doc = builder.parse(catalogFile);

            NodeList uriNodes = doc.getElementsByTagName("uri");
            File baseDir = catalogFile.getParentFile();

            for (int i = 0; i < uriNodes.getLength(); i++) {
                Element el = (Element) uriNodes.item(i);
                String iri = el.getAttribute("name");
                String relPath = el.getAttribute("uri");
                if (iri == null || iri.isEmpty() || relPath == null || relPath.isEmpty()) {
                    continue;
                }
                File resolved = baseDir != null ? new File(baseDir, relPath) : new File(relPath);
                entries.put(iri, resolved);
            }
        } catch (Exception e) {
            throw new IOException("Failed to parse catalog: " + catalogFile, e);
        }
        return entries;
    }

    /**
     * Find the catalog IRI whose mapped file matches the given file.
     */
    private static String findIriForFile(Map<String, File> entries, File file) {
        String targetPath;
        try {
            targetPath = file.getCanonicalPath();
        } catch (IOException e) {
            targetPath = file.getAbsolutePath();
        }
        for (Map.Entry<String, File> e : entries.entrySet()) {
            String entryPath;
            try {
                entryPath = e.getValue().getCanonicalPath();
            } catch (IOException ex) {
                entryPath = e.getValue().getAbsolutePath();
            }
            if (entryPath.equals(targetPath)) {
                return e.getKey();
            }
        }
        return null;
    }

    /**
     * Load every given document into the manager, explicitly formatted, so
     * that later import resolution (including OWL API's eager, mid-parse
     * import loading) finds an already-loaded ontology instead of re-parsing
     * (and mis-detecting the format of) the raw file.
     *
     * Documents may import each other in either order, at any chain depth, and
     * may themselves fail to load until their own (possibly nested) imports
     * are already present - so this makes repeated passes until no further
     * progress is made. Any entry still unresolved after that point is a
     * genuine error and is reported with the specific IRIs and underlying
     * causes, rather than silently proceeding with a gap.
     */
    private static void preloadCatalogEntries(OWLOntologyManager manager, Map<String, File> entries)
            throws IOException {
        Set<String> remaining = new LinkedHashSet<>(entries.keySet());
        Map<String, String> lastErrors = new LinkedHashMap<>();

        boolean progress = true;
        while (progress && !remaining.isEmpty()) {
            progress = false;
            Iterator<String> it = remaining.iterator();
            while (it.hasNext()) {
                String iri = it.next();
                if (manager.getOntology(IRI.create(iri)) != null) {
                    it.remove();
                    progress = true;
                    continue;
                }
                File file = entries.get(iri);
                if (file == null || !file.isFile()) {
                    lastErrors.put(iri, "no local file mapped in catalog, or file does not exist"
                            + (file != null ? (": " + file.getAbsolutePath()) : ""));
                    continue;
                }
                try {
                    String formatName = getFormatName(file);
                    OWLDocumentFormat format = getFormat(formatName);
                    OWLOntologyDocumentSource source = new FileDocumentSource(file, format);
                    OWLOntology loaded = manager.loadOntologyFromOntologyDocument(source);

                    // An empty (or IRI-less) document loads as an anonymous ontology, so it is
                    // NOT registered under the catalog IRI. A later owl:imports of that IRI would
                    // then fail to match it and OWL API would try to re-load the raw file with no
                    // format hint (which fails on, e.g., an empty .nt). Give it the catalog IRI so
                    // the import resolves to this already-loaded ontology instead.
                    if (!loaded.getOntologyID().getOntologyIRI().isPresent()) {
                        manager.applyChange(new SetOntologyID(loaded, new OWLOntologyID(IRI.create(iri))));
                    }
                    it.remove();
                    progress = true;
                } catch (Exception e) {
                    // Likely still missing one of its own (possibly nested)
                    // imports; retry in a later pass once other entries have
                    // loaded. Record the error in case it never resolves.
                    lastErrors.put(iri, e.getMessage());
                }
            }
        }

        if (!remaining.isEmpty()) {
            StringBuilder sb = new StringBuilder("Failed to preload catalog entries:");
            for (String iri : remaining) {
                sb.append("\n  ").append(iri).append(" -> ")
                        .append(lastErrors.getOrDefault(iri, "unknown reason"));
            }
            throw new IOException(sb.toString());
        }
    }

    /**
     * Save a set of axioms - e.g. the union of an explain run's justification axioms, as
     * exposed by {@code ExplainOperation.Result#axioms} - as a standalone ontology document.
     *
     * This is deliberately NOT "save the loaded ontology" or "save its imports closure": the
     * caller already knows exactly which axioms it cares about (typically: exactly what the
     * corresponding Markdown explanation was built from), and this just serializes that set
     * as-is, in a throwaway anonymous ontology.
     *
     * Missing entity types (owl:Class, owl:NamedIndividual, ...) are left for the writer to
     * infer from how each entity is used, since a bare axiom set like this typically carries no
     * explicit Declaration axioms of its own - so, unlike {@link #saveOntology}, this does NOT
     * disable addMissingTypes. The synthetic ontology-header triple (`<iri> a owl:Ontology`) is
     * still stripped, since callers typically annotate the real output graph IRI separately.
     */
    public static void saveAxiomsAsOntology(OWLOntologyManager manager, Set<OWLAxiom> axioms,
            File outputFile, OWLDocumentFormat format) throws IOException {
        try {
            OWLOntology ontology = manager.createOntology(axioms);
            manager.saveOntology(ontology, format, IRI.create(outputFile));
        } catch (OWLOntologyCreationException | OWLOntologyStorageException e) {
            throw new IOException("Failed to save axioms: " + outputFile, e);
        }
        stripOntologyHeaderTriple(outputFile);
    }

    /**
     * Save an ontology to a file path.
     */
    public static void saveOntology(OWLOntology ontology, String outputPath) throws IOException {
        File outputFile = new File(outputPath);
        saveOntology(ontology, outputFile);
    }

    /**
     * Save an ontology to a file.
     */
    public static void saveOntology(OWLOntology ontology, File outputFile) throws IOException {
        String formatName = getFormatName(outputFile);
        OWLDocumentFormat format = getFormat(formatName);
        saveOntology(ontology, outputFile, format);
    }

    /**
     * Save an ontology to a file using an explicitly given format, rather than one inferred
     * from the file's extension. Useful for callers (like ExplainCommand's --output/--format)
     * that let the format be chosen independently of the output file name.
     */
    public static void saveOntology(OWLOntology ontology, File outputFile, OWLDocumentFormat format)
            throws IOException {
        if (format instanceof RDFDocumentFormat) {
            ((RDFDocumentFormat) format).setAddMissingTypes(false);
        }
        try {
            ontology.getOWLOntologyManager().saveOntology(ontology, format, IRI.create(outputFile));
        } catch (OWLOntologyStorageException e) {
            throw new IOException("Failed to save ontology: " + outputFile, e);
        }
        stripOntologyHeaderTriple(outputFile);
    }

    /**
     * Post-process a saved ontology file:
     *  - drop the synthetic `<iri> rdf:type owl:Ontology` header triple (callers annotate the
     *    real output graph IRI separately, so this is redundant and about the wrong subject),
     *  - drop OWLAPI's cosmetic section-banner comments (RDFRendererBase writes blocks like
     *    "# ## Individuals ##" even for N-Triples output; per the N-Triples/Turtle grammar `#`
     *    starts a comment to end-of-line, so these carry no semantic content and any consumer
     *    ignores them - but they're still noise, especially since callers often append more
     *    triples onto this same file afterward),
     *  - collapse any run of now-blank lines left behind by the above into at most one blank
     *    line, so removed banners don't leave visible gaps.
     */
    private static void stripOntologyHeaderTriple(File file) throws IOException {
        List<String> kept = new ArrayList<>();
        boolean lastWasBlank = false;
        for (String line : java.nio.file.Files.readAllLines(file.toPath())) {
            if (line.contains("rdf-syntax-ns#type>") && line.contains("2002/07/owl#Ontology>")) {
                continue;
            }
            if (line.trim().startsWith("#")) {
                continue;
            }
            boolean isBlank = line.trim().isEmpty();
            if (isBlank && lastWasBlank) {
                continue;
            }
            kept.add(line);
            lastWasBlank = isBlank;
        }
        while (!kept.isEmpty() && kept.get(kept.size() - 1).trim().isEmpty()) {
            kept.remove(kept.size() - 1);
        }
        java.nio.file.Files.write(file.toPath(), kept);
    }

    /**
     * Get the format name from a file name.
     */
    private static String getFormatName(File file) {
        String name = file.getName().toLowerCase();
        if (name.endsWith(".gz")) {
            name = name.substring(0, name.lastIndexOf("."));
        }
        int dotIndex = name.lastIndexOf(".");
        if (dotIndex > 0) {
            return name.substring(dotIndex + 1);
        }
        return "owl"; // default
    }

    /**
     * Get the document format from a format name.
     */
    private static OWLDocumentFormat getFormat(String formatName) {
        switch (formatName) {
            case "obo":
                return new OBODocumentFormat();
            case "owl":
            case "xml":
                return new RDFXMLDocumentFormat();
            case "ttl":
            case "turtle":
                return new TurtleDocumentFormat();
            case "nt":
            case "ntriples":
                return new NTriplesDocumentFormat();
            case "owx":
            case "owlxml":
                return new OWLXMLDocumentFormat();
            case "omn":
            case "manchester":
                return new ManchesterSyntaxDocumentFormat();
            case "ofn":
            case "functional":
                return new FunctionalSyntaxDocumentFormat();
            default:
                return new RDFXMLDocumentFormat();
        }
    }
}
