# Caching (`LynCache`)

`LynCache` ships with three zero-dependency stores sharing a single interface:

1. **`LynCache.MemoryStore`** — lock-free in-process `ConcurrentHashMap` with TTL expiration (default).
2. **`LynCache.FileStore`** — durable disk JSON cache files with TTL expiration.
3. **`LynCache.RedisStore`** — pure-Java TCP RESP2 Redis client (**zero Jedis or Lettuce JARs**).

## Basic Usage

```java
import dev.lyn.cache.LynCache;

// Store for 300 seconds
LynCache.put("stats:board", mapOf("total", 42), 300);

// Retrieve (returns null if missing or expired)
Object stats = LynCache.get("stats:board");

// Read-through cache (`remember`)
Object summary = LynCache.remember("dashboard:summary", 60, () -> {
    return computeExpensiveSummary();
});

// Atomic counter
long hits = LynCache.increment("rate:api:127.0.0.1", 1, 60);

// Evict or clear
LynCache.forget("stats:board");
LynCache.flush();
```

## Switching Stores

### File Store (Persistent Across Restarts)

```java
LynCache.use(new LynCache.FileStore(Paths.get(".lyn-cache/store")));
```

### Pure-Java TCP Redis Store (Zero Dependencies)

```java
LynCache.use(new LynCache.RedisStore(
    LynEnv.get("REDIS_HOST", "127.0.0.1"),
    LynEnv.getInt("REDIS_PORT", 6379),
    LynEnv.get("REDIS_PASSWORD", ""),
    "myapp:"
));
```

`RedisStore` speaks the Redis RESP2 protocol directly over `java.net.Socket` (`AUTH`, `GET`, `SET`, `SETEX`, `INCRBY`, `EXPIRE`, `DEL`) and supports arbitrary raw commands via `redis.command("PING")`.
