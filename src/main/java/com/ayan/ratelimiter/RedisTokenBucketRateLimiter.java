package com.ayan.ratelimiter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "ratelimiter.algorithm", havingValue = "token-bucket")
public class RedisTokenBucketRateLimiter implements RateLimiter {

    private final int capacity;
    private final double refillPerSecond;
    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> script;

    public RedisTokenBucketRateLimiter(StringRedisTemplate redis,
                                       @Value("${ratelimiter.limit:5}") int capacity,
                                       @Value("${ratelimiter.window-seconds:60}") long windowSeconds) {
        this.redis = redis;
        this.capacity = capacity;
        this.refillPerSecond = (double) capacity / windowSeconds;
        this.script = new DefaultRedisScript<>();
        this.script.setLocation(new ClassPathResource("scripts/token_bucket.lua"));
        this.script.setResultType(Long.class);
    }

    @Override
    public RateLimitResult tryAcquire(String key) {
        String redisKey = "rate:bucket:" + key;

        Long result = redis.execute(
                script,
                List.of(redisKey),
                String.valueOf(capacity),
                String.valueOf(refillPerSecond));

        if (result == null || result < 0) {
            return new RateLimitResult(false, 0);
        }
        return new RateLimitResult(true, result);
    }
}