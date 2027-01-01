package com.peilian.interview.internal.vector;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 确定性 Mock 向量化（W2-03，ADR-0004：本地/测试不依赖外部服务）。
 *
 * <p>原理：字符 n-gram 哈希到固定维度桶（类似 hashing trick），词频累加后 L2 归一化。
 * 相似文本（字符重叠多）余弦相似度高，足以让混合检索的向量路生效；
 * 确定性保证重启/reindex 结果一致，可单测可回归。真实语义向量在 W3+ 换供应商实现。
 */
@Component
public class MockEmbeddingService implements EmbeddingService {

    public static final String MODEL_NAME = "mock-char-ngram-v1";
    public static final int DIM = 128;

    /** 提取的字符 n-gram 长度集合（2 与 3 兼顾中文词组与英文单词片段）。 */
    private static final int[] NGRAM_SIZES = {2, 3};

    @Override
    public String modelName() {
        return MODEL_NAME;
    }

    @Override
    public int dim() {
        return DIM;
    }

    @Override
    public float[] embed(String text) {
        Objects.requireNonNull(text, "text");
        float[] vector = new float[DIM];
        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            return vector; // 空文本 → 零向量（余弦相似度按 0 处理）
        }
        for (int n : NGRAM_SIZES) {
            if (normalized.length() < n) {
                continue;
            }
            for (int i = 0; i + n <= normalized.length(); i++) {
                String gram = normalized.substring(i, i + n);
                int bucket = Math.floorMod(gram.hashCode(), DIM);
                vector[bucket] += 1.0f;
            }
        }
        float norm = 0f;
        for (float v : vector) {
            norm += v * v;
        }
        norm = (float) Math.sqrt(norm);
        if (norm > 0f) {
            for (int i = 0; i < DIM; i++) {
                vector[i] /= norm;
            }
        }
        return vector;
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        List<float[]> out = new ArrayList<>(texts.size());
        for (String text : texts) {
            out.add(embed(text));
        }
        return out;
    }

    /** 归一化：小写、去空白与标点，仅保留字母/数字/CJK（ngram 对格式噪声更鲁棒）。 */
    static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c) || isCjk(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    private static boolean isCjk(char c) {
        return (c >= '\u4e00' && c <= '\u9fff') || (c >= '\u3400' && c <= '\u4dbf');
    }

    /** 相似度计算便捷方法（测试与排障用）。 */
    static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length && i < b.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
