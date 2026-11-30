package com.ayan.ratelimiter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "ratelimiter.algorithm", havingValue = "sliding-window")
public class RedisSlidingWindowRateLimiter implements RateLimiter {

    private final int limit;
    private final long windowMs;
    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> script;

    public RedisSlidingWindowRateLimiter(StringRedisTemplate redis,
                                         @Value("${ratelimiter.limit:5}") int limit,
                                         @Value("${ratelimiter.window-seconds:60}") long windowSeconds) {
        this.redis = redis;
        this.limit = limit;
        this.windowMs = windowSeconds * 1000;
        this.script = new DefaultRedisScript<>();
        this.script.setLocation(new ClassPathResource("scripts/sliding_window.lua"));
        this.script.setResultType(Long.class);
    }

    @Override
    public RateLimitResult tryAcquire(String key) {
        String redisKey = "rate:sliding:" + key;

        Long result = redis.execute(
                script,
                List.of(redisKey),
                String.valueOf(windowMs),
                String.valueOf(limit),
                UUID.randomUUID().toString());

        if (result == null || result < 0) {
            return new RateLimitResult(false, 0);
        }
        return new RateLimitResult(true, result);
    }
}