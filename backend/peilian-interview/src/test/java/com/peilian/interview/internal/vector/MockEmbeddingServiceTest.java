package com.peilian.interview.internal.vector;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockEmbeddingServiceTest {

    private final MockEmbeddingService embedder = new MockEmbeddingService();

    @Test
    void deterministicForSameText() {
        float[] a = embedder.embed("MySQL 事务隔离级别与 MVCC 实现");
        float[] b = embedder.embed("MySQL 事务隔离级别与 MVCC 实现");
        assertArrayEquals(a, b, 1e-9f);
        assertSame(MockEmbeddingService.MODEL_NAME, embedder.modelName());
        assertEquals(128, embedder.dim());
        assertEquals(a.length, embedder.dim());
    }

    @Test
    void unitNormAfterEmbedding() {
        float[] v = embedder.embed("Redis 缓存穿透、击穿、雪崩分别怎么解决");
        double norm = 0;
        for (float x : v) {
            norm += (double) x * x;
        }
        assertEquals(1.0, Math.sqrt(norm), 1e-4);
    }

    @Test
    void similarTextHasHigherCosineThanUnrelated() {
        float[] base = embedder.embed("MySQL 索引为什么使用 B+ 树，聚簇索引与回表是什么");
        float[] similar = embedder.embed("MySQL 联合索引最左前缀原则，回表如何避免");
        float[] unrelated = embedder.embed("你未来三年的职业规划是什么，如何回答 HR");

        double simSimilar = MockEmbeddingService.cosine(base, similar);
        double simUnrelated = MockEmbeddingService.cosine(base, unrelated);

        assertTrue(simSimilar > simUnrelated,
                "相似文本余弦 %.3f 应大于不相关文本 %.3f".formatted(simSimilar, simUnrelated));
    }

    @Test
    void blankTextReturnsZeroVector() {
        assertArrayEquals(new float[embedder.dim()], embedder.embed("   "));
        assertArrayEquals(new float[embedder.dim()], embedder.embed(""));
    }

    @Test
    void normalizeStripsPunctuationAndLowercases() {
        assertEquals("hashmap和hashtable区别", MockEmbeddingService.normalize("HashMap 和 Hashtable 区别？！"));
        assertEquals("synchronized锁升级", MockEmbeddingService.normalize("Synchronized 锁升级..."));
    }

    @Test
    void punctuationAndWhitespaceDoNotChangeVector() {
        float[] clean = embedder.embed("ThreadLocal 内存泄漏");
        float[] noisy = embedder.embed("ThreadLocal   内存泄漏！！！");
        assertArrayEquals(clean, noisy, 1e-9f);
    }

    @Test
    void differentTextsProduceDifferentVectors() {
        float[] a = embedder.embed("TCP 三次握手过程");
        float[] b = embedder.embed("HTTP 状态码 401 与 403 的区别");
        assertNotEquals(a, b);
        assertTrue(MockEmbeddingService.cosine(a, b) < 0.9);
    }
}
