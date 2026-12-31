package com.peilian.resume.internal.parse;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentTextExtractorTest {

    private final DocumentTextExtractor extractor = new DocumentTextExtractor();

    @Test
    void extractsTextFromRealPdf() throws Exception {
        byte[] pdf = pdfWithText("John Smith\nJava Spring Boot MySQL Redis\nBackend Engineer");

        String text = extractor.extract(pdf, "pdf");

        assertTrue(text.contains("John Smith"), text);
        assertTrue(text.contains("Java Spring Boot MySQL Redis"), text);
        assertTrue(text.contains("Backend Engineer"), text);
        assertFalse(text.contains("\r"), "应统一换行");
    }

    @Test
    void extractsTextFromRealDocxIncludingTables() throws Exception {
        byte[] docx = docxWithParagraphAndTable("陈伟国 简历", "Java", "Spring Boot");

        String text = extractor.extract(docx, "DOCX");

        assertTrue(text.contains("陈伟国 简历"), text);
        assertTrue(text.contains("Java"), text);
        assertTrue(text.contains("Spring Boot"), text);
    }

    @Test
    void blankPdfReturnsEmptyText() throws Exception {
        byte[] pdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage(PDRectangle.A4));
            doc.save(out);
            pdf = out.toByteArray();
        }

        String text = extractor.extract(pdf, "pdf");

        assertTrue(text.isBlank(), "空白 PDF（扫描件/无文本层）应得到空文本，实际: [" + text + "]");
    }

    @Test
    void encryptedPdfFailsWithFriendlyMessage() throws Exception {
        byte[] pdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            writeText(doc, page, "secret resume text");
            StandardProtectionPolicy policy = new StandardProtectionPolicy(
                    "owner-secret", "user-secret", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(out);
            pdf = out.toByteArray();
        }

        ResumeParseFailure failure = assertThrows(ResumeParseFailure.class, () -> extractor.extract(pdf, "pdf"));

        assertFalse(failure.retryable());
        assertEquals(DocumentTextExtractor.MSG_PDF_ENCRYPTED, failure.getMessage());
    }

    @Test
    void corruptPdfFailsAsUnreadable() {
        byte[] corrupt = "%PDF-1.4\nthis is not a real pdf body".getBytes(StandardCharsets.ISO_8859_1);

        ResumeParseFailure failure = assertThrows(ResumeParseFailure.class, () -> extractor.extract(corrupt, "pdf"));

        assertFalse(failure.retryable());
        assertEquals(DocumentTextExtractor.MSG_FILE_UNREADABLE, failure.getMessage());
    }

    @Test
    void invalidDocxFailsWithDocxMessage() {
        byte[] notDocx = zipLikeBytes();

        ResumeParseFailure failure = assertThrows(ResumeParseFailure.class, () -> extractor.extract(notDocx, "docx"));

        assertFalse(failure.retryable());
        assertEquals(DocumentTextExtractor.MSG_DOCX_INVALID, failure.getMessage());
    }

    @Test
    void emptyBytesAndUnknownExtensionFailAsUnreadable() {
        ResumeParseFailure empty = assertThrows(ResumeParseFailure.class, () -> extractor.extract(new byte[0], "pdf"));
        assertEquals(DocumentTextExtractor.MSG_FILE_UNREADABLE, empty.getMessage());
        assertFalse(empty.retryable());

        ResumeParseFailure unknown = assertThrows(ResumeParseFailure.class,
                () -> extractor.extract("%PDF-1.4 x".getBytes(StandardCharsets.ISO_8859_1), "txt"));
        assertEquals(DocumentTextExtractor.MSG_FILE_UNREADABLE, unknown.getMessage());
        assertFalse(unknown.retryable());
    }

    @Test
    void normalizeUnifiesLineBreaksAndTrimsControlChars() {
        String raw = "  第一行  \r\n\r\n\r\n  第二行\t\t内容  \n \n 第三行 ";

        assertEquals("第一行\n\n第二行 内容\n\n第三行", DocumentTextExtractor.normalize(raw));
        assertEquals("", DocumentTextExtractor.normalize(null));
        assertEquals("", DocumentTextExtractor.normalize(" \r\n\t "));
    }

    // ---------- 测试文件生成 ----------

    private static byte[] pdfWithText(String text) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            writeText(doc, page, text);
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static void writeText(PDDocument doc, PDPage page, String text) throws IOException {
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.beginText();
            cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            cs.newLineAtOffset(50, 750);
            for (String line : text.split("\n")) {
                cs.showText(line);
                cs.newLineAtOffset(0, -16);
            }
            cs.endText();
        }
    }

    private static byte[] docxWithParagraphAndTable(String paragraph, String cell1, String cell2) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(paragraph);
            XWPFTable table = doc.createTable(1, 2);
            table.getRow(0).getCell(0).setText(cell1);
            table.getRow(0).getCell(1).setText(cell2);
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] zipLikeBytes() {
        return new byte[]{'P', 'K', 3, 4, 1, 2, 3, 4, 5, (byte) 'a', (byte) 'b'};
    }
}
