package com.peilian.interview.internal.vector;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * float[] ↔ VARBINARY(float32 小端) 编解码（question_vectors.vector，docs/03：dim * 4 字节）。
 */
public final class VectorCodec {

    private VectorCodec() {
    }

    /** 编码为 float32 小端字节数组（dim * 4 字节，VARBINARY(8192) 上限 dim=2048）。 */
    public static byte[] encode(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        buffer.asFloatBuffer().put(vector);
        return buffer.array();
    }

    /** 从字节数组解码（bytes.length 必须等于 dim * 4）。 */
    public static float[] decode(byte[] bytes, int dim) {
        if (bytes.length != dim * 4) {
            throw new IllegalArgumentException("向量字节长度 " + bytes.length + " 与维度 " + dim + " 不匹配（应为 " + dim * 4 + "）");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] out = new float[dim];
        buffer.asFloatBuffer().get(out);
        return out;
    }
}
