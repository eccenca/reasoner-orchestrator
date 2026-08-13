package com.eccenca.reasoner.util;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntologyIRIMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * A simple IRI mapper that reads catalog-v001.xml files.
 */
public class CatalogXmlIRIMapper implements OWLOntologyIRIMapper {

    private static final Logger logger = LoggerFactory.getLogger(CatalogXmlIRIMapper.class);

    private final Map<IRI, IRI> iriMap = new HashMap<>();

    public CatalogXmlIRIMapper(File catalogFile) {
        parseCatalog(catalogFile);
    }

    private void parseCatalog(File catalogFile) {
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            SAXParser saxParser = factory.newSAXParser();
            saxParser.parse(catalogFile, new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName,
                        Attributes attributes) throws SAXException {
                    if ("uri".equals(qName)) {
                        String name = attributes.getValue("name");
                        String uriValue = attributes.getValue("uri");
                        if (name != null && uriValue != null) {
                            iriMap.put(IRI.create(name), IRI.create(uriValue));
                        }
                    }
                }
            });
        } catch (Exception e) {
            logger.warn("Failed to parse catalog file: " + catalogFile, e);
        }
    }

    @Override
    public IRI getDocumentIRI(IRI ontologyIRI) {
        IRI documentIRI = iriMap.get(ontologyIRI);
        if (documentIRI != null) {
            logger.debug("Mapping " + ontologyIRI + " to " + documentIRI);
            return documentIRI;
        }
        return iriMap.entrySet().stream()
                .filter(entry -> ontologyIRI.toString().startsWith(entry.getKey().toString()))
                .map(entry -> IRI.create(ontologyIRI.toString()
                        .replace(entry.getKey().toString(), entry.getValue().toString())))
                .findFirst()
                .orElse(null);
    }
}
