package com.peilian.bootstrap.resume;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.dto.ResumeUploadResult;
import com.peilian.resume.internal.parse.ParseOutcome;
import com.peilian.resume.internal.parse.ResumeParseProcessor;
import com.peilian.resume.internal.parse.ResumeParseQueue;
import com.peilian.resume.internal.parse.ResumeParseWorker;
import com.peilian.resume.internal.service.ResumeService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 简历解析全链路集成测试（W1-07）：真实 MySQL/Redis + 真实 PDFBox/POI 提取 + MockProvider 结构化抽取。
 *
 * <p>覆盖：PDF/DOCX 解析成功、扫描件（空白 PDF）终态失败并写死信、AI 失败后延迟重试成功、
 * 重试耗尽写死信并置 FAILED、模拟 Worker 崩溃后 XCLAIM 接管 pending、PENDING 超时补偿重投。
 * 测试关闭定时调度，手动调用 {@link ResumeParseWorker#tick()} 驱动，保证确定性。
 *
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=ResumeParseIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
@TestPropertySource(properties = {
        "peilian.resume.parse.enabled=false",
        "peilian.resume.parse.backoff=200ms,200ms,200ms",
        "peilian.resume.parse.claim-idle=100ms",
        "peilian.resume.parse.claim-interval-ms=0",
        "peilian.resume.parse.compensate-after-ms=1000",
        "peilian.resume.parse.compensate-interval-ms=0"
})
class ResumeParseIntegrationTest extends TestcontainersSupport {

    private static final Path STORAGE_ROOT = createTempDir();

    @DynamicPropertySource
    static void storageProperties(DynamicPropertyRegistry registry) {
        registry.add("peilian.storage.root", () -> STORAGE_ROOT.toString());
    }

    @Autowired
    private ResumeService resumeService;
    @Autowired
    private ResumeParseWorker worker;
    @Autowired
    private TaskQueue taskQueue;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private AiProperties aiProperties;
    @Autowired
    private ObjectMapper objectMapper;

    private long userId;

    @BeforeEach
    void setUp() {
        userId = 9_000_000_000_000_000_000L + ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);
        resetQueue();
        aiProperties.setMockEnabled(true);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM resumes WHERE user_id = ?", userId);
        aiProperties.setMockEnabled(true);
        resetQueue();
    }

    @AfterAll
    static void cleanStorage() throws IOException {
        if (!Files.exists(STORAGE_ROOT)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(STORAGE_ROOT)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 清理尽力而为
                }
            });
        }
    }

    // ---------- 正常解析 ----------

    @Test
    void pdfResumeIsParsedEndToEnd() throws Exception {
        long id = upload("我的简历.pdf", pdfResume());

        worker.tick();

        assertEquals("PARSED", status(id));
        assertNull(parseError(id));
        String parsedJson = jdbcTemplate.queryForObject("SELECT parsed_json FROM resumes WHERE id = ?", String.class, id);
        JsonNode profile = objectMapper.readTree(parsedJson);
        assertEquals(1, profile.get("schemaVersion").asInt());
        assertEquals("John Smith", profile.get("name").asText());
        assertTrue(profile.get("skills").toString().contains("Java"), profile.toString());
        assertEquals(1, profile.get("projects").size());
        assertEquals("Spring Boot Interview Platform", profile.get("projects").get(0).get("name").asText());

        // 脱敏文本入库：手机号/邮箱已打码，不含原文
        String maskedText = jdbcTemplate.queryForObject("SELECT masked_text FROM resumes WHERE id = ?", String.class, id);
        assertTrue(maskedText.contains("138****5678"), maskedText);
        assertTrue(maskedText.contains("j***@example.com"), maskedText);
        assertTrue(!maskedText.contains("13812345678"));
        assertTrue(!maskedText.contains("john@example.com"));

        // AI 记账必须落库且 trace_id 非空：Worker 线程无 MDC，解析链路需自行兜底 traceId，
        // 否则 llm_call_logs.trace_id（NOT NULL）插入失败被 CostLedger 静默吞掉（W2 遗留坑）
        List<String> traces = jdbcTemplate.queryForList(
                "SELECT trace_id FROM llm_call_logs WHERE user_id = ? AND scene = 'RESUME_PARSE'", String.class, userId);
        assertEquals(1, traces.size(), "简历解析应有一条 AI 记账");
        assertNotNull(traces.get(0));
        assertTrue(!traces.get(0).isBlank(), "trace_id 不得为空串");
    }

    @Test
    void docxResumeIsParsedEndToEnd() throws Exception {
        long id = upload("我的简历.docx", docxResume());

        worker.tick();

        assertEquals("PARSED", status(id));
        String parsedJson = jdbcTemplate.queryForObject("SELECT parsed_json FROM resumes WHERE id = ?", String.class, id);
        JsonNode profile = objectMapper.readTree(parsedJson);
        assertEquals("陈伟国", profile.get("name").asText());
        assertEquals("广东工业大学", profile.get("education").get(0).get("school").asText());
        assertTrue(profile.get("skills").toString().contains("Java"), profile.toString());
        assertTrue(profile.get("awards").toString().contains("蓝桥杯省赛二等奖"), profile.toString());
        assertEquals(0, deadStreamSize());
    }

    // ---------- 确定性失败 ----------

    @Test
    void scannedPdfFailsWithFriendlyMessageAndDeadLetter() throws Exception {
        long id = upload("扫描件.pdf", blankPdf());

        worker.tick();

        assertEquals("FAILED", status(id));
        assertEquals(ResumeParseProcessor.MSG_SCANNED, parseError(id));
        assertTrue(parseError(id).contains("扫描件"));
        assertNull(jdbcTemplate.queryForObject("SELECT parsed_json FROM resumes WHERE id = ?", String.class, id));
        assertEquals(1L, deadStreamSize());
    }

    // ---------- 重试与死信 ----------

    @Test
    void aiFailureSchedulesRetryThenSucceedsAfterRecovery() throws Exception {
        aiProperties.setMockEnabled(false);
        long id = upload("重试简历.pdf", pdfResume());

        worker.tick(); // 首次处理：AI 不可用 → 延迟 200ms 重试，状态停留在 PARSING

        assertEquals("PARSING", status(id));
        assertEquals(1L, redis.opsForZSet().zCard(ResumeParseQueue.DELAY_KEY));
        assertEquals(0L, deadStreamSize());

        aiProperties.setMockEnabled(true);
        Thread.sleep(300);
        worker.tick(); // 派发到期重试 + 消费 → 成功

        assertEquals("PARSED", status(id));
        assertNull(parseError(id));
        assertEquals(0L, redis.opsForZSet().zCard(ResumeParseQueue.DELAY_KEY));
        assertEquals(0L, deadStreamSize());
    }

    @Test
    void exhaustedRetriesWriteDeadLetterAndFailResume() throws Exception {
        aiProperties.setMockEnabled(false);
        long id = upload("重试耗尽.pdf", pdfResume());
        resetQueue(); // 丢弃初始 attempt=0 消息，直接投递"已失败 3 次"的消息验证最后一次失败

        taskQueue.publish(ResumeParseQueue.STREAM, Map.of(
                ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(id),
                ResumeParseQueue.FIELD_ATTEMPT, "3"));

        worker.tick();

        assertEquals("FAILED", status(id));
        assertEquals(ResumeParseProcessor.MSG_AI_FAILED, parseError(id));
        assertEquals(1L, deadStreamSize());
        assertEquals(0L, redis.opsForZSet().zCard(ResumeParseQueue.DELAY_KEY));
        assertNull(jdbcTemplate.queryForObject("SELECT parsed_json FROM resumes WHERE id = ?", String.class, id));
    }

    // ---------- 崩溃兜底与补偿 ----------

    @Test
    void pendingMessageFromCrashedConsumerIsClaimedAndProcessed() throws Exception {
        long id = upload("崩溃恢复.pdf", pdfResume());

        // 模拟另一消费者读取了消息但处理前崩溃（未 ACK，进入 pending）
        List<MapRecord<String, Object, Object>> read = redis.opsForStream().read(
                Consumer.from(ResumeParseQueue.GROUP, "crashed-worker"),
                StreamReadOptions.empty().count(1),
                StreamOffset.create(ResumeParseQueue.STREAM, ReadOffset.lastConsumed()));
        assertNotNull(read);
        assertEquals(1, read.size());
        assertEquals("PENDING", status(id));

        Thread.sleep(250); // 超过 claim-idle=100ms
        worker.tick(); // XCLAIM 接管并处理

        assertEquals("PARSED", status(id));
        assertEquals(0L, redis.opsForStream().pending(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP)
                .getTotalPendingMessages());
    }

    @Test
    void stalePendingResumeIsReEnqueuedByCompensation() throws Exception {
        long id = upload("补偿重投.pdf", pdfResume());
        resetQueue(); // 模拟入队失败/消息丢失：清空队列
        jdbcTemplate.update("UPDATE resumes SET created_at = ? WHERE id = ?",
                LocalDateTime.now().minusMinutes(5), id);

        worker.tick(); // 补偿扫描发现 PENDING 超时 → 重新入队
        worker.tick(); // 消费补偿投递的消息

        assertEquals("PARSED", status(id));
    }

    // ---------- helpers ----------

    private long upload(String fileName, byte[] bytes) {
        String mediaType = fileName.endsWith(".docx")
                ? "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                : "application/pdf";
        MockMultipartFile file = new MockMultipartFile("file", fileName, mediaType, bytes);
        ResumeUploadResult result = resumeService.upload(userId, file);
        assertTrue(result.createdNew(), "应为新建简历");
        return result.id();
    }

    private String status(long id) {
        return jdbcTemplate.queryForObject("SELECT parse_status FROM resumes WHERE id = ?", String.class, id);
    }

    private String parseError(long id) {
        return jdbcTemplate.queryForObject("SELECT parse_error FROM resumes WHERE id = ?", String.class, id);
    }

    private long deadStreamSize() {
        Long size = redis.opsForStream().size(ResumeParseQueue.DEAD_STREAM);
        return size == null ? 0L : size;
    }

    private void resetQueue() {
        redis.delete(ResumeParseQueue.STREAM);
        redis.delete(ResumeParseQueue.DEAD_STREAM);
        redis.delete(ResumeParseQueue.DELAY_KEY);
        taskQueue.ensureGroup(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP);
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("peilian-resume-it-");
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static byte[] pdfResume() throws IOException {
        String text = """
                John Smith
                Phone 13812345678 Email john@example.com
                Education
                Guangdong University of Technology Computer Science Bachelor 2023-09 - 2027-06 GPA 4.08
                Skills
                Java Spring Boot MySQL Redis Docker Git
                Projects
                Spring Boot Interview Platform
                Role: Backend
                Built SSE streaming follow-up with Redis Stream and MySQL, improved P95 latency from 800ms to 120ms
                Led async task queue design with retries and dead letter handling
                """;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                cs.newLineAtOffset(40, 780);
                for (String line : text.split("\n")) {
                    cs.showText(line);
                    cs.newLineAtOffset(0, -15);
                }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] blankPdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage(PDRectangle.A4));
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docxResume() throws IOException {
        String[] paragraphs = {
                "陈伟国",
                "电话：13812345678 邮箱：chenwei@example.com",
                "教育背景",
                "广东工业大学 计算机科学与技术 本科 2023-09 - 2027-06 GPA 4.08 排名前5%",
                "专业技能",
                "Java、Spring Boot、MySQL、Redis、Docker、Git",
                "项目经历",
                "春招陪练 AI 模拟面试平台",
                "角色：后端",
                "基于 Spring Boot + MySQL + Redis 实现 SSE 流式追问，接口 P95 从 800ms 降到 120ms，支持 1000 并发",
                "主导 Redis Stream 异步任务与死信重试，投递可靠性显著提升",
                "获奖情况",
                "蓝桥杯省赛二等奖"
        };
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String p : paragraphs) {
                doc.createParagraph().createRun().setText(p);
            }
            doc.write(out);
            return out.toByteArray();
        }
    }
}
