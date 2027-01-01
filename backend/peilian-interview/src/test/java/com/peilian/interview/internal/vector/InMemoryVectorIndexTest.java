package com.peilian.interview.internal.vector;

import com.peilian.interview.internal.vector.InMemoryVectorIndex.Hit;
import com.peilian.interview.internal.vector.InMemoryVectorIndex.Meta;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryVectorIndexTest {

    private final InMemoryVectorIndex index = new InMemoryVectorIndex();

    private static float[] unit(float... dims) {
        float[] v = new float[4];
        for (int i = 0; i < dims.length; i++) {
            v[i] = dims[i];
        }
        float norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        norm = (float) Math.sqrt(norm);
        for (int i = 0; i < v.length; i++) {
            v[i] /= norm;
        }
        return v;
    }

    @Test
    void topKOrdersByCosineDescending() {
        index.upsert(1L, unit(1, 0, 0, 0), new Meta("MYSQL", "EASY"));
        index.upsert(2L, unit(0.9f, 0.1f, 0, 0), new Meta("MYSQL", "EASY"));
        index.upsert(3L, unit(0, 1, 0, 0), new Meta("REDIS", "NORMAL"));

        List<Hit> hits = index.topK(unit(1, 0, 0, 0), 3, null, null);

        assertEquals(3, hits.size());
        assertEquals(1L, hits.get(0).questionId());
        assertEquals(2L, hits.get(1).questionId());
        assertEquals(3L, hits.get(2).questionId());
        assertTrue(hits.get(0).cosine() > 0.999);
    }

    @Test
    void topKLimitsResultSize() {
        for (long id = 1; id <= 10; id++) {
            index.upsert(id, unit(1, 0, id / 100f, 0), new Meta("MYSQL", "EASY"));
        }
        assertEquals(3, index.topK(unit(1, 0, 0, 0), 3, null, null).size());
        assertEquals(10, index.size());
    }

    @Test
    void excludeIdsAreSkipped() {
        index.upsert(1L, unit(1, 0, 0, 0), new Meta(null, null));
        index.upsert(2L, unit(0.8f, 0.6f, 0, 0), new Meta(null, null));

        List<Hit> hits = index.topK(unit(1, 0, 0, 0), 5, Set.of(1L), null);

        assertEquals(1, hits.size());
        assertEquals(2L, hits.get(0).questionId());
    }

    @Test
    void metaFilterNarrowsCandidates() {
        index.upsert(1L, unit(1, 0, 0, 0), new Meta("MYSQL", "EASY"));
        index.upsert(2L, unit(0.9f, 0.4f, 0, 0), new Meta("REDIS", "EASY"));
        index.upsert(3L, unit(0.5f, 0.9f, 0, 0), new Meta("MYSQL", "HARD"));

        List<Hit> onlyMysqlEasy = index.topK(unit(1, 0, 0, 0), 5, null,
                meta -> "MYSQL".equals(meta.category()) && "EASY".equals(meta.difficulty()));

        assertEquals(1, onlyMysqlEasy.size());
        assertEquals(1L, onlyMysqlEasy.get(0).questionId());
    }

    @Test
    void removeDropsEntry() {
        index.upsert(1L, unit(1, 0, 0, 0), new Meta(null, null));
        index.remove(1L);
        assertEquals(0, index.size());
        assertFalse(index.contains(1L));
        assertTrue(index.topK(unit(1, 0, 0, 0), 5, null, null).isEmpty());
    }

    @Test
    void replaceAllReplacesWholeContent() {
        index.upsert(1L, unit(1, 0, 0, 0), new Meta(null, null));
        index.replaceAll(List.of(
                new InMemoryVectorIndex.Entry(7L, unit(0, 1, 0, 0), new Meta("MQ", "NORMAL")),
                new InMemoryVectorIndex.Entry(8L, unit(0, 0, 1, 0), new Meta("MQ", "NORMAL"))));

        assertEquals(2, index.size());
        assertFalse(index.contains(1L));
        assertTrue(index.contains(7L));
        List<Hit> hits = index.topK(unit(0, 1, 0, 0), 5, null, null);
        assertEquals(7L, hits.get(0).questionId());
    }

    @Test
    void zeroVectorScoresZero() {
        index.upsert(1L, new float[4], new Meta(null, null));
        List<Hit> hits = index.topK(unit(1, 0, 0, 0), 5, null, null);
        assertEquals(0.0, hits.get(0).cosine());
    }
}
