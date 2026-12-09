package com.eccenca.reasoner.orchestrator.util;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntologyIRIMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A simple IRI mapper for catalog-v001.xml files: each {@code <uri name="ontology IRI"
 * uri="file"/>} entry maps that exact ontology IRI to the file, resolved relative to the
 * catalog's own directory. IRIs without an entry are not mapped.
 */
public class CatalogXmlIRIMapper implements OWLOntologyIRIMapper {

    private static final Logger logger = LoggerFactory.getLogger(CatalogXmlIRIMapper.class);

    private final Map<IRI, IRI> iriMap = new HashMap<>();

    public CatalogXmlIRIMapper(File catalogFile) throws IOException {
        this(parseEntries(catalogFile));
    }

    /**
     * @param entries ontology IRI -> local file, as returned by {@link #parseEntries(File)}
     */
    public CatalogXmlIRIMapper(Map<String, File> entries) {
        for (Map.Entry<String, File> e : entries.entrySet()) {
            iriMap.put(IRI.create(e.getKey()), IRI.create(e.getValue()));
        }
    }

    /**
     * Parse a simple OASIS XML catalog (as produced by the Python plugin side) into a map of
     * ontology IRI -> local file, in catalog order. Relative file paths are resolved against the
     * catalog's directory. DOCTYPE declarations are rejected, so a catalog cannot pull in
     * external entities.
     */
    public static Map<String, File> parseEntries(File catalogFile) throws IOException {
        Map<String, File> entries = new LinkedHashMap<>();
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setXIncludeAware(false);
            dbf.setExpandEntityReferences(false);
            DocumentBuilder builder = dbf.newDocumentBuilder();
            Document doc = builder.parse(catalogFile);

            NodeList uriNodes = doc.getElementsByTagName("uri");
            File baseDir = catalogFile.getAbsoluteFile().getParentFile();

            for (int i = 0; i < uriNodes.getLength(); i++) {
                Element el = (Element) uriNodes.item(i);
                String iri = el.getAttribute("name");
                String path = el.getAttribute("uri");
                if (iri.isEmpty() || path.isEmpty()) {
                    continue;
                }
                entries.put(iri, resolve(baseDir, path));
            }
        } catch (Exception e) {
            throw new IOException("Failed to parse catalog: " + catalogFile, e);
        }
        return entries;
    }

    private static File resolve(File baseDir, String path) {
        if (path.startsWith("file:")) {
            return new File(java.net.URI.create(path));
        }
        File file = new File(path);
        return file.isAbsolute() ? file : new File(baseDir, path);
    }

    @Override
    public IRI getDocumentIRI(IRI ontologyIRI) {
        IRI documentIRI = iriMap.get(ontologyIRI);
        if (documentIRI != null) {
            logger.debug("Mapping {} to {}", ontologyIRI, documentIRI);
        }
        return documentIRI;
    }
}
