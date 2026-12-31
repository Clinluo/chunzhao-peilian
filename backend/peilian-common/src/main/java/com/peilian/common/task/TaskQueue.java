package com.peilian.common.task;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 异步任务队列抽象（ADR-0005）：业务模块只通过本接口投递/消费任务，不直接写 Redis 命令，
 * 便于日后替换为 RabbitMQ / RocketMQ。
 *
 * <p>约定：
 * <ul>
 *   <li>任务为一组字符串键值（stream entry fields），至少包含业务主键；</li>
 *   <li>消费语义为至少一次（at-least-once），业务处理必须幂等；</li>
 *   <li>失败重试：由业务决定延迟时间后调用 {@link #scheduleRetry}，到期由调度器重新投递到原 stream；</li>
 *   <li>超过重试次数写死信流 {@code {stream}:dead}（附加 {@code error} 字段），供人工排查。</li>
 * </ul>
 */
public interface TaskQueue {

    /** 投递任务到 stream，返回消息 ID。 */
    String publish(String stream, Map<String, String> payload);

    /** 写死信到 {@code {stream}:dead}，payload 会附加 {@code error} 字段（超长截断）。 */
    void publishDead(String stream, Map<String, String> payload, String error);

    /** 延迟重新投递：delayMillis 之后由调度器重新发布到 stream。 */
    void scheduleRetry(String delayKey, String stream, Map<String, String> payload, long delayMillis);

    /** 原子领取并移除到期的延迟任务（按到期时间升序），供调度器重新投递。 */
    List<DelayTask> pollDueDelayed(String delayKey, int limit);

    /** 幂等创建消费组（stream 不存在时同时创建）。 */
    void ensureGroup(String stream, String group);

    /** 以消费者身份非阻塞读取未投递消息（{@code >}），无消息返回空列表。 */
    List<StreamTask> poll(String stream, String group, String consumer, int count);

    /** 确认消息（ACK）。 */
    void ack(String stream, String group, String recordId);

    /**
     * 接管 pending 中空闲时间达到 minIdle 的消息（XAUTOCLAIM/XCLAIM 语义，防 Worker 崩溃丢任务），
     * 返回被本消费者接管的消息。
     */
    List<StreamTask> claimStale(String stream, String group, String consumer, Duration minIdle, int count);
}
