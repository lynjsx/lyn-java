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

`flush()` deletes your entries. What Lyn itself keeps in the store stays: the locks of scheduled tasks, rate limits, used service signatures, sign-outs and live events. In a `RedisStore` it deletes the keys that start with the store's prefix, and nothing when the prefix is empty, since the server may hold data of other programs.

Lyn Studio's **Overview → Cache** lists the entries (their keys, sizes and when they expire, not their values) and deletes one or all.

## Switching Stores

### File Store (Persistent Across Restarts)

```java
LynCache.use(new LynCache.FileStore(Paths.get(".lyn-cache/store")));
```

Processes on one machine can share the directory: counters are updated under a lock file, so no increment is lost. Files of expired entries are deleted about once a minute while the store is written to.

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

## Limits Shared by Several Nodes

With a store that other processes see (`FileStore`, `RedisStore`), Lyn also keeps `@RateLimit` counts, admin sign-in limits and the signatures of used service calls there, so limits and replay protection hold across all nodes. With `MemoryStore` each process counts for itself. If the shared store can't be reached, rate limits fall back to the process's own count, and signed service calls are refused.

`store.add(key, value, ttlSeconds)` stores a value only if the key is absent and returns whether it did. A store of your own takes part by returning `true` from `shared()`, and should make `add` and `increment` atomic. `forget(key, value)` (delete only while it holds this value) and `append(...)` (number a live event and store it) have a version that works with any store; override them if yours can do each in one step, as the built-in ones do. Leave the keys for which `LynCache.isFrameworkKey(key)` is true out of your `flush()`.
