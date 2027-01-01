package com.peilian.interview.internal.vector;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VectorCodecTest {

    @Test
    void roundTripPreservesValues() {
        Random random = new Random(42);
        float[] vector = new float[128];
        for (int i = 0; i < vector.length; i++) {
            vector[i] = random.nextFloat() - 0.5f;
        }

        byte[] bytes = VectorCodec.encode(vector);
        assertEquals(128 * 4, bytes.length);

        float[] decoded = VectorCodec.decode(bytes, 128);
        // float32 精度（Java float 本身就是 32 位，应无损）
        assertArrayEquals(vector, decoded, 1e-9f);
    }

    @Test
    void littleEndianLayout() {
        byte[] bytes = VectorCodec.encode(new float[]{1.0f});
        // 1.0f = 0x3F800000 → 小端字节序应为 [0x00, 0x00, 0x80, 0x3F]
        assertEquals(0x00, bytes[0] & 0xFF);
        assertEquals(0x00, bytes[1] & 0xFF);
        assertEquals(0x80, bytes[2] & 0xFF);
        assertEquals(0x3F, bytes[3] & 0xFF);
    }

    @Test
    void decodeRejectsWrongLength() {
        assertThrows(IllegalArgumentException.class, () -> VectorCodec.decode(new byte[4], 2));
    }
}
