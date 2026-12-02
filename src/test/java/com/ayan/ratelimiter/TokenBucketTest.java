package com.ayan.ratelimiter;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(RedisTestContainerConfig.class)
class TokenBucketTest {

    @Autowired
    StringRedisTemplate redis;

    @Test
    void burstThenGradualRefill() throws Exception {
        // capacity 5, refill 5 tokens per 2 seconds = 2.5 tokens per second
        RateLimiter limiter = new RedisTokenBucketRateLimiter(redis, 5, 2);
        String key = "bucket-" + UUID.randomUUID();

        // 1) a full bucket allows an immediate burst of 5
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.tryAcquire(key).allowed());
        }

        // 2) the 6th is blocked, the bucket is empty
        assertFalse(limiter.tryAcquire(key).allowed());

        // 3) after 1 second about 2.5 tokens have dripped back
        Thread.sleep(1000);
        int allowed = 0;
        for (int i = 0; i < 3; i++) {
            if (limiter.tryAcquire(key).allowed()) {
                allowed++;
            }
        }
        System.out.println("After 1s of refill, allowed: " + allowed + " of 3");

        assertTrue(allowed >= 2 && allowed <= 3);
    }
}