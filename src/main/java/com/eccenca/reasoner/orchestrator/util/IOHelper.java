package com.eccenca.reasoner.orchestrator.util;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.formats.*;
import org.semanticweb.owlapi.io.FileDocumentSource;
import org.semanticweb.owlapi.io.StreamDocumentSource;
import org.semanticweb.owlapi.io.StreamDocumentTarget;
import org.semanticweb.owlapi.io.OWLOntologyDocumentSource;
import org.semanticweb.owlapi.io.UnparsableOntologyException;
import org.semanticweb.owlapi.rio.RioStorer;
import org.semanticweb.owlapi.util.OWLObjectDuplicator;

import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.Rio;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Helper methods for ontology I/O.
 */
public class IOHelper {

    private static final Logger logger = LoggerFactory.getLogger(IOHelper.class);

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
     * once its dependencies have loaded in a later pass. Entries that still
     * can't be loaded once no further progress is made are only an error if the
     * input actually needs them: loading the input then fails, and the error
     * lists every unresolved entry with its cause. Entries the input never
     * imports don't affect the run.
     *
     * Every catalog entry is loaded, used or not, so a catalog should list only the input's
     * imports closure. The cmem plugin builds its catalog exactly that way (from the graph
     * import tree), so nothing is loaded in vain there.
     *
     * A missing input file or catalog file is an error, and so is an import that can't be loaded.
     * An import that is neither in the catalog nor a local file is fetched from its IRI, e.g. from
     * the web, unless {@code localImportsOnly} is set: then it is an error without any request.
     */
    public static OWLOntology loadOntology(String ontologyPath, String catalogPath,
            boolean localImportsOnly) throws IOException {
        File ontologyFile = new File(ontologyPath);
        if (!ontologyFile.isFile()) {
            throw new FileNotFoundException("Input file not found: " + ontologyFile.getAbsolutePath());
        }
        File catalogFile = catalogPath != null ? new File(catalogPath) : null;
        if (catalogFile != null && !catalogFile.isFile()) {
            throw new FileNotFoundException("Catalog file not found: " + catalogFile.getAbsolutePath());
        }

        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        if (localImportsOnly) {
            Set<OWLOntologyFactory> factories = new LinkedHashSet<>();
            manager.getOntologyFactories().forEach(f -> factories.add(new LocalDocumentsOnly(f)));
            manager.setOntologyFactories(factories);
        }
        Map<String, String> unresolved = Collections.emptyMap();

        try {
            String requestedIri = null;

            if (catalogFile != null) {
                Map<String, File> entries = CatalogXmlIRIMapper.parseEntries(catalogFile);
                manager.setIRIMappers(Collections.singleton(new CatalogXmlIRIMapper(entries)));

                requestedIri = findIriForFile(entries, ontologyFile);

                // Exclude the top-level requested document itself - it must be
                // loaded last, via the explicit path below, so that everything
                // it might import (directly or transitively) is already
                // registered in the manager first.
                Map<String, File> toPreload = new LinkedHashMap<>(entries);
                if (requestedIri != null) {
                    toPreload.remove(requestedIri);
                }
                unresolved = preloadCatalogEntries(manager, toPreload);
                if (!unresolved.isEmpty()) {
                    logger.warn(describeUnresolved(unresolved)
                            + "\n(only an error if the input imports them)");
                }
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

            return loadDocument(manager, ontologyFile);
        } catch (OWLOntologyCreationException | UnloadableImportException e) {
            // UnloadableImportException is unchecked: an owl:imports that could not be loaded.
            String message = "Failed to load ontology: " + ontologyPath;
            if (!unresolved.isEmpty()) {
                message += "\n" + describeUnresolved(unresolved);
            }
            throw new IOException(message, e);
        } catch (NullPointerException e) {
            if (!EMPTY_OPERANDS.equals(e.getMessage())) {
                throw e;
            }
            // OWLAPI's parsers create the class expression of an owl:unionOf or
            // owl:intersectionOf with an empty list (rdf:nil), which OWL 1 allowed, and its
            // data factory then rejects it with this exception
            throw new IOException("Failed to load ontology: " + ontologyPath + ": an owl:unionOf "
                    + "or owl:intersectionOf has an empty list, which OWL 2 doesn't allow and "
                    + "OWLAPI can't read (https://github.com/owlcs/owlapi/issues/951). An empty "
                    + "union means owl:Nothing, an empty intersection owl:Thing; use these instead.",
                    e);
        }
    }

    /** The message of OWLAPI's exception for a union or intersection without operands. */
    private static final String EMPTY_OPERANDS = "operands cannot be null or empty";

    /**
     * As {@link #loadOntology(String, String, boolean)}, fetching imports that are neither in the
     * catalog nor local files from their IRIs.
     */
    public static OWLOntology loadOntology(String ontologyPath, String catalogPath) throws IOException {
        return loadOntology(ontologyPath, catalogPath, false);
    }

    /**
     * Load ontology from file only.
     */
    public static OWLOntology loadOntology(String ontologyPath) throws IOException {
        return loadOntology(ontologyPath, null);
    }

    /**
     * An ontology factory that only loads local files: any other document, e.g. an import from the
     * web that is not in the catalog, is an error, without a request. The input and the catalog's
     * documents are files; so is an import the catalog maps to a file.
     */
    private static final class LocalDocumentsOnly implements OWLOntologyFactory {
        private final OWLOntologyFactory factory;

        LocalDocumentsOnly(OWLOntologyFactory factory) {
            this.factory = factory;
        }

        @Override
        public OWLOntology loadOWLOntology(OWLOntologyManager manager,
                OWLOntologyDocumentSource documentSource, OWLOntologyCreationHandler handler,
                OWLOntologyLoaderConfiguration configuration) throws OWLOntologyCreationException {
            IRI document = documentSource.getDocumentIRI();
            if (!"file".equals(document.getScheme())) {
                throw new OWLOntologyCreationException("Not loaded: " + document
                        + " is neither in the catalog nor a local file (--local-imports-only)");
            }
            return factory.loadOWLOntology(manager, documentSource, handler, configuration);
        }

        @Override
        public OWLOntology createOWLOntology(OWLOntologyManager manager, OWLOntologyID ontologyID,
                IRI documentIRI, OWLOntologyCreationHandler handler)
                throws OWLOntologyCreationException {
            return factory.createOWLOntology(manager, ontologyID, documentIRI, handler);
        }

        @Override
        public boolean canCreateFromDocumentIRI(IRI documentIRI) {
            return factory.canCreateFromDocumentIRI(documentIRI);
        }

        @Override
        public boolean canAttemptLoading(OWLOntologyDocumentSource documentSource) {
            return factory.canAttemptLoading(documentSource);
        }

        @Override
        public void setLock(java.util.concurrent.locks.ReadWriteLock lock) {
            factory.setLock(lock);
        }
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
     * progress is made.
     *
     * @return the entries still unresolved after that point, IRI -> cause
     */
    private static Map<String, String> preloadCatalogEntries(OWLOntologyManager manager,
            Map<String, File> entries) {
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
                    OWLOntology loaded = loadDocument(manager, file);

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

        Map<String, String> unresolved = new LinkedHashMap<>();
        for (String iri : remaining) {
            unresolved.put(iri, lastErrors.getOrDefault(iri, "unknown reason"));
        }
        return unresolved;
    }

    /**
     * Load a document in the format of its extension, decompressing it if it ends with .gz.
     *
     * RDF/XML, the format of .owl, .xml and any extension that names no format, is only the
     * likeliest one: Protégé also saves OWL/XML or functional syntax as .owl, for example. Such
     * a document that RDF/XML can't read is loaded in the format OWLAPI detects. If no format
     * can read it, the error is the one for RDF/XML, as OWLAPI's would list every parser's.
     */
    private static OWLOntology loadDocument(OWLOntologyManager manager, File file)
            throws OWLOntologyCreationException, IOException {
        OWLDocumentFormat format = getFormat(getFormatName(file));
        if (format instanceof TurtleDocumentFormat) {
            // OWLAPI's own Turtle parser drops the backslash of escapes such as \n in strings
            // ("a\nb" becomes "anb"); RDF4J's, which OWLAPI also includes, reads them.
            format = new RioTurtleDocumentFormat();
        }
        try {
            return loadDocument(manager, file, format);
        } catch (UnparsableOntologyException e) {
            if (!(format instanceof RDFXMLDocumentFormat)) {
                throw e;
            }
            OWLOntology ontology;
            try {
                ontology = loadDocument(manager, file, null);
            } catch (UnparsableOntologyException notDetected) {
                throw e;
            }
            logger.info("{} is not RDF/XML; read it as {}.", file.getName(),
                    manager.getOntologyFormat(ontology).getKey());
            return ontology;
        }
    }

    /** Load a document in the given format, or in the one OWLAPI detects if it is null. */
    private static OWLOntology loadDocument(OWLOntologyManager manager, File file,
            OWLDocumentFormat format) throws OWLOntologyCreationException, IOException {
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".gz")) {
            try (FileInputStream fis = new FileInputStream(file);
                    GZIPInputStream gis = new GZIPInputStream(fis)) {
                OWLOntologyDocumentSource source =
                        new StreamDocumentSource(gis, IRI.create(file), format, null);
                return manager.loadOntologyFromOntologyDocument(source);
            }
        }
        OWLOntologyDocumentSource source = new FileDocumentSource(file, format);
        return manager.loadOntologyFromOntologyDocument(source);
    }

    private static String describeUnresolved(Map<String, String> unresolved) {
        StringBuilder sb = new StringBuilder("Could not preload catalog entries:");
        for (Map.Entry<String, String> e : unresolved.entrySet()) {
            sb.append("\n  ").append(e.getKey()).append(" -> ").append(e.getValue());
        }
        return sb.toString();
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
     * disable addMissingTypes. The output is post-processed like {@link #saveOntology}.
     */
    public static void saveAxiomsAsOntology(OWLOntologyManager manager, Set<OWLAxiom> axioms,
            File outputFile, OWLDocumentFormat format) throws IOException {
        saveAxiomsAsOntology(manager, axioms, outputFile, format, null);
    }

    /**
     * Like {@link #saveAxiomsAsOntology(OWLOntologyManager, Set, File, OWLDocumentFormat)},
     * replacing blank nodes with IRIs if a skolemizer is given (see {@link Skolemizer}).
     */
    public static void saveAxiomsAsOntology(OWLOntologyManager manager, Set<OWLAxiom> axioms,
            File outputFile, OWLDocumentFormat format, Skolemizer skolemizer) throws IOException {
        try {
            OWLOntology ontology = manager.createOntology(axioms);
            write(ontology, format, outputFile, skolemizer);
        } catch (OWLOntologyCreationException e) {
            throw new IOException("Failed to save axioms: " + outputFile, e);
        }
    }

    /**
     * Save an ontology to a file path.
     */
    public static void saveOntology(OWLOntology ontology, String outputPath) throws IOException {
        File outputFile = new File(outputPath);
        saveOntology(ontology, outputFile);
    }

    /**
     * Save an ontology to a file. The format is chosen from the file extension; a trailing
     * ".gz" (e.g. "out.nt.gz") gzip-compresses the output and picks the format from the
     * extension before it.
     */
    public static void saveOntology(OWLOntology ontology, File outputFile) throws IOException {
        saveOntology(ontology, outputFile, (Skolemizer) null);
    }

    /**
     * Like {@link #saveOntology(OWLOntology, File)}, replacing blank nodes with IRIs if a
     * skolemizer is given (see {@link Skolemizer}). Skolemizing needs an RDF format: N-Triples,
     * Turtle or RDF/XML (see {@link #checkSkolemizable(File)}).
     */
    public static void saveOntology(OWLOntology ontology, File outputFile, Skolemizer skolemizer)
            throws IOException {
        OWLDocumentFormat format = getFormat(getFormatName(outputFile));
        if (format instanceof RDFDocumentFormat) {
            ((RDFDocumentFormat) format).setAddMissingTypes(false);
        }
        write(ontology, format, outputFile, skolemizer);
    }

    /**
     * Throws if the output format chosen by the file's extension can't be skolemized, so that
     * callers can reject the option before doing any work.
     */
    public static void checkSkolemizable(File outputFile) {
        if (rdfFormat(getFormat(getFormatName(outputFile))) == null) {
            throw new IllegalArgumentException("Blank nodes can only be replaced in RDF output "
                    + "(.nt, .ttl, .owl, .xml), not in " + outputFile.getName());
        }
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
        write(ontology, format, outputFile, null);
    }

    /**
     * Render the ontology, replace its blank nodes if a skolemizer is given, clean it up if it is
     * N-Triples (see {@link NTriplesCleanupStream}) and write it to the file, gzip-compressed
     * if the file name ends in ".gz".
     */
    private static void write(OWLOntology ontology, OWLDocumentFormat format, File outputFile,
            Skolemizer skolemizer) throws IOException {
        RDFFormat rdfFormat = null;
        if (skolemizer != null) {
            rdfFormat = rdfFormat(format);
            if (rdfFormat == null) {
                throw new IllegalArgumentException("Blank nodes can only be replaced in RDF "
                        + "output (N-Triples, Turtle, RDF/XML), not in " + format.getKey());
            }
        }

        if (format instanceof RDFDocumentFormat) {
            unshareAnonymousExpressions(ontology);
        }

        File parent = outputFile.getAbsoluteFile().getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        try (OutputStream file = new BufferedOutputStream(
                outputFile.getName().toLowerCase(Locale.ROOT).endsWith(".gz")
                        ? new GZIPOutputStream(new FileOutputStream(outputFile))
                        : new FileOutputStream(outputFile))) {
            if (skolemizer != null) {
                skolemize(ontology, format, rdfFormat, skolemizer, file, outputFile);
            } else if (format instanceof NTriplesDocumentFormat) {
                // Streamed: the output is never held in memory as a whole.
                try (NTriplesCleanupStream cleanup = new NTriplesCleanupStream(file)) {
                    render(ontology, format, cleanup, outputFile);
                }
            } else {
                render(ontology, format, file, outputFile);
            }
        }
    }

    /**
     * Write the ontology with its blank nodes replaced (see {@link Skolemizer}). Its triples are
     * rendered once and passed to the skolemizer, which writes those without blank nodes at once;
     * so only the triples involving blank nodes are held in memory, not the whole document.
     */
    private static void skolemize(OWLOntology ontology, OWLDocumentFormat format,
            RDFFormat rdfFormat, Skolemizer skolemizer, OutputStream file, File outputFile)
            throws IOException {
        NTriplesDocumentFormat nt = new NTriplesDocumentFormat();
        if (format instanceof RDFDocumentFormat) {
            nt.setAddMissingTypes(((RDFDocumentFormat) format).isAddMissingTypes());
        }
        Map<String, String> namespaces = new LinkedHashMap<>();
        if (format instanceof PrefixDocumentFormat) {
            ((PrefixDocumentFormat) format).getPrefixName2PrefixMap().forEach(
                    (prefix, namespace) -> namespaces.put(
                            prefix.endsWith(":") ? prefix.substring(0, prefix.length() - 1)
                                    : prefix,
                            namespace));
        }
        if (format instanceof NTriplesDocumentFormat) {
            try (NTriplesCleanupStream cleanup = new NTriplesCleanupStream(file)) {
                renderSkolemized(ontology, nt, skolemizer.handler(
                        Rio.createWriter(rdfFormat, cleanup), namespaces), outputFile);
            }
        } else {
            renderSkolemized(ontology, nt, skolemizer.handler(
                    Rio.createWriter(rdfFormat, file), namespaces), outputFile);
        }
    }

    /**
     * Render the ontology's triples into the handler, then let it write the replaced ones, after
     * the renderer has let go of the triples it rendered. A RioStorer with a handler writes
     * nothing to the stream it is given.
     */
    private static void renderSkolemized(OWLOntology ontology, NTriplesDocumentFormat format,
            Skolemizer.Handler handler, File outputFile) throws IOException {
        try {
            new RioStorer(new NTriplesDocumentFormatFactory(), handler).storeOntology(ontology,
                    new StreamDocumentTarget(OutputStream.nullOutputStream()), format);
        } catch (OWLOntologyStorageException e) {
            throw new IOException("Failed to save ontology: " + outputFile, e);
        }
        handler.finish();
    }

    /**
     * Give each axiom its own copy of its anonymous class and property expressions. OWLAPI's RDF
     * writer maps an anonymous expression to a blank node by object identity, so axioms sharing
     * one expression object (as elk_emr's materialized restrictions do) would share one blank
     * node. OWL 2's mapping to RDF allows that, but it ties the axioms together: in a triple
     * store, removing or changing one axiom's triples would change the others. The axioms stay
     * equal; only the objects in the ontology are replaced.
     */
    static void unshareAnonymousExpressions(OWLOntology ontology) {
        OWLOntologyManager manager = ontology.getOWLOntologyManager();
        OWLObjectDuplicator duplicator = new OWLObjectDuplicator(manager);
        // Axioms with anonymous individuals are left as they are: those must keep their identity.
        List<OWLAxiom> shared = ontology.axioms()
                .filter(ax -> ax.nestedClassExpressions().anyMatch(OWLClassExpression::isAnonymous)
                        || ax instanceof OWLObjectPropertyAxiom
                        || ax instanceof OWLSubPropertyChainOfAxiom)
                .filter(ax -> !ax.anonymousIndividuals().findAny().isPresent())
                .collect(java.util.stream.Collectors.toList());
        if (shared.isEmpty()) {
            return;
        }
        List<OWLAxiom> copies = new ArrayList<>(shared.size());
        for (OWLAxiom ax : shared) {
            copies.add(duplicator.duplicateObject(ax));
        }
        manager.removeAxioms(ontology, shared);
        manager.addAxioms(ontology, copies);
    }

    private static void render(OWLOntology ontology, OWLDocumentFormat format, OutputStream out,
            File outputFile) throws IOException {
        try {
            ontology.getOWLOntologyManager().saveOntology(ontology, format, out);
        } catch (OWLOntologyStorageException e) {
            throw new IOException("Failed to save ontology: " + outputFile, e);
        }
    }

    /**
     * Clean up N-Triples output:
     *  - drop the synthetic `<iri> rdf:type owl:Ontology` header triple (callers annotate the
     *    real output graph IRI separately, so this is redundant and about the wrong subject),
     *  - drop OWLAPI's cosmetic section-banner comments (RDFRendererBase writes blocks like
     *    "# ## Individuals ##" even for N-Triples output; per the N-Triples grammar `#` starts a
     *    comment to end-of-line, so these carry no semantic content - but they're still noise,
     *    especially since callers often append more triples onto this same file afterward),
     *  - collapse any run of now-blank lines left behind by the above into at most one blank
     *    line, so removed banners don't leave visible gaps.
     *
     * Only N-Triples is line-based (every literal is on one line), so only N-Triples can be
     * filtered line by line; in Turtle or RDF/XML a line starting with "#" may be part of a
     * multi-line literal.
     */
    private static final class NTriplesCleanupStream extends FilterOutputStream {
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();
        private int pendingBlankLines = 0;
        private boolean wroteAnything = false;

        NTriplesCleanupStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            if (b == '\n') {
                endLine();
            } else {
                line.write(b);
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            int start = off;
            for (int i = off; i < off + len; i++) {
                if (b[i] == '\n') {
                    line.write(b, start, i - start);
                    endLine();
                    start = i + 1;
                }
            }
            line.write(b, start, off + len - start);
        }

        private void endLine() throws IOException {
            String text = line.toString(StandardCharsets.UTF_8);
            line.reset();
            if (text.endsWith("\r")) {
                text = text.substring(0, text.length() - 1);
            }
            String trimmed = text.trim();
            if (text.contains("rdf-syntax-ns#type>") && text.contains("2002/07/owl#Ontology>")) {
                return;
            }
            if (trimmed.startsWith("#")) {
                return;
            }
            if (trimmed.isEmpty()) {
                // Written only if a non-blank line follows (at most one, never at the end).
                pendingBlankLines = wroteAnything ? 1 : pendingBlankLines;
                return;
            }
            if (pendingBlankLines > 0) {
                out.write('\n');
                pendingBlankLines = 0;
            }
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.write('\n');
            wroteAnything = true;
        }

        @Override
        public void close() throws IOException {
            if (line.size() > 0) {
                endLine();
            }
            flush();
            // The underlying file stream is closed by the caller.
        }
    }

    /** The RDF4J format matching an OWLAPI RDF format, or null for non-RDF formats. */
    private static RDFFormat rdfFormat(OWLDocumentFormat format) {
        if (format instanceof NTriplesDocumentFormat) {
            return RDFFormat.NTRIPLES;
        }
        if (format instanceof TurtleDocumentFormat) {
            return RDFFormat.TURTLE;
        }
        if (format instanceof RDFXMLDocumentFormat) {
            return RDFFormat.RDFXML;
        }
        return null;
    }

    /**
     * Get the format name from a file name.
     */
    private static String getFormatName(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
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
