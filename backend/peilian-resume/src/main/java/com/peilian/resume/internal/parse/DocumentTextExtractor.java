package com.peilian.resume.internal.parse;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 简历文档文本提取（docs/06 第 4 节第 4 步）：
 * PDF 用 PDFBox {@link PDFTextStripper}，DOCX 用 POI {@link XWPFWordExtractor}；
 * 输出统一换行、去除控制字符、折叠重复空行的纯文本。
 *
 * <p>确定性失败（加密、损坏、未知扩展名）抛 {@link ResumeParseFailure}（retryable=false），
 * 由解析处理器直接置 FAILED 并给出面向用户的提示。
 */
@Component
public class DocumentTextExtractor {

    public static final String MSG_FILE_UNREADABLE = "简历文件无法读取或已损坏，请重新上传";
    public static final String MSG_PDF_ENCRYPTED = "PDF 已加密，请解除密码后重新上传";
    public static final String MSG_DOCX_ENCRYPTED = "DOCX 文档已加密，请解除密码后重新上传";
    public static final String MSG_DOCX_INVALID = "DOCX 文档无法解析，可能是文件损坏或格式异常，请重新导出后上传";

    /** 行内控制字符（\t 等转空格；换行在切行之后处理）。 */
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}]");
    private static final Pattern MULTI_SPACE = Pattern.compile("[ \\t]{2,}");

    /**
     * 提取文本（已清洗，可能为空串）。
     *
     * @param bytes 文件字节
     * @param ext   扩展名（pdf / docx，忽略大小写）
     */
    public String extract(byte[] bytes, String ext) {
        if (bytes == null || bytes.length == 0) {
            throw new ResumeParseFailure(false, MSG_FILE_UNREADABLE);
        }
        String lower = ext == null ? "" : ext.strip().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "pdf" -> extractPdf(bytes);
            case "docx" -> extractDocx(bytes);
            default -> throw new ResumeParseFailure(false, MSG_FILE_UNREADABLE);
        };
    }

    private String extractPdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            String text = new PDFTextStripper().getText(document);
            return normalize(text);
        } catch (InvalidPasswordException e) {
            throw new ResumeParseFailure(false, MSG_PDF_ENCRYPTED, e);
        } catch (ResumeParseFailure e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new ResumeParseFailure(false, MSG_FILE_UNREADABLE, e);
        }
    }

    private String extractDocx(byte[] bytes) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            String text = extractor.getText();
            return normalize(text);
        } catch (EncryptedDocumentException e) {
            throw new ResumeParseFailure(false, MSG_DOCX_ENCRYPTED, e);
        } catch (ResumeParseFailure e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // POI 对损坏/伪装文件可能抛 POIXMLException、NotOfficeXmlFileException 等运行时异常
            throw new ResumeParseFailure(false, MSG_DOCX_INVALID, e);
        }
    }

    /** 统一换行、去控制字符、逐行 strip、连续空行折叠为一行、首尾去空。 */
    static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String unified = raw.replace("\r\n", "\n").replace('\r', '\n');
        List<String> out = new ArrayList<>();
        boolean prevBlank = false;
        for (String line : unified.split("\n", -1)) {
            String cleaned = CONTROL.matcher(line).replaceAll(" ");
            cleaned = MULTI_SPACE.matcher(cleaned).replaceAll(" ").strip();
            if (cleaned.isEmpty()) {
                if (!out.isEmpty() && !prevBlank) {
                    out.add("");
                }
                prevBlank = true;
            } else {
                out.add(cleaned);
                prevBlank = false;
            }
        }
        return String.join("\n", out).strip();
    }
}
