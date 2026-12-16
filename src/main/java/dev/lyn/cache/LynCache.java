package dev.lyn.cache;

import dev.lyn.compiler.FileCompiler;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** Zero-dependency Cache with MemoryStore, FileStore, and pure-Java TCP RESP2 RedisStore (Java 8+). */
public final class LynCache {
    public interface Store {
        Object get(String key);
        Object put(String key, Object value, Integer ttlSeconds);
        default Object remember(String key, Integer ttlSeconds, Supplier<Object> loader) {
            Object v = get(key);
            return v != null ? v : put(key, loader.get(), ttlSeconds);
        }
        long increment(String key, long by, Integer ttlSeconds);
        void forget(String key);
        void flush();
    }

    private static volatile Store STORE = new MemoryStore();

    private LynCache() {}

    public static Store store() { return STORE; }
    public static void use(Store custom) { STORE = custom; }
    public static void reset() { STORE = new MemoryStore(); }

    public static Object get(String key) { return STORE.get(key); }
    public static Object put(String key, Object val, Integer ttlSeconds) { return STORE.put(key, val, ttlSeconds); }
    public static Object remember(String key, Integer ttlSeconds, Supplier<Object> loader) { return STORE.remember(key, ttlSeconds, loader); }
    public static long increment(String key, long by, Integer ttlSeconds) { return STORE.increment(key, by, ttlSeconds); }
    public static void forget(String key) { STORE.forget(key); }
    public static void flush() { STORE.flush(); }

    public static final class MemoryStore implements Store {
        private static final class Entry {
            final Object val;
            final Long expMs;
            Entry(Object val, Long expMs) { this.val = val; this.expMs = expMs; }
        }
        private final Map<String, Entry> map = new ConcurrentHashMap<>();

        @Override
        public Object get(String key) {
            Entry e = map.get(key);
            if (e == null) return null;
            if (e.expMs != null && System.currentTimeMillis() > e.expMs) {
                map.remove(key);
                return null;
            }
            return e.val;
        }

        @Override
        public Object put(String key, Object val, Integer ttlSeconds) {
            Long exp = ttlSeconds != null ? System.currentTimeMillis() + ttlSeconds * 1000L : null;
            map.put(key, new Entry(val, exp));
            return val;
        }

        @Override
        public synchronized long increment(String key, long by, Integer ttlSeconds) {
            Object cur = get(key);
            long next = (cur instanceof Number ? ((Number) cur).longValue() : 0L) + by;
            put(key, next, ttlSeconds);
            return next;
        }

        @Override public void forget(String key) { map.remove(key); }
        @Override public void flush() { map.clear(); }
    }

    public static final class FileStore implements Store {
        private final Path dir;

        public FileStore(Path dir) {
            this.dir = dir;
            try { Java8.createPrivateDirectories(dir); } catch (IOException e) { throw new UncheckedIOException(e); }
        }

        private Path fileFor(String key) { return dir.resolve(FileCompiler.sha1Hex(key) + ".cache"); }

        @Override
        public Object get(String key) {
            Path p = fileFor(key);
            if (!Files.isRegularFile(p)) return null;
            try {
                Map<String, Object> m = LynJson.parseObject(Java8.readString(p));
                if (m.get("exp") instanceof Number && System.currentTimeMillis() > ((Number) m.get("exp")).longValue()) {
                    Files.deleteIfExists(p);
                    return null;
                }
                return m.get("val");
            } catch (Exception e) {
                return null;
            }
        }

        @Override
        public Object put(String key, Object val, Integer ttlSeconds) {
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("val", val);
            rec.put("exp", ttlSeconds != null ? System.currentTimeMillis() + ttlSeconds * 1000L : null);
            try {
                Java8.writePrivate(fileFor(key), LynJson.stringify(rec));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return val;
        }

        @Override
        public synchronized long increment(String key, long by, Integer ttlSeconds) {
            Object cur = get(key);
            long next = (cur instanceof Number ? ((Number) cur).longValue() : 0L) + by;
            put(key, next, ttlSeconds);
            return next;
        }

        @Override
        public void forget(String key) {
            try { Files.deleteIfExists(fileFor(key)); } catch (IOException ignored) {}
        }

        @Override
        public void flush() {
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(p -> p.toString().endsWith(".cache")).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                });
            } catch (IOException ignored) {}
        }
    }

    /** Pure-Java TCP RESP2 Redis client — zero Jedis/Lettuce dependencies! */
    public static final class RedisStore implements Store {
        private final String host, password, prefix;
        private final int port, timeoutMs;

        public RedisStore(String host, int port, String password, String prefix) {
            this.host = host;
            this.port = port;
            this.password = password;
            this.prefix = prefix == null ? "lyn:" : prefix;
            this.timeoutMs = 2000;
        }

        @Override
        public Object get(String key) {
            Object raw = command("GET", prefix + key);
            if (raw == null) return null;
            try { return LynJson.parse(String.valueOf(raw)); }
            catch (Exception e) { return raw; }
        }

        @Override
        public Object put(String key, Object val, Integer ttlSeconds) {
            String enc = LynJson.stringify(val);
            if (ttlSeconds != null && ttlSeconds > 0) command("SETEX", prefix + key, String.valueOf(ttlSeconds), enc);
            else command("SET", prefix + key, enc);
            return val;
        }

        @Override
        public long increment(String key, long by, Integer ttlSeconds) {
            String k = prefix + key;
            Object res = command("INCRBY", k, String.valueOf(by));
            if (ttlSeconds != null && ttlSeconds > 0) command("EXPIRE", k, String.valueOf(ttlSeconds));
            return res instanceof Number ? ((Number) res).longValue() : Long.parseLong(String.valueOf(res));
        }

        @Override public void forget(String key) { command("DEL", prefix + key); }
        @Override public void flush() {}

        public Object command(String... parts) {
            try (Socket sock = new Socket()) {
                sock.connect(new java.net.InetSocketAddress(host, port), timeoutMs);
                sock.setSoTimeout(timeoutMs);
                OutputStream out = sock.getOutputStream();
                BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
                if (password != null && !password.isEmpty()) {
                    sendResp(out, new String[] { "AUTH", password });
                    readResp(in);
                }
                sendResp(out, parts);
                return readResp(in);
            } catch (IOException e) {
                throw new RuntimeException("Redis command failed: " + e.getMessage(), e);
            }
        }

        private static void sendResp(OutputStream out, String[] args) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            buf.write(("*" + args.length + "\r\n").getBytes(StandardCharsets.UTF_8));
            for (String a : args) {
                byte[] b = a.getBytes(StandardCharsets.UTF_8);
                buf.write(("$" + b.length + "\r\n").getBytes(StandardCharsets.UTF_8));
                buf.write(b);
                buf.write("\r\n".getBytes(StandardCharsets.UTF_8));
            }
            out.write(buf.toByteArray());
            out.flush();
        }

        private static Object readResp(BufferedInputStream in) throws IOException {
            String line = readLine(in);
            if (line == null || line.isEmpty()) return null;
            char p = line.charAt(0);
            String body = line.substring(1);
            switch (p) {
                case '+': return body;
                case '-': throw new RuntimeException("Redis error: " + body);
                case ':': return Long.parseLong(body);
                case '$': {
                    int len = Integer.parseInt(body);
                    if (len < 0) return null;
                    byte[] data = Java8.readNBytes(in, len);
                    Java8.readNBytes(in, 2);
                    return new String(data, StandardCharsets.UTF_8);
                }
                case '*': {
                    int cnt = Integer.parseInt(body);
                    if (cnt < 0) return null;
                    List<Object> list = new ArrayList<>(cnt);
                    for (int i = 0; i < cnt; i++) list.add(readResp(in));
                    return list;
                }
                default: return body;
            }
        }

        private static String readLine(BufferedInputStream in) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\r') { in.read(); break; }
                out.write(b);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
