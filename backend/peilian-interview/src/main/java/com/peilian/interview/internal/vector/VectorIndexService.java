package com.peilian.interview.internal.vector;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.peilian.interview.internal.entity.Question;
import com.peilian.interview.internal.entity.QuestionVector;
import com.peilian.interview.internal.mapper.QuestionMapper;
import com.peilian.interview.internal.mapper.QuestionVectorMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 向量索引服务（W2-03）：DB 持久化（question_vectors）+ 内存索引（{@link InMemoryVectorIndex}）双向同步。
 *
 * <ul>
 *   <li>启动 {@code @PostConstruct} 加载：上线题目读 DB 向量（model/dim 匹配才复用），缺失或不匹配的题补 embed 并落库；</li>
 *   <li>增量：监听 {@link QuestionVectorEvent}（题目创建/编辑/上下线/导入后由 QuestionService 发布），上线 upsert、下线 remove；</li>
 *   <li>全量：{@link #reindexAll()} 清空重建（管理端 POST /admin/questions/reindex 触发）；</li>
 *   <li>降级：embed 失败只记日志不阻断（该题不入索引，检索退化为纯全文，docs/06 5.4）。</li>
 * </ul>
 */
@Service
public class VectorIndexService {

    private static final Logger log = LoggerFactory.getLogger(VectorIndexService.class);

    private final QuestionMapper questionMapper;
    private final QuestionVectorMapper vectorMapper;
    private final EmbeddingService embeddingService;
    private final InMemoryVectorIndex index = new InMemoryVectorIndex();

    public VectorIndexService(QuestionMapper questionMapper, QuestionVectorMapper vectorMapper,
                              EmbeddingService embeddingService) {
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
        this.vectorMapper = Objects.requireNonNull(vectorMapper, "vectorMapper");
        this.embeddingService = Objects.requireNonNull(embeddingService, "embeddingService");
    }

    /** 启动加载：DB 向量优先，缺失/过期（model 或 dim 不匹配）补算。 */
    @PostConstruct
    public void loadFromDb() {
        List<Question> online = questionMapper.selectList(
                new LambdaQueryWrapper<Question>().eq(Question::getStatus, Question.STATUS_ONLINE));
        Map<Long, QuestionVector> stored = new HashMap<>();
        for (QuestionVector row : vectorMapper.selectList(null)) {
            stored.put(row.getQuestionId(), row);
        }
        List<InMemoryVectorIndex.Entry> entries = new ArrayList<>(online.size());
        List<Question> needEmbed = new ArrayList<>();
        for (Question q : online) {
            QuestionVector row = stored.get(q.getId());
            if (row != null && embeddingService.modelName().equals(row.getModel())
                    && row.getDim() != null && row.getDim() == embeddingService.dim()
                    && row.getVector() != null) {
                try {
                    entries.add(new InMemoryVectorIndex.Entry(q.getId(),
                            VectorCodec.decode(row.getVector(), embeddingService.dim()),
                            new InMemoryVectorIndex.Meta(q.getCategory(), q.getDifficulty())));
                    continue;
                } catch (RuntimeException e) {
                    log.warn("vector decode failed for question {}, will re-embed: {}", q.getId(), e.getMessage());
                }
            }
            needEmbed.add(q);
        }
        for (Question q : needEmbed) {
            persistVector(q.getId(), embeddingText(q), q.getCategory(), q.getDifficulty(), entries);
        }
        index.replaceAll(entries);
        log.info("vector index loaded: online={} indexed={} re-embedded={} model={} dim={}",
                online.size(), entries.size(), needEmbed.size(), embeddingService.modelName(), embeddingService.dim());
    }

    /** 单题同步（上线或更新）：embed → 落库 → 内存 upsert；失败只记日志。 */
    public void syncQuestion(Long questionId, String embeddingText, String category, String difficulty) {
        Objects.requireNonNull(questionId, "questionId");
        List<InMemoryVectorIndex.Entry> sink = new ArrayList<>(1);
        if (persistVector(questionId, embeddingText, category, difficulty, sink)) {
            index.upsert(questionId, sink.get(0).vector(), sink.get(0).meta());
        }
    }

    /** 单题下线：移除内存索引（DB 向量行保留，重新上线时由 syncQuestion 覆盖）。 */
    public void removeQuestion(Long questionId) {
        index.remove(questionId);
    }

    /** 全量重建（管理端 reindex）：清空 DB 与内存，全部上线题重新 embed。 */
    public ReindexResult reindexAll() {
        long start = System.nanoTime();
        vectorMapper.delete(null);
        List<Question> online = questionMapper.selectList(
                new LambdaQueryWrapper<Question>().eq(Question::getStatus, Question.STATUS_ONLINE));
        List<InMemoryVectorIndex.Entry> entries = new ArrayList<>(online.size());
        int failed = 0;
        for (Question q : online) {
            if (!persistVector(q.getId(), embeddingText(q), q.getCategory(), q.getDifficulty(), entries)) {
                failed++;
            }
        }
        index.replaceAll(entries);
        long tookMs = (System.nanoTime() - start) / 1_000_000L;
        log.info("vector reindex finished: online={} indexed={} failed={} tookMs={}",
                online.size(), entries.size(), failed, tookMs);
        return new ReindexResult(entries.size(), failed, tookMs,
                embeddingService.modelName(), embeddingService.dim());
    }

    /** 混合检索的向量路入口（HybridRetriever 调用）。 */
    public List<InMemoryVectorIndex.Hit> topK(float[] query, int k,
                                              java.util.Set<Long> excludeIds,
                                              String category, String difficulty) {
        java.util.function.Predicate<InMemoryVectorIndex.Meta> filter = null;
        if (category != null || difficulty != null) {
            filter = meta -> (category == null || category.equals(meta.category()))
                    && (difficulty == null || difficulty.equals(meta.difficulty()));
        }
        return index.topK(query, k, excludeIds, filter);
    }

    public int indexedCount() {
        return index.size();
    }

    /** 题目可检索文本 = 题干 + 标签（全文索引同样是 stem+tags，两路口径一致）。 */
    public static String embeddingText(Question question) {
        String tags = question.getTags() == null ? "" : question.getTags();
        return question.getStem() + " " + tags;
    }

    /** embed + 落库；成功把条目追加进 sink 并返回 true，失败（含 embed 抛错）返回 false。 */
    private boolean persistVector(Long questionId, String embeddingText, String category,
                                  String difficulty, List<InMemoryVectorIndex.Entry> sink) {
        try {
            float[] vector = embeddingService.embed(embeddingText);
            QuestionVector row = new QuestionVector();
            row.setQuestionId(questionId);
            row.setModel(embeddingService.modelName());
            row.setDim(embeddingService.dim());
            row.setVector(VectorCodec.encode(vector));
            QuestionVector existing = vectorMapper.selectById(questionId);
            if (existing == null) {
                vectorMapper.insert(row);
            } else {
                vectorMapper.updateById(row);
            }
            sink.add(new InMemoryVectorIndex.Entry(questionId, vector,
                    new InMemoryVectorIndex.Meta(category, difficulty)));
            return true;
        } catch (RuntimeException e) {
            // 降级：该题不入向量索引，检索退化为全文；不阻断导入/创建主流程
            log.warn("vector persist failed for question {}: {}", questionId, e.getMessage());
            return false;
        }
    }

    /** reindex 结果（管理端响应）。 */
    public record ReindexResult(int indexed, int failed, long tookMs, String model, int dim) {
    }

    @EventListener
    public void onQuestionChanged(QuestionVectorEvent event) {
        if (event.online()) {
            syncQuestion(event.questionId(), event.embeddingText(), event.category(), event.difficulty());
        } else {
            removeQuestion(event.questionId());
        }
    }
}
