package com.peilian.interview.internal.vector;

import java.util.List;

/**
 * 向量化服务 SPI（docs/06 第 5 节步骤 4；docs/05 W2-03）。
 *
 * <p>W2-03 仅提供确定性 Mock 实现（{@link MockEmbeddingService}，字符 ngram 哈希，
 * 无网络无 API Key）；W3/W4 接入真实 Embedding 供应商后，实现本接口替换即可，
 * 检索层不感知实现。Embedding 调用失败由调用方降级：检索退化为纯全文（docs/06 5.4）。
 */
public interface EmbeddingService {

    /** embedding 模型名（写入 question_vectors.model，换模型后可识别过期向量）。 */
    String modelName();

    /** 向量维度（写入 question_vectors.dim）。 */
    int dim();

    /**
     * 把一段文本转向量。
     *
     * @param text 题干 + 标签拼接文本（调用方拼接），不可为 null
     * @return L2 归一化后的向量（维度恒为 {@link #dim()}）；空白文本返回零向量
     */
    float[] embed(String text);

    /** 批量转向量（默认逐条循环，实现可覆盖为批量 API）。 */
    default List<float[]> embedBatch(List<String> texts) {
        return texts.stream().map(this::embed).toList();
    }
}
