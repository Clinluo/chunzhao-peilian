package com.peilian.common.task;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 从 Stream 读取到的一条任务消息。
 *
 * @param recordId Stream 消息 ID（用于 ACK）
 * @param payload  消息字段（全部按字符串读写）
 */
public record StreamTask(String recordId, Map<String, String> payload) {

    public StreamTask {
        payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }

    /** 读取字段，缺失返回 null。 */
    public String field(String key) {
        return payload.get(key);
    }
}
