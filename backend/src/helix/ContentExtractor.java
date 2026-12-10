package helix;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

final class ContentExtractor {
    static final int MAX_UPLOAD = 10 * 1024 * 1024;
    static final int MAX_TEXT = 60_000;
    private static final int MAX_INFLATED = 32 * 1024 * 1024;

    private ContentExtractor() {}

    static String type(String filename) {
        int dot = filename.lastIndexOf('.');
        String ext = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "txt", "docx", "pptx", "pdf", "mp4" -> ext;
            case "ppt" -> throw new UnsupportedFileException("Save the presentation as .pptx first.");
            default -> throw new UnsupportedFileException("Use TXT, DOCX, PPTX, PDF, or MP4.");
        };
    }

    static String extract(String type, byte[] bytes) {
        try {
            return switch (type) {
                case "txt" -> decode(bytes);
                case "docx", "pptx" -> office(type, bytes);
                default -> "";
            };
        } catch (IOException | XMLStreamException | IllegalArgumentException error) {
            throw new ExtractionException();
        }
    }

    static String decode(byte[] bytes) throws CharacterCodingException {
        String value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (value.startsWith("\uFEFF")) value = value.substring(1);
        return value.substring(0, Math.min(value.length(), MAX_TEXT)).strip();
    }

    private static String office(String type, byte[] bytes) throws IOException, XMLStreamException {
        XMLInputFactory parser = XMLInputFactory.newFactory();
        parser.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        parser.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        StringBuilder text = new StringBuilder();
        int inflated = 0;
        boolean found = false;
        try (ZipInputStream archive = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = archive.getNextEntry()) != null) {
                byte[] xml = archive.readNBytes(MAX_INFLATED - inflated + 1);
                inflated += xml.length;
                if (inflated > MAX_INFLATED) throw new IOException("Office archive exceeds limit");
                String path = entry.getName();
                boolean target = type.equals("docx") ? path.equals("word/document.xml")
                        : path.matches("ppt/slides/slide[0-9]+\\.xml");
                if (!target) continue;
                found = true;
                readXml(parser, xml, text);
                if (text.length() >= MAX_TEXT) break;
            }
        }
        if (!found) throw new IOException("Office document content is missing");
        return text.toString().strip();
    }

    private static void readXml(XMLInputFactory parser, byte[] xml, StringBuilder text)
            throws XMLStreamException {
        XMLStreamReader reader = parser.createXMLStreamReader(new ByteArrayInputStream(xml));
        try {
            while (reader.hasNext() && text.length() < MAX_TEXT) {
                int event = reader.next();
                if (event == XMLStreamConstants.DTD) throw new XMLStreamException("Unexpected DTD");
                if (event == XMLStreamConstants.START_ELEMENT && reader.getLocalName().equals("t")) {
                    String value = reader.getElementText();
                    text.append(value, 0, Math.min(value.length(), MAX_TEXT - text.length()));
                } else if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("p")) {
                    text.append('\n');
                }
            }
        } finally {
            reader.close();
        }
    }
}
