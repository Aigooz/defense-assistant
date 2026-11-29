package com.defense.assistant;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/** Extracts visible text from the main word/document.xml part of a DOCX. */
public final class DocxTextExtractor {
    private DocxTextExtractor() {
    }

    public static String extract(InputStream input, int maxXmlBytes, int maxChars) throws Exception {
        return extract(input, maxXmlBytes, maxChars, ignored -> { });
    }

    public static String extract(InputStream input, int maxXmlBytes, int maxChars,
                                 Consumer<Boolean> truncationListener) throws Exception {
        if (maxChars <= 0) {
            truncationListener.accept(true);
            return "";
        }
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!"word/document.xml".equals(entry.getName())) continue;
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int total = 0;
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    total += read;
                    if (total > maxXmlBytes) {
                        throw new IllegalArgumentException("DOCX 正文过大，请精简后重试");
                    }
                    bytes.write(buffer, 0, read);
                }
                byte[] xmlBytes = bytes.toByteArray();
                if (containsAsciiIgnoreCase(xmlBytes, "<!DOCTYPE")
                        || containsAsciiIgnoreCase(xmlBytes, "<!ENTITY")) {
                    throw new IllegalArgumentException("DOCX 正文包含不受支持的 XML 声明");
                }
                return parseDocumentXml(new ByteArrayInputStream(xmlBytes), maxChars, truncationListener);
            }
        }
        throw new IllegalArgumentException("DOCX 文档中未找到正文");
    }

    private static String parseDocumentXml(InputStream xml, int maxChars,
                                           Consumer<Boolean> truncationListener) throws Exception {
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        setFeatureIfSupported(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
        setFeatureIfSupported(factory, "http://xml.org/sax/features/external-general-entities", false);
        setFeatureIfSupported(factory, "http://xml.org/sax/features/external-parameter-entities", false);
        SAXParser parser = factory.newSAXParser();
        TextHandler handler = new TextHandler(maxChars);
        parser.getXMLReader().setContentHandler(handler);
        parser.getXMLReader().parse(new InputSource(xml));
        String result = handler.text.toString().trim();
        if (result.isEmpty()) throw new IllegalArgumentException("DOCX 文档没有可读取的文字");
        truncationListener.accept(handler.exceeded);
        return result;
    }

    private static void setFeatureIfSupported(SAXParserFactory factory, String name, boolean value) {
        try {
            factory.setFeature(name, value);
        } catch (Exception ignored) {
            // Android XML implementations vary; internal app data is still the
            // only input source and external entity resolution is disabled when supported.
        }
    }

    private static boolean isElement(String localName, String qName, String expected) {
        return expected.equals(localName) || qName != null && qName.endsWith(":" + expected);
    }

    private static boolean containsAsciiIgnoreCase(byte[] bytes, String value) {
        if (bytes == null || value == null || value.isEmpty() || bytes.length < value.length()) return false;
        for (int i = 0; i <= bytes.length - value.length(); i++) {
            boolean match = true;
            for (int j = 0; j < value.length(); j++) {
                int actual = bytes[i + j] & 0xFF;
                int expected = value.charAt(j);
                if (actual >= 'a' && actual <= 'z') actual -= 'a' - 'A';
                if (expected >= 'a' && expected <= 'z') expected -= 'a' - 'A';
                if (actual != expected) {
                    match = false;
                    break;
                }
            }
            if (match) return true;
        }
        return false;
    }

    private static final class TextHandler extends DefaultHandler {
        final StringBuilder text = new StringBuilder();
        final int maxChars;
        boolean inText;
        boolean exceeded;

        TextHandler(int maxChars) {
            this.maxChars = maxChars;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes) {
            if (isElement(localName, qName, "t")) {
                inText = true;
            } else if (isElement(localName, qName, "tab")
                    || isElement(localName, qName, "br")) {
                append("\n");
            }
        }

        @Override
        public void characters(char[] chars, int start, int length) {
            if (inText) append(new String(chars, start, length));
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            if (isElement(localName, qName, "t")) {
                inText = false;
            } else if (isElement(localName, qName, "p")
                    || isElement(localName, qName, "tr")) {
                append("\n");
            } else if (isElement(localName, qName, "tc")) {
                append(" ");
            }
        }

        private void append(String value) {
            if (exceeded) return;
            int remaining = maxChars - text.length();
            if (remaining <= 0) {
                exceeded = true;
                return;
            }
            int appendLength = Math.min(value.length(), remaining);
            text.append(value, 0, appendLength);
            if (appendLength < value.length()) exceeded = true;
        }
    }
}
