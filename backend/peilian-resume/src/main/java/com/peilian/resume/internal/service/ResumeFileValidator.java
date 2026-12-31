package com.peilian.resume.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.HashUtils;
import com.peilian.resume.internal.config.ResumeProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 简历上传文件校验（docs/01 2.2、docs/06 第 4 节）：
 * <ul>
 *   <li>大小：非空且 ≤ peilian.resume.max-size-mb（默认 5MB），超限 413/10013；</li>
 *   <li>文件名：剥离路径与控制字符（仅作展示，绝不参与存储路径），超长截断保留扩展名；</li>
 *   <li>类型：仅 pdf / docx（按扩展名）；</li>
 *   <li>魔数：PDF 以 {@code %PDF-} 开头；DOCX 必须是 ZIP 且包含 {@code [Content_Types].xml} 与
 *       {@code word/document.xml} 条目名，伪造扩展名一律 415/30003。</li>
 * </ul>
 */
@Component
public class ResumeFileValidator {

    /** 支持的文件类型（扩展名小写）。 */
    public static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "docx");

    private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}");
    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final byte[] DOCX_CONTENT_TYPES = "[Content_Types].xml".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] DOCX_DOCUMENT = "word/document.xml".getBytes(StandardCharsets.US_ASCII);

    private final ResumeProperties properties;

    public ResumeFileValidator(ResumeProperties properties) {
        this.properties = properties;
    }

    /** 校验通过后的文件信息：规范化文件名、小写扩展名、原始字节与 SHA-256。 */
    public record ValidatedResumeFile(String fileName, String ext, byte[] bytes, String sha256) {
    }

    public ValidatedResumeFile validate(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择要上传的简历文件", Map.of("field", "file"));
        }
        int maxSizeMb = properties.getMaxSizeMb();
        long maxBytes = properties.maxSizeBytes();
        if (file.getSize() > maxBytes) {
            throw tooLarge(maxSizeMb);
        }

        String fileName = sanitizeFileName(file.getOriginalFilename());
        String ext = extensionOf(fileName);
        if (ext == null || !ALLOWED_EXTENSIONS.contains(ext)) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("field", "file");
            data.put("allowed", List.of("pdf", "docx"));
            throw new BizException(ErrorCode.FILE_TYPE_NOT_ALLOWED, "仅支持 PDF 或 DOCX 格式的简历", data);
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "读取上传文件失败，请重试", Map.of("field", "file"));
        }
        if (bytes.length == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择要上传的简历文件", Map.of("field", "file"));
        }
        if (bytes.length > maxBytes) {
            throw tooLarge(maxSizeMb);
        }

        boolean contentOk = "pdf".equals(ext) ? looksLikePdf(bytes) : looksLikeDocx(bytes);
        if (!contentOk) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("field", "file");
            data.put("ext", ext);
            throw new BizException(ErrorCode.FILE_TYPE_NOT_ALLOWED,
                    "文件内容与扩展名不符，请上传真实的 PDF 或 DOCX 文件", data);
        }
        return new ValidatedResumeFile(fileName, ext, bytes, HashUtils.sha256Hex(bytes));
    }

    /**
     * 规范化展示用文件名：去掉路径部分（/ 与 \ 之前）与控制字符，去首尾空白；
     * 超过 255 字符时截断主体并保留扩展名。文件名无效时 10001。
     */
    static String sanitizeFileName(String originalFilename) {
        if (originalFilename == null) {
            throw invalidFileName();
        }
        String name = originalFilename;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = CONTROL_CHARS.matcher(name).replaceAll("").trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            throw invalidFileName();
        }
        if (name.length() > MAX_FILE_NAME_LENGTH) {
            int dot = name.lastIndexOf('.');
            String ext = (dot > 0 && name.length() - dot <= 16) ? name.substring(dot) : "";
            String base = ext.isEmpty() ? name : name.substring(0, dot);
            int keep = Math.max(1, MAX_FILE_NAME_LENGTH - ext.length());
            name = base.substring(0, Math.min(base.length(), keep)) + ext;
        }
        return name;
    }

    /** 取最后一个点后的扩展名并转小写；无扩展名（或点在开头）返回 null。 */
    static String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) {
            return null;
        }
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return ext.length() > 10 ? null : ext;
    }

    static boolean looksLikePdf(byte[] bytes) {
        return bytes.length >= 5
                && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
    }

    /**
     * DOCX 是 OOXML ZIP 包：先校验 ZIP 本地文件头魔数（PK\x03\x04），
     * 再在字节中确认存在 {@code [Content_Types].xml} 与 {@code word/document.xml} 两个条目名
     * （ZIP 本地文件头中的文件名不压缩，直接检索即可，无需解压，避免 ZIP 炸弹在预检阶段消耗 CPU）。
     */
    static boolean looksLikeDocx(byte[] bytes) {
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K' || bytes[2] != 3 || bytes[3] != 4) {
            return false;
        }
        return indexOf(bytes, DOCX_CONTENT_TYPES) >= 0 && indexOf(bytes, DOCX_DOCUMENT) >= 0;
    }

    private static int indexOf(byte[] data, byte[] pattern) {
        int last = data.length - pattern.length;
        outer:
        for (int i = 0; i <= last; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static BizException tooLarge(int maxSizeMb) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("field", "file");
        data.put("maxSizeMb", maxSizeMb);
        return new BizException(ErrorCode.PAYLOAD_TOO_LARGE, "简历文件不能超过 " + maxSizeMb + "MB", data);
    }

    private static BizException invalidFileName() {
        return new BizException(ErrorCode.BAD_REQUEST, "文件名无效", Map.of("field", "file"));
    }
}
