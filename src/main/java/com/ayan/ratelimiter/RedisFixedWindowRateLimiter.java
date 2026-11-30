package com.ayan.ratelimiter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "ratelimiter.algorithm", havingValue = "fixed-window", matchIfMissing = true)
public class RedisFixedWindowRateLimiter implements RateLimiter {

    private final int limit;
    private final long windowSeconds;
    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> script;

    public RedisFixedWindowRateLimiter(StringRedisTemplate redis,
                                       @Value("${ratelimiter.limit:5}") int limit,
                                       @Value("${ratelimiter.window-seconds:60}") long windowSeconds) {
        this.redis = redis;
        this.limit = limit;
        this.windowSeconds = windowSeconds;
        this.script = new DefaultRedisScript<>();
        this.script.setLocation(new ClassPathResource("scripts/fixed_window.lua"));
        this.script.setResultType(Long.class);
    }

    @Override
    public RateLimitResult tryAcquire(String key) {
        String redisKey = "rate:" + key;

        Long count = redis.execute(script, List.of(redisKey), String.valueOf(windowSeconds));

        if (count != null && count <= limit) {
            return new RateLimitResult(true, limit - count);
        }
        return new RateLimitResult(false, 0);
    }
}