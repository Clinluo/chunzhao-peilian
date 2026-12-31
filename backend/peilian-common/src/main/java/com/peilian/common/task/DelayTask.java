package com.peilian.common.task;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 从延迟队列（ZSet）取出的到期任务。
 *
 * @param stream  到期后应重新投递到的目标 Stream
 * @param payload 原始任务字段
 */
public record DelayTask(String stream, Map<String, String> payload) {

    public DelayTask {
        payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }
}
