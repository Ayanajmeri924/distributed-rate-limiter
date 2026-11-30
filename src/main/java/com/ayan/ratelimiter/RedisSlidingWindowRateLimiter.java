package com.ayan.ratelimiter;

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

    private static final int LIMIT = 5;
    private static final long WINDOW_MS = 60_000;

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> script;

    public RedisSlidingWindowRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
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
                String.valueOf(WINDOW_MS),
                String.valueOf(LIMIT),
                UUID.randomUUID().toString());

        if (result == null || result < 0) {
            return new RateLimitResult(false, 0);
        }
        return new RateLimitResult(true, result);
    }
}