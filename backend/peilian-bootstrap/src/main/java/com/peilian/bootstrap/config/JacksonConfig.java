package com.peilian.bootstrap.config;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.io.IOException;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * Web 层 JSON 序列化约定（docs/04 1.2）：
 * <ul>
 *   <li>Long / BigInteger 统一序列化为字符串（避免前端 JS 丢失 19 位精度）；基本类型 long 保持数字。</li>
 *   <li>LocalDateTime 序列化为带时区偏移的 ISO-8601，如 {@code 2027-01-05T10:30:00+08:00}。</li>
 *   <li>反序列化兼容 ISO 带偏移 / 带 Z / 本地时间 / 空格分隔多种写法，统一转成 Asia/Shanghai 本地时间。</li>
 * </ul>
 * 说明：数据库 DATETIME 存的是 Asia/Shanghai 本地时间，故 LocalDateTime 视为该时区墙上时间。
 */
@Configuration
public class JacksonConfig {

    /** 业务与存储统一使用的时区（与 MySQL 连接时区、compose 的 TZ 一致）。 */
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    public static final ZoneOffset BUSINESS_OFFSET = ZoneOffset.ofHours(8);

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer peilianJacksonCustomizer() {
        return JacksonConfig::customize;
    }

    public static void customize(Jackson2ObjectMapperBuilder builder) {
        builder.serializerByType(Long.class, ToStringSerializer.instance);
        builder.serializerByType(BigInteger.class, ToStringSerializer.instance);
        builder.serializerByType(LocalDateTime.class, new ShanghaiOffsetDateTimeSerializer());
        builder.deserializerByType(LocalDateTime.class, new FlexibleLocalDateTimeDeserializer());
        // 时间一律输出为字符串，不输出时间戳
        builder.featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /** LocalDateTime（视为 Asia/Shanghai 墙上时间）→ {@code 2027-01-05T10:30:00+08:00}。 */
    static final class ShanghaiOffsetDateTimeSerializer extends JsonSerializer<LocalDateTime> {
        @Override
        public void serialize(LocalDateTime value, JsonGenerator gen, SerializerProvider serializers)
                throws IOException {
            gen.writeString(value.atOffset(BUSINESS_OFFSET).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        }
    }

    static final class FlexibleLocalDateTimeDeserializer extends JsonDeserializer<LocalDateTime> {
        @Override
        public LocalDateTime deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            String text = parser.getValueAsString();
            if (text == null || text.isBlank()) {
                return null;
            }
            try {
                return parseFlexible(text.trim());
            } catch (IllegalArgumentException e) {
                throw InvalidFormatException.from(parser, e.getMessage(), text, LocalDateTime.class);
            }
        }
    }

    /**
     * 兼容以下写法并统一成 Asia/Shanghai 本地时间：
     * <ul>
     *   <li>2027-01-05T10:30:00+08:00（推荐）</li>
     *   <li>2027-01-05T02:30:00Z（UTC，将转成 10:30 本地时间）</li>
     *   <li>2027-01-05T10:30:00 / 2027-01-05T10:30（本地时间）</li>
     *   <li>2027-01-05 10:30:00（表单常见写法）</li>
     * </ul>
     */
    static LocalDateTime parseFlexible(String text) {
        try {
            return OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                    .atZoneSameInstant(BUSINESS_ZONE).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // 继续尝试下一种格式
        }
        try {
            return ZonedDateTime.parse(text, DateTimeFormatter.ISO_ZONED_DATE_TIME)
                    .withZoneSameInstant(BUSINESS_ZONE).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // 继续尝试下一种格式
        }
        try {
            return LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeParseException ignored) {
            // 继续尝试下一种格式
        }
        try {
            return LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss[.SSS]"));
        } catch (DateTimeParseException ignored) {
            // 继续尝试下一种格式
        }
        throw new IllegalArgumentException(
                "无法解析时间: " + text + "，请使用 ISO-8601 格式（如 2027-01-05T10:30:00+08:00）");
    }
}
