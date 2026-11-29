package com.defense.assistant;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Test;

public class DocxTextExtractorTest {
    @Test
    public void extractsParagraphsAndTableCells() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body>"
                + "<w:p><w:r><w:t>摘要：研究在线答辩辅助。</w:t></w:r></w:p>"
                + "<w:tbl><w:tr>"
                + "<w:tc><w:p><w:r><w:t>样本数量</w:t></w:r></w:p></w:tc>"
                + "<w:tc><w:p><w:r><w:t>120 份</w:t></w:r></w:p></w:tc>"
                + "</w:tr></w:tbl>"
                + "</w:body></w:document>";
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(docx)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        String extracted = DocxTextExtractor.extract(
                new ByteArrayInputStream(docx.toByteArray()), 1_000_000, 100_000);

        assertTrue(extracted.contains("摘要：研究在线答辩辅助。"));
        assertTrue(extracted.contains("样本数量"));
        assertTrue(extracted.contains("120 份"));
    }

    @Test
    public void rejectsDoctypeDeclarationsInDocumentXml() throws Exception {
        String xml = "<?xml version=\"1.0\"?>"
                + "<!DOCTYPE document [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                + "<document><t>&xxe;</t></document>";
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(docx)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        try {
            DocxTextExtractor.extract(
                    new ByteArrayInputStream(docx.toByteArray()), 1_000_000, 100_000);
            fail("XXE declaration should be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("XML"));
        }
    }

    @Test
    public void reportsWhenDocumentTextIsTruncated() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body><w:p><w:r><w:t>0123456789</w:t></w:r></w:p></w:body></w:document>";
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(docx)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        AtomicBoolean truncated = new AtomicBoolean(false);

        String extracted = DocxTextExtractor.extract(
                new ByteArrayInputStream(docx.toByteArray()), 1_000_000, 5, truncated::set);

        assertTrue(truncated.get());
        assertTrue(extracted.startsWith("01234"));
    }
}
