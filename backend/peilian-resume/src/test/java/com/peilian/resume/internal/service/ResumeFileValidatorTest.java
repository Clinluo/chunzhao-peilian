package com.peilian.resume.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.HashUtils;
import com.peilian.resume.internal.ResumeTestFiles;
import com.peilian.resume.internal.config.ResumeProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResumeFileValidatorTest {

    private ResumeProperties properties;
    private ResumeFileValidator validator;

    @BeforeEach
    void setUp() {
        properties = new ResumeProperties(); // 默认 5MB
        validator = new ResumeFileValidator(properties);
    }

    private static MockMultipartFile file(String name, String contentType, byte[] content) {
        return new MockMultipartFile("file", name, contentType, content);
    }

    private static void assertBiz(BizException ex, ErrorCode code, int httpStatus) {
        assertEquals(code, ex.errorCode());
        assertEquals(httpStatus, ex.errorCode().httpStatus());
    }

    // ---------- 合法文件 ----------

    @Test
    void validPdfAcceptedWithHashAndSanitizedName() {
        byte[] content = ResumeTestFiles.pdf("v1");

        ResumeFileValidator.ValidatedResumeFile result =
                validator.validate(file("我的简历.pdf", "application/pdf", content));

        assertEquals("我的简历.pdf", result.fileName());
        assertEquals("pdf", result.ext());
        assertArrayEquals(content, result.bytes());
        assertEquals(HashUtils.sha256Hex(content), result.sha256());
    }

    @Test
    void uppercaseExtensionAcceptedAndNormalized() {
        ResumeFileValidator.ValidatedResumeFile result =
                validator.validate(file("RESUME.PDF", "application/pdf", ResumeTestFiles.pdf("upper")));

        assertEquals("pdf", result.ext());
        assertEquals("RESUME.PDF", result.fileName());
    }

    @Test
    void validDocxAccepted() throws IOException {
        byte[] content = ResumeTestFiles.docx("陈伟国 简历");

        ResumeFileValidator.ValidatedResumeFile result =
                validator.validate(file("简历.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", content));

        assertEquals("docx", result.ext());
        assertEquals("简历.docx", result.fileName());
        assertEquals(HashUtils.sha256Hex(content), result.sha256());
    }

    @Test
    void fileExactlyAtSizeLimitAccepted() {
        properties.setMaxSizeMb(1);
        byte[] content = new byte[1024 * 1024];
        byte[] header = "%PDF-".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, content, 0, header.length);

        ResumeFileValidator.ValidatedResumeFile result =
                validator.validate(file("limit.pdf", "application/pdf", content));

        assertEquals(1024 * 1024, result.bytes().length);
    }

    // ---------- 大小与空文件 ----------

    @Test
    void oversizeRejectedWith413() {
        properties.setMaxSizeMb(1);
        byte[] content = new byte[1024 * 1024 + 1];
        byte[] header = "%PDF-".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, content, 0, header.length);

        BizException ex = assertThrows(BizException.class,
                () -> validator.validate(file("big.pdf", "application/pdf", content)));

        assertBiz(ex, ErrorCode.PAYLOAD_TOO_LARGE, 413);
        assertEquals("file", ((Map<?, ?>) ex.data()).get("field"));
        assertEquals(1, ((Map<?, ?>) ex.data()).get("maxSizeMb"));
        assertTrue(ex.getMessage().contains("1MB"));
    }

    @Test
    void emptyFileRejectedWith10001() {
        BizException ex = assertThrows(BizException.class,
                () -> validator.validate(file("empty.pdf", "application/pdf", new byte[0])));

        assertBiz(ex, ErrorCode.BAD_REQUEST, 400);
        assertEquals("file", ((Map<?, ?>) ex.data()).get("field"));
    }

    // ---------- 类型与魔数 ----------

    @Test
    void unsupportedExtensionRejectedWith415() {
        BizException ex = assertThrows(BizException.class,
                () -> validator.validate(file("resume.txt", "text/plain", ResumeTestFiles.pdf("txt"))));

        assertBiz(ex, ErrorCode.FILE_TYPE_NOT_ALLOWED, 415);
        assertEquals(java.util.List.of("pdf", "docx"), ((Map<?, ?>) ex.data()).get("allowed"));
    }

    @Test
    void missingExtensionRejectedWith415() {
        BizException ex = assertThrows(BizException.class,
                () -> validator.validate(file("resume", "application/pdf", ResumeTestFiles.pdf("noext"))));

        assertBiz(ex, ErrorCode.FILE_TYPE_NOT_ALLOWED, 415);
    }

    @Test
    void fakePdfWithTextContentRejectedWith415() {
        BizException ex = assertThrows(BizException.class,
                () -> validator.validate(file("resume.pdf", "application/pdf", "这不是 PDF".getBytes(StandardCharsets.UTF_8))));

        assertBiz(ex, ErrorCode.FILE_TYPE_NOT_ALLOWED, 415);
        assertEquals("pdf", ((Map<?, ?>) ex.data()).get("ext"));
    }

    @Test
    void pdfHeaderMustBeAtStart() {
        byte[] content = " %PDF-1.7\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        assertThrows(BizException.class, () -> validator.validate(file("resume.pdf", "application/pdf", content)));
    }

    @Test
    void fakeDocxWithTextContentRejectedWith415() {
        BizException ex = assertThrows(BizException.class,
                () -> validator.validate(file("resume.docx", "application/octet-stream",
                        "这不是 docx".getBytes(StandardCharsets.UTF_8))));

        assertBiz(ex, ErrorCode.FILE_TYPE_NOT_ALLOWED, 415);
        assertEquals("docx", ((Map<?, ?>) ex.data()).get("ext"));
    }

    @Test
    void randomZipWithoutWordEntriesRejectedWith415() throws IOException {
        byte[] content = ResumeTestFiles.zipWithSingleEntry("notes.txt", "not a docx");

        assertThrows(BizException.class,
                () -> validator.validate(file("resume.docx", "application/octet-stream", content)));
    }

    @Test
    void zipMissingDocumentEntryRejectedWith415() throws IOException {
        byte[] content = ResumeTestFiles.zipWithSingleEntry("[Content_Types].xml", "<Types/>");

        assertThrows(BizException.class,
                () -> validator.validate(file("resume.docx", "application/octet-stream", content)));
    }

    @Test
    void pdfRenamedToDocxRejectedWith415() {
        assertThrows(BizException.class,
                () -> validator.validate(file("resume.docx", "application/octet-stream", ResumeTestFiles.pdf("pdf-as-docx"))));
    }

    @Test
    void docxRenamedToPdfRejectedWith415() throws IOException {
        assertThrows(BizException.class,
                () -> validator.validate(file("resume.pdf", "application/pdf", ResumeTestFiles.docx("docx-as-pdf"))));
    }

    // ---------- 文件名处理 ----------

    @Test
    void fileNamePathComponentsStripped() {
        ResumeFileValidator.ValidatedResumeFile result = validator.validate(
                file("C:\\fakepath\\..\\some/dir/简历.pdf", "application/pdf", ResumeTestFiles.pdf("path")));

        assertEquals("简历.pdf", result.fileName());
    }

    @Test
    void fileNameControlCharsRemoved() {
        ResumeFileValidator.ValidatedResumeFile result = validator.validate(
                file("my\u0000resume\u0007.pdf", "application/pdf", ResumeTestFiles.pdf("ctrl")));

        assertEquals("myresume.pdf", result.fileName());
    }

    @Test
    void overlongFileNameTruncatedKeepingExtension() {
        String longName = "简".repeat(300) + ".pdf";

        ResumeFileValidator.ValidatedResumeFile result =
                validator.validate(file(longName, "application/pdf", ResumeTestFiles.pdf("long")));

        assertEquals(255, result.fileName().length());
        assertTrue(result.fileName().endsWith(".pdf"));
        assertEquals("pdf", result.ext());
    }

    @Test
    void invalidFileNameRejectedWith10001() {
        for (String name : new String[]{"", "   ", ".", "..", "dir/", "C:\\fakepath\\"}) {
            BizException ex = assertThrows(BizException.class,
                    () -> validator.validate(file(name, "application/pdf", ResumeTestFiles.pdf("badname"))),
                    "应拒绝文件名: " + name);
            assertBiz(ex, ErrorCode.BAD_REQUEST, 400);
            assertEquals("file", ((Map<?, ?>) ex.data()).get("field"));
        }
    }

    @Test
    void nullFileNameRejectedWith10001() {
        BizException ex = assertThrows(BizException.class,
                () -> validator.validate(file(null, "application/pdf", ResumeTestFiles.pdf("nullname"))));
        assertBiz(ex, ErrorCode.BAD_REQUEST, 400);
    }

    // ---------- 静态辅助 ----------

    @Test
    void extensionOfHandlesEdgeCases() {
        assertEquals("pdf", ResumeFileValidator.extensionOf("a.b.PDF"));
        assertEquals("docx", ResumeFileValidator.extensionOf("简历.docx"));
        assertEquals(null, ResumeFileValidator.extensionOf(null));
        assertEquals(null, ResumeFileValidator.extensionOf("noext"));
        assertEquals(null, ResumeFileValidator.extensionOf(".pdf"));
        assertEquals(null, ResumeFileValidator.extensionOf("trailing."));
        assertEquals(null, ResumeFileValidator.extensionOf("too.verylongextension"));
    }
}
