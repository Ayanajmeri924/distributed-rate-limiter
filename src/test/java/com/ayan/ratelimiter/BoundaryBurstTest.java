package com.ayan.ratelimiter;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.context.annotation.Import;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(RedisTestContainerConfig.class)
class BoundaryBurstTest {

    @Autowired
    StringRedisTemplate redis;

    private int send(RateLimiter limiter, String key, int n) {
        int allowed = 0;
        for (int i = 0; i < n; i++) {
            if (limiter.tryAcquire(key).allowed()) {
                allowed++;
            }
        }
        return allowed;
    }

    private int runScenario(RateLimiter limiter) throws InterruptedException {
        String key = "burst-" + UUID.randomUUID();
        int total = 0;
        total += send(limiter, key, 1);   // t = 0.0s: the window starts
        Thread.sleep(1700);
        total += send(limiter, key, 4);   // t = 1.7s: end of the window
        Thread.sleep(500);
        total += send(limiter, key, 5);   // t = 2.2s: just after the window rolled over
        return total;
    }

    @Test
    void compareFixedAndSlidingWindow() throws Exception {
        // limit 5 per 2 seconds
        int fixed = runScenario(new RedisFixedWindowRateLimiter(redis, 5, 2));
        int sliding = runScenario(new RedisSlidingWindowRateLimiter(redis, 5, 2));

        System.out.println("Fixed window allowed:   " + fixed + " of 10");
        System.out.println("Sliding window allowed: " + sliding + " of 10");

        assertEquals(10, fixed);
        assertTrue(sliding <= 6);
    }
}