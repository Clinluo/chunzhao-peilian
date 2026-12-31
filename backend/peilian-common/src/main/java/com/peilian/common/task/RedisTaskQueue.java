package com.peilian.common.task;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 基于 Redis Stream + ZSet 的 {@link TaskQueue} 实现（ADR-0005）。
 *
 * <ul>
 *   <li>Stream：{@code XADD} 投递，消费组 {@code XREADGROUP} 读取，{@code XACK} 确认；</li>
 *   <li>失败重试：延迟 ZSet（score=到期毫秒时间戳），Lua 原子 {@code ZRANGEBYSCORE + ZREM} 领取；</li>
 *   <li>崩溃兜底：{@code XPENDING + XCLAIM} 接管空闲超阈值的 pending 消息；</li>
 *   <li>死信：{@code {stream}:dead}。</li>
 * </ul>
 * 连接工厂由使用方（bootstrap）通过 StringRedisTemplate 提供。
 */
public class RedisTaskQueue implements TaskQueue {

    private static final Logger log = LoggerFactory.getLogger(RedisTaskQueue.class);

    private static final int MAX_ERROR_CHARS = 500;

    /** 原子领取到期的延迟任务：ZRANGEBYSCORE ... LIMIT 0 n 后 ZREM 同一批成员。 */
    private static final DefaultRedisScript<List> POLL_DUE_SCRIPT = new DefaultRedisScript<>(
            "local items = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', ARGV[1], 'LIMIT', 0, tonumber(ARGV[2]))\n"
                    + "if #items > 0 then redis.call('ZREM', KEYS[1], unpack(items)) end\n"
                    + "return items",
            List.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisTaskQueue(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public String publish(String stream, Map<String, String> payload) {
        RecordId id = ops().add(stream, new LinkedHashMap<>(payload));
        return id == null ? null : id.getValue();
    }

    @Override
    public void publishDead(String stream, Map<String, String> payload, String error) {
        Map<String, String> dead = new LinkedHashMap<>(payload);
        dead.put("error", truncate(error, MAX_ERROR_CHARS));
        ops().add(stream + ":dead", dead);
    }

    @Override
    public void scheduleRetry(String delayKey, String stream, Map<String, String> payload, long delayMillis) {
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("stream", stream);
        member.put("payload", new LinkedHashMap<>(payload));
        member.put("nonce", UUID.randomUUID().toString());
        String json;
        try {
            json = objectMapper.writeValueAsString(member);
        } catch (Exception e) {
            throw new IllegalStateException("延迟任务序列化失败", e);
        }
        double dueAt = System.currentTimeMillis() + Math.max(0L, delayMillis);
        redis.opsForZSet().add(delayKey, json, dueAt);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public List<DelayTask> pollDueDelayed(String delayKey, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<?> raw = redis.execute(POLL_DUE_SCRIPT, List.of(delayKey),
                String.valueOf(System.currentTimeMillis()), String.valueOf(limit));
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<DelayTask> tasks = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item == null) {
                continue;
            }
            try {
                JsonNode node = objectMapper.readTree(String.valueOf(item));
                String stream = node.path("stream").asText(null);
                JsonNode payloadNode = node.get("payload");
                if (stream == null || stream.isBlank() || payloadNode == null || !payloadNode.isObject()) {
                    log.warn("丢弃格式非法的延迟任务 member={}", abbreviate(String.valueOf(item)));
                    continue;
                }
                Map<String, String> payload = objectMapper.convertValue(payloadNode,
                        new TypeReference<LinkedHashMap<String, String>>() {
                        });
                tasks.add(new DelayTask(stream, payload));
            } catch (Exception e) {
                log.warn("解析延迟任务失败 member={} err={}", abbreviate(String.valueOf(item)), e.toString());
            }
        }
        return tasks;
    }

    @Override
    public void ensureGroup(String stream, String group) {
        try {
            redis.execute((RedisCallback<Object>) connection -> {
                connection.streamCommands().xGroupCreate(stream.getBytes(StandardCharsets.UTF_8), group,
                        ReadOffset.from("0"), true);
                return null;
            });
        } catch (RuntimeException e) {
            if (!isBusyGroup(e)) {
                throw e;
            }
        }
    }

    @Override
    public List<StreamTask> poll(String stream, String group, String consumer, int count) {
        List<MapRecord<String, Object, Object>> records = ops().read(
                Consumer.from(group, consumer),
                StreamReadOptions.empty().count(Math.max(1, count)),
                StreamOffset.create(stream, ReadOffset.lastConsumed()));
        return toTasks(records);
    }

    @Override
    public void ack(String stream, String group, String recordId) {
        ops().acknowledge(stream, group, recordId);
    }

    @Override
    public List<StreamTask> claimStale(String stream, String group, String consumer, Duration minIdle, int count) {
        PendingMessages pending = ops().pending(stream, group, Range.unbounded(), Math.max(1, count));
        if (pending == null || pending.isEmpty()) {
            return List.of();
        }
        RecordId[] ids = pending.stream().map(PendingMessage::getId).toArray(RecordId[]::new);
        List<MapRecord<String, Object, Object>> claimed = ops().claim(stream, group, consumer, minIdle, ids);
        return toTasks(claimed);
    }

    // ---------- 内部辅助 ----------

    private StreamOperations<String, Object, Object> ops() {
        return redis.opsForStream();
    }

    private static List<StreamTask> toTasks(List<MapRecord<String, Object, Object>> records) {
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        List<StreamTask> tasks = new ArrayList<>(records.size());
        for (MapRecord<String, Object, Object> record : records) {
            Map<String, String> payload = new LinkedHashMap<>();
            if (record.getValue() != null) {
                record.getValue().forEach((k, v) -> {
                    if (k != null && v != null) {
                        payload.put(String.valueOf(k), String.valueOf(v));
                    }
                });
            }
            tasks.add(new StreamTask(record.getId().getValue(), payload));
        }
        return tasks;
    }

    private static boolean isBusyGroup(Throwable e) {
        Throwable cur = e;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains("BUSYGROUP")) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String abbreviate(String s) {
        return s.length() <= 120 ? s : s.substring(0, 120) + "...";
    }
}
