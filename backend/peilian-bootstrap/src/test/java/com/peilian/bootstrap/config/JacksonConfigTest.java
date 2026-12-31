package com.peilian.bootstrap.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JacksonConfigTest {

    private static ObjectMapper mapper;

    @BeforeAll
    static void init() {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        JacksonConfig.customize(builder);
        mapper = builder.build();
    }

    record Sample(Long id, long count, BigInteger big, LocalDateTime createdAt, LocalDate day) {
    }

    @Test
    void longAndBigIntegerSerializeAsString_primitiveStaysNumber() throws Exception {
        Sample sample = new Sample(1234567890123456789L, 42L, new BigInteger("98765432109876543210"),
                LocalDateTime.of(2027, 1, 5, 10, 30, 0), LocalDate.of(2027, 1, 5));
        JsonNode node = mapper.readTree(mapper.writeValueAsString(sample));

        assertTrue(node.get("id").isTextual(), "Long 应序列化为字符串");
        assertEquals("1234567890123456789", node.get("id").asText());
        assertTrue(node.get("count").isNumber(), "基本类型 long 应保持数字");
        assertEquals(42L, node.get("count").asLong());
        assertTrue(node.get("big").isTextual());
        assertEquals("98765432109876543210", node.get("big").asText());
    }

    @Test
    void localDateTimeSerializesWithShanghaiOffset() throws Exception {
        Sample sample = new Sample(1L, 1L, BigInteger.ONE,
                LocalDateTime.of(2027, 1, 5, 10, 30, 0), LocalDate.of(2027, 1, 5));
        JsonNode node = mapper.readTree(mapper.writeValueAsString(sample));

        assertEquals("2027-01-05T10:30:00+08:00", node.get("createdAt").asText());
        assertEquals("2027-01-05", node.get("day").asText());
    }

    @Test
    void localDateTimeSerializesMillisAndDropsTrailingZeroNanos() throws Exception {
        record Ts(LocalDateTime t) {
        }
        assertEquals("2027-01-05T10:30:00.123+08:00",
                mapper.readTree(mapper.writeValueAsString(
                        new Ts(LocalDateTime.of(2027, 1, 5, 10, 30, 0, 123_000_000)))).get("t").asText());
    }

    @Test
    void deserializeOffsetZuluAndLocalFormats() throws Exception {
        assertEquals(LocalDateTime.of(2027, 1, 5, 10, 30),
                mapper.readValue("\"2027-01-05T10:30:00+08:00\"", LocalDateTime.class));
        // UTC 02:30 等价于上海 10:30
        assertEquals(LocalDateTime.of(2027, 1, 5, 10, 30),
                mapper.readValue("\"2027-01-05T02:30:00Z\"", LocalDateTime.class));
        assertEquals(LocalDateTime.of(2027, 1, 5, 10, 30),
                mapper.readValue("\"2027-01-05T10:30:00\"", LocalDateTime.class));
        assertEquals(LocalDateTime.of(2027, 1, 5, 10, 30),
                mapper.readValue("\"2027-01-05 10:30:00\"", LocalDateTime.class));
        assertEquals(LocalDateTime.of(2027, 1, 5, 10, 30, 0, 123_000_000),
                mapper.readValue("\"2027-01-05 10:30:00.123\"", LocalDateTime.class));
    }

    @Test
    void deserializeNullAndBlankAsNull() throws Exception {
        assertNull(mapper.readValue("null", LocalDateTime.class));
        assertNull(mapper.readValue("\"  \"", LocalDateTime.class));
    }

    @Test
    void invalidDateTimeFailsWithReadableMessage() {
        Exception ex = assertThrows(Exception.class,
                () -> mapper.readValue("\"2027/01/05 10:30\"", LocalDateTime.class));
        assertTrue(ex.getMessage().contains("无法解析时间"), "错误信息应提示格式: " + ex.getMessage());
    }

    @Test
    void deserializeStringIdIntoLong() throws Exception {
        Sample sample = mapper.readValue(
                "{\"id\":\"1234567890123456789\",\"count\":7,\"createdAt\":\"2027-01-05T10:30:00+08:00\"}",
                Sample.class);
        assertEquals(1234567890123456789L, sample.id());
        assertEquals(7L, sample.count());
        assertEquals(LocalDateTime.of(2027, 1, 5, 10, 30), sample.createdAt());
    }
}
