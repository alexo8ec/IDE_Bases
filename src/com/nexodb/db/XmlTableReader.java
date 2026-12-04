package com.nexodb.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Streams a flat XML rowset. Values remain data for the prepared importer. */
final class XmlTableReader implements CsvImportService.RowReader {
    private static final int MAX_ROW_CHARS = 16 * 1024 * 1024;
    private final InputStream input;
    private final XMLStreamReader xml;
    private List<String> headers;
    private long record;

    XmlTableReader(Path file, List<String> headers) throws IOException, XMLStreamException {
        this.headers = headers;
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setXMLResolver((publicId, systemId, base, namespace) -> {
            throw new XMLStreamException("Las entidades externas no se permiten.");
        });
        input = Files.newInputStream(file);
        try {
            xml = factory.createXMLStreamReader(input);
            while (xml.hasNext() && advance() != XMLStreamConstants.START_ELEMENT) { }
        } catch (XMLStreamException error) {
            input.close();
            throw error;
        }
    }

    List<String> headers() { return headers; }
    public long record() { return record; }

    @Override public List<String> next() throws XMLStreamException {
        while (xml.hasNext()) {
            int event = advance();
            if (event != XMLStreamConstants.START_ELEMENT) continue;
            if (!"row".equals(xml.getLocalName())) throw new XMLStreamException("Se esperaba un elemento <row>.");
            Map<String, String> values = new LinkedHashMap<>();
            for (int i = 0; i < xml.getAttributeCount(); i++) {
                values.put(xml.getAttributeLocalName(i), xml.getAttributeValue(i));
            }
            int remaining = MAX_ROW_CHARS;
            while (xml.hasNext() && advance() != XMLStreamConstants.END_ELEMENT) {
                if (xml.getEventType() != XMLStreamConstants.START_ELEMENT) continue;
                String key = "field".equals(xml.getLocalName()) ? xml.getAttributeValue(null, "name") : xml.getLocalName();
                if (key == null || key.isBlank() || values.containsKey(key) || values.size() >= 10000) {
                    throw new XMLStreamException("Nombre de columna XML vacío, duplicado o fuera de límite.");
                }
                boolean nil = "true".equals(xml.getAttributeValue("http://www.w3.org/2001/XMLSchema-instance", "nil"));
                String value = value(remaining);
                remaining -= value.length();
                values.put(key, nil ? null : value);
            }
            if (values.isEmpty()) throw new XMLStreamException("La fila XML no contiene columnas.");
            if (headers == null) headers = List.copyOf(values.keySet());
            if (!headers.containsAll(values.keySet())) throw new XMLStreamException("La fila XML contiene columnas ajenas a la primera fila.");
            List<String> row = new ArrayList<>(headers.size());
            for (String name : headers) row.add(values.get(name));
            record++;
            return Collections.unmodifiableList(row);
        }
        return null;
    }

    private String value(int limit) throws XMLStreamException {
        StringBuilder content = new StringBuilder();
        while (xml.hasNext()) {
            int event = advance();
            if (event == XMLStreamConstants.END_ELEMENT) return content.toString();
            if (event == XMLStreamConstants.START_ELEMENT) throw new XMLStreamException("Las columnas XML deben contener texto.");
            if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                if (xml.getTextLength() > limit - content.length()) throw new XMLStreamException("Fila XML mayor de 16 MB.");
                content.append(xml.getText());
            }
        }
        throw new XMLStreamException("Columna XML sin cerrar.");
    }

    private int advance() throws XMLStreamException {
        int event = xml.next();
        if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
            throw new XMLStreamException("Los DTD y las entidades XML no se permiten.");
        }
        return event;
    }

    @Override public void close() throws Exception {
        try { xml.close(); }
        finally { input.close(); }
    }
}
