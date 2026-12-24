# 01: Gateway rate limiting & reactive Spring

**Code:** `services/api-gateway/src/main/resources/application.yml`,
`services/api-gateway/src/main/java/com/joyn/bms/gateway/ratelimit/RateLimitConfig.java`,
`services/api-gateway/build.gradle.kts`

## TL;DR
- Spring Cloud Gateway's built-in `RequestRateLimiter` filter does the rate limiting. It is
  switched on in YAML, not written in Java.
- Our only Java is a `KeyResolver`, which answers "whose bucket does this request count against?"
- The algorithm is a **token bucket** stored in **Redis** and updated by an **atomic Lua script**, so
  all gateway pods share one limit.
- `Mono` appears because the gateway runs on **WebFlux** (reactive, Netty). The `KeyResolver`
  interface returns `Mono<String>`, so there is no choice.

---

## 1. The three pieces

### a) Dependency: auto-configuration
```kotlin
implementation("org.springframework.boot:spring-boot-starter-data-redis-reactive")
```
When a reactive Redis client is on the classpath, the gateway's auto-configuration creates a
`RedisRateLimiter` bean. We never declare it. This is **Spring Boot auto-configuration**: beans
appear based on what is on the classpath (`@ConditionalOnClass`) and what you haven't defined yourself
(`@ConditionalOnMissingBean`).

### b) Route + filter (YAML)
```yaml
- id: booking-create
  order: 0                       # must beat the generic /api/bookings/** route: first match wins
  uri: ${BOOKING_SERVICE_URL:http://localhost:8082}
  predicates:
    - Path=/api/bookings
    - Method=POST
  filters:
    - name: RequestRateLimiter
      args:
        key-resolver: "#{@userKeyResolver}"
        redis-rate-limiter.replenishRate: 5
        redis-rate-limiter.burstCapacity: 10
        redis-rate-limiter.requestedTokens: 1
```
- **Route** = predicates (when does this route match?) + filters (what to do to the request and
  response) + uri (where to forward it).
- `#{@userKeyResolver}` is **SpEL** (Spring Expression Language). `@name` refers to a bean by name. A
  `@Bean` method's name becomes its bean name.
- Only hold creation is limited. Browsing is cheap; creating holds hits hot DB rows.

### c) The KeyResolver (Java)
```java
@Bean
KeyResolver userKeyResolver() {
    return exchange -> {
        String user = exchange.getRequest().getHeaders().getFirst("X-User-Id");
        if (user != null && !user.isBlank()) {
            return Mono.just("user:" + user);
        }
        var address = exchange.getRequest().getRemoteAddress();
        return Mono.just("ip:" + (address == null ? "unknown" : address.getAddress().getHostAddress()));
    };
}
```
The `exchange -> { ... }` syntax is a lambda: see [note 02](02-lambdas-and-functional-interfaces.md).

## 2. Request flow
```
client ──► Gateway (Netty)
            │ 1. match routes in order → booking-create (path + POST)
            │ 2. RequestRateLimiter:
            │      a. userKeyResolver → "user:42"
            │      b. RedisRateLimiter runs a Lua script on keys
            │         request_rate_limiter.{user:42}.tokens / .timestamp
            │      c. returns allowed? + tokens left
            │ 3a. denied  → 429 Too Many Requests (booking-service never sees it)
            │ 3b. allowed → proxy to booking-service
            ▼
         response headers: X-RateLimit-Remaining, X-RateLimit-Burst-Capacity,
                           X-RateLimit-Replenish-Rate, X-RateLimit-Requested-Tokens
```

## 3. Token bucket
The bucket holds at most `burstCapacity` (10) tokens and refills at `replenishRate` (5/s). Each
request costs `requestedTokens` (1).

| Time | Event | Tokens |
|---|---|---|
| t=0 | first request; the bucket starts full | 10 → 9 ✅ |
| t=0.1s | 9 more in a burst | 9 → 0 ✅ |
| t=0.1s | 11th request | 0 → **429** ❌ |
| t=0.3s | 0.2 s × 5/s refilled 1 token | 1 → 0 ✅ |
| long-run | sustained | max 5 req/s |

Humans can click a few times quickly; bots are held to 5/s.

**Lazy refill:** nothing in Redis adds tokens on a timer. On each request the script computes
```
filled  = min(capacity, last_tokens + (now - last_refreshed) * rate)
allowed = filled >= requested
```
then stores the new count and timestamp with a TTL (about 2 × the time to fill the bucket), so idle users' keys
disappear. This is the same idea as our lazy seat-hold expiry.

**Other algorithms (interview):**
- *Fixed window* (count per calendar second) is simple but allows 2× bursts at the window edges.
- *Sliding window log* is exact but memory-heavy.
- *Sliding window counter* is a good approximation.
- *Leaky bucket* produces a smooth output rate (a queue).

The token bucket allows controlled bursts and needs only 2 numbers per key.

## 4. Why Redis, why Lua
- **Shared state across pods.** With an in-memory counter, N gateway pods would each allow 5/s, so the real
  limit would be 5·N. Redis holds one bucket for everyone.
- **Atomicity.** "Read tokens → compute → write" is a read-modify-write sequence. Two pods doing it
  concurrently could both read "1 token" and both allow the request. Redis runs a Lua script atomically
  (single-threaded command execution, nothing interleaves). It is the same class of race as
  double-selling a seat, solved in Postgres by a conditional `UPDATE ... WHERE status='AVAILABLE'`.
- **Fail open.** If Redis errors, `RedisRateLimiter` logs it and **allows** the request. That is a
  conscious trade-off: a rate-limiter outage shouldn't stop sales, and seat correctness is guaranteed
  by Postgres anyway.

## 5. Known weak spots
- `X-User-Id` can be forged: a bot can rotate IDs to get fresh buckets. The fix is JWT auth, with the key taken from
  the token's subject (backlog).
- Behind a proxy or k8s ingress, `getRemoteAddress()` is the proxy's IP, so all anonymous users share one
  bucket. Use `X-Forwarded-For`, trusted only from your own proxy.

---

## 6. Reactive Spring: why `Mono`

### MVC vs WebFlux
| | Spring MVC (catalog, booking, payment) | Spring WebFlux (gateway) |
|---|---|---|
| Server | Tomcat (Servlet API) | Netty |
| Threads | one per request; **blocks** on I/O | a few event-loop threads (≈ CPU cores); **never block** |
| Return types | `Booking`, `String`, `ResponseEntity<T>` | `Mono<T>`, `Flux<T>` |
| Request object | `HttpServletRequest` | `ServerWebExchange` (request + response) |

A gateway mostly waits on the network. With one thread per request, 10k waiting connections need 10k
threads (about 1 MB of stack each, plus context switches). An event loop serves them with about 8 threads: while a
request waits for bytes, its thread works on other requests.

### Mono and Flux (Project Reactor)
- `Mono<T>`: 0 or 1 value, possibly later, or an error.
- `Flux<T>`: 0..N values (a stream).
- **Lazy:** a Mono is a *recipe*. Nothing runs until someone subscribes (the framework does it).

```java
String s = compute();                          // value now; the thread waits
CompletableFuture<String> f = supplyAsync(..); // value later; already running
Mono<String> m = Mono.fromCallable(..);        // value later; runs only when subscribed
```

`Mono.just(x)` wraps a value you already have (reading a header doesn't block). For slow work,
return the async call's Mono and chain on it:
```java
return redis.opsForValue().get("tier:" + user)   // Mono<String>, non-blocking
            .map(tier -> tier + ":" + user)       // transform the value when it arrives
            .defaultIfEmpty("free:" + user);      // Mono completed without a value
```
Common operators:
- `map`: sync transform.
- `flatMap`: transform into another Mono (an async step).
- `filter`, `switchIfEmpty`, `onErrorResume`, `zip` (combine).

**Golden rule:** never block an event-loop thread (`.block()`, JDBC, `Thread.sleep`). With about 8
threads, one blocking call stalls every request on that thread. This is why JPA and JDBC (blocking) don't
belong in WebFlux apps (R2DBC is the reactive alternative).

### Why the other services aren't reactive: virtual threads
Our MVC services set `spring.threads.virtual.enabled: true` (Java 21+). A virtual thread is a cheap,
JVM-managed thread. When it blocks on JDBC, the JVM parks it and frees the OS carrier thread. You get most
of WebFlux's concurrency with plain blocking code, readable stack traces, and JPA.

## 7. Other Java details in `RateLimitConfig`
- `@Configuration(proxyBeanMethods = false)`: skips the CGLIB proxy that makes inter-`@Bean`
  method calls return the singleton. We make no such calls, so startup is slightly cheaper. Boot's own
  auto-configs do this.
- Package-private class (no `public`): Spring can still instantiate it. It signals "not API, don't use from
  outside the package".
- `var`: local type inference (Java 10+). The type is still static (`InetSocketAddress`).
- `getHeaders().getFirst(..)`: HTTP headers can repeat; this takes the first value.

## 8. Try it
```bash
for i in $(seq 1 15); do curl -s -o /dev/null -w "%{http_code}\n" -X POST localhost:8080/api/bookings \
  -H 'X-User-Id: 42' -H 'Content-Type: application/json' -d '{}'; done
docker exec bms-redis-1 redis-cli keys '*rate*'
```
Expect about 10 non-429 codes (400s are fine, since the body is empty), then `429`s.

## Interview questions
1. How would you rate-limit across multiple gateway instances? *(shared store such as Redis, atomic update via Lua)*
2. Token bucket vs fixed window vs sliding window: trade-offs?
3. Should a rate limiter fail open or closed? When would you pick each? *(open: availability matters more and
   correctness is protected elsewhere; closed: security or abuse-critical endpoints like login)*
4. What's the difference between Spring MVC and WebFlux? When would you choose WebFlux?
5. `Mono` vs `CompletableFuture`? *(lazy vs eager, rich operators, backpressure in Flux)*
6. What happens if you call blocking JDBC inside a WebFlux handler?
7. Virtual threads vs reactive programming: which would you use for a new CRUD service, and why?
8. What does `proxyBeanMethods = false` do?
9. How does Spring Boot auto-configuration decide to create a bean?
