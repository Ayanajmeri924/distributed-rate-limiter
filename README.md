# Distributed Rate Limiter

A rate limiter for Spring Boot APIs, backed by Redis. It implements three algorithms (fixed window, sliding window, token bucket), runs each decision atomically as a Redis Lua script, and protects every endpoint through a servlet filter. Because the counters live in Redis, the limits hold across multiple app instances.

Built with Java 21, Spring Boot, Redis, Lua, Docker Compose and k6.

## Why this exists

Public APIs need protection from abusive clients: password guessing, runaway scripts, scraping, or one heavy user slowing everyone else down. A rate limiter keeps each client within a quota. A limiter that keeps its counters in the application's memory breaks as soon as you run more than one server, because every server counts separately. This project keeps the counters in Redis so all instances share one view.

## Features

- **Three algorithms behind one interface** (`RateLimiter`), selected by a single configuration value
- **Atomic decisions:** each check is one Redis Lua script, so concurrent requests cannot slip past the limit and the Redis limiters need no locks in Java
- **Distributed:** state lives in Redis, shared by every app instance
- **Protects all endpoints** through a servlet filter, replying `429 Too Many Requests` with an `X-RateLimit-Remaining` header
- **Fails open:** if Redis is unreachable, requests are allowed and a warning is logged, so a limiter outage does not take the API down
- **One-command startup** with Docker Compose
- **Tested** with a 100-thread concurrency test, a boundary-burst comparison test, a token-bucket refill test and k6 load tests

## Architecture

```mermaid
flowchart LR
    C[Client] --> F[RateLimitFilter]
    F -->|tryAcquire| R[(Redis + Lua script)]
    F -->|allowed| A[Controllers]
    F -->|blocked| X[429 Too Many Requests]
```

For each request the filter builds a client key (the client IP, or the value of a configured header), asks the active `RateLimiter` for a decision, and either forwards the request to the controller or answers `429` immediately. The decision is made by a Lua script that Redis executes as a single indivisible step.

## Quick start

Requires Docker Desktop.

```bash
git clone https://github.com/Ayanajmeri924/distributed-rate-limiter.git
cd distributed-rate-limiter
docker compose up --build
```

Then, in another terminal (on Windows PowerShell use `curl.exe`):

```bash
curl -i http://localhost:8080/test
```

Repeat the request. The first responses return `200` with an `X-RateLimit-Remaining` header that counts down, and once the quota is used up you get `429` with `{"error":"Too many requests"}`. The quota resets according to the active algorithm.

Stop everything with `docker compose down`.

### Choosing the algorithm

Set `RATELIMITER_ALGORITHM` in `docker-compose.yml` to one of `fixed-window`, `sliding-window` or `token-bucket`, then restart:

```bash
docker compose up -d --build
```

### Running without Docker for the app

Requires Java 21 and a Redis on `localhost:6379`:

```bash
docker run -d --name redis -p 6379:6379 redis:7
./mvnw spring-boot:run          # on Windows: .\mvnw spring-boot:run
```

## Configuration

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `ratelimiter.algorithm` | `RATELIMITER_ALGORITHM` | `fixed-window` if unset | `fixed-window`, `sliding-window` or `token-bucket` |
| `ratelimiter.limit` | `RATELIMITER_LIMIT` | `5` | Requests allowed per window (token bucket: bucket capacity) |
| `ratelimiter.window-seconds` | `RATELIMITER_WINDOW_SECONDS` | `60` | Window length (token bucket refills `limit / window-seconds` tokens per second) |
| `ratelimiter.client-id-header` | `RATELIMITER_CLIENT_ID_HEADER` | empty (use client IP) | Header whose value identifies the client |
| `spring.data.redis.host` | `SPRING_DATA_REDIS_HOST` | `localhost` | Redis host |
| `spring.data.redis.port` | `SPRING_DATA_REDIS_PORT` | `6379` | Redis port |

## Algorithms

| Algorithm | How it works | Redis structure per client | Trade-off |
|---|---|---|---|
| **Fixed window** | `INCR` a counter, set `EXPIRE` when the window starts | 1 counter | Cheapest, but allows up to about 2x the limit around a window boundary |
| **Sliding window (log)** | Sorted set of request timestamps; drop entries older than the window, count the rest | 1 entry per allowed request | Exact, but uses more memory |
| **Token bucket** | Stores `tokens` and a last-refill timestamp; refills continuously on each request | 2 fields | Allows bursts up to the bucket capacity, then a steady average rate |

### The fixed-window boundary burst, measured

`BoundaryBurstTest` uses a limit of 5 requests per 2 seconds. It sends 1 request, waits 1.7 s, sends 4 more, waits 0.5 s, then sends 5 more.

| Algorithm | Allowed out of 10 |
|---|---|
| Fixed window | 10 |
| Sliding window | 6 |

The fixed window resets at the boundary and lets 9 requests through within half a second. The sliding window still remembers the earlier requests. It allows 6 because the very first request has aged out of the window by then.

## How it works

**Atomicity with Lua.** A fixed-window limiter written as separate `INCR` and `EXPIRE` calls can leave a key without an expiry if the app crashes between them, which blocks that client forever. Putting both steps into one Lua script makes Redis execute them as a single unit. All three algorithms follow this pattern, so there is no check-then-act race. Under a 100-thread test an unsynchronised in-memory version let 7 of 100 requests through a limit of 5, while the Redis implementation allows exactly 5.

**One clock.** The sliding-window and token-bucket scripts read the time from Redis (`TIME`) instead of from the app servers, so instances with slightly different clocks still agree. Each sliding-window entry gets a unique id so two requests in the same millisecond are both counted.

**Fail open.** If the limiter throws, for example because Redis is down, the filter lets the request through and logs a warning. Short Redis timeouts are configured so an outage costs a fraction of a second rather than seconds. The opposite choice, failing closed, can be safer for sensitive endpoints such as login.

**Client key.** By default the key is the client IP. If `ratelimiter.client-id-header` is set, that header identifies the client instead. The `/baseline` endpoint is excluded from limiting and exists only as a control for benchmarks.

## Testing

Tests that use Redis expect it on `localhost:6379`:

```bash
docker compose up -d redis
./mvnw test                                   # on Windows: .\mvnw test
./mvnw test -Dtest=BoundaryBurstTest          # a single test class
```

| Test | What it checks |
|---|---|
| `FixedWindowRateLimiterTest` | 100 threads against the in-memory limiter allow exactly 5 |
| `RedisFixedWindowRateLimiterTest` | 100 threads against the Redis limiter allow exactly 5 |
| `BoundaryBurstTest` | Fixed vs sliding behaviour at a window boundary |
| `TokenBucketTest` | Burst, then gradual refill |

## Benchmarks

**Setup.** k6, the app and Redis all ran on one Windows laptop (`[add your CPU and RAM here]`) under Docker Desktop. Limit 5 per 60 seconds, 1,000 simulated clients sent through the `X-Client-Id` header. Each run sent a 10-second warm-up at 100 req/s, then 20 seconds at the target rate to `/test` (limiter on), then 20 seconds at the same rate to `/baseline` (no limiter) as a control. The script is in `k6/script.js`.

**Sliding window at increasing load**

| Target rate | `/test` p95 | `/baseline` p95 | Request errors | Dropped by k6 |
|---|---|---|---|---|
| 300 req/s | 3.15 ms | 3.57 ms | 0% | 0 |
| 1,000 req/s | 2.38 ms | 2.05 ms | 0% | 0 |
| 2,000 req/s | 5.56 ms | 1.98 ms | 0% | 251 (about 0.6%) |

At 300 req/s the difference between the two endpoints was within noise. At 1,000 req/s the limiter added roughly 0.3 ms. Around 2,000 req/s latency began to degrade and k6 could no longer start every request on time.

**All three algorithms at 1,000 req/s**

| Algorithm | `/test` p95 | `/baseline` p95 | Allowed / blocked | Request errors |
|---|---|---|---|---|
| Sliding window | 2.38 ms | 2.05 ms | 3,999 / 16,002 | 0% |
| Fixed window | 3.61 ms | 2.03 ms | 4,018 / 15,979 | 0.03% (13 of about 41,000) |
| Token bucket | 3.36 ms | 1.95 ms | 5,631 / 14,369 | 0.02% (10 of about 41,000) |

**How to read these numbers**

- They show behaviour at the rates tested, not the maximum throughput. They are not a capacity claim.
- Everything shared one machine, so absolute numbers will differ on real servers.
- The sliding-window run happened on an already-warm app, while the other two were the first run after a fresh restart, so the latency differences between algorithms are within noise and should not be read as a ranking.
- With 1,000 clients and a limit of 5, most requests are blocked. A blocked request skips the insert step, so this is a lighter workload than one where most requests are allowed.
- The few request errors were connection timeouts (`dial: i/o timeout`) from the load generator's network path on Docker Desktop. The error lines shown were on `/baseline`, which never touches Redis.
- The allowed counts match expectations. Fixed and sliding window allow 5 per client per window, and the warm-up used about 1 of them. The token bucket allowed more because roughly 1.7 extra tokens per client refilled during the 20-second run.

## Limitations and future work

- The client-id header is only trustworthy if it is set by an upstream component. A client that can choose its own header value could rotate it to dodge the limit. A production setup should key on an authenticated user or API key.
- Limits are global (one setting for all endpoints). Per-endpoint or per-plan limits are not implemented yet.
- Redis is a single point of failure for enforcement. The filter fails open, so enforcement stops during an outage, but the API stays available.
- Each script touches a single key, so the design should shard across Redis Cluster, but this has not been tested.
- Possible next steps: Testcontainers so `mvnw test` starts its own Redis, packaging the limiter as a reusable Spring Boot starter, and metrics for allowed and blocked requests.

## Project structure

```
src/main/java/com/ayan/ratelimiter/
  RateLimiter.java                      interface
  RateLimitResult.java                  allowed / remaining
  FixedWindowRateLimiter.java           in-memory version (reference)
  RedisFixedWindowRateLimiter.java
  RedisSlidingWindowRateLimiter.java
  RedisTokenBucketRateLimiter.java
  RateLimitFilter.java                  applies the limiter to every request
  TestController.java                   /test, /hello, /baseline
src/main/resources/scripts/             fixed_window.lua, sliding_window.lua, token_bucket.lua
src/test/java/com/ayan/ratelimiter/     tests
k6/script.js                            load test
Dockerfile, docker-compose.yml
```

## Author

Built by Ayan Ajmeri. [GitHub](https://github.com/Ayanajmeri924)
