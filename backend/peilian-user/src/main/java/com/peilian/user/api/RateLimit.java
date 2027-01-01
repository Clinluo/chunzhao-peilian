package com.peilian.user.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记一个需要限流的接口方法（W2-06，docs/04 第 4 节）。
 *
 * <p>由 {@code RateLimitInterceptor} 读取：按「当前登录用户 + 场景」做 Redis 滑动窗口计数，
 * 窗口内超过上限时抛 {@code 429}（code=10029，data.reason=USER_RATE_LIMIT，响应头 Retry-After）。
 * 仅对已登录用户生效；阈值来自 {@code peilian.rate-limit.scenes.{scene.code}} 配置，
 * 未配置时使用场景枚举默认值。
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    /** 限流场景。 */
    RateLimitScene value();
}
