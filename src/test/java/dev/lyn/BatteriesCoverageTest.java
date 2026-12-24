package dev.lyn;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.json.LynJson;
import dev.lyn.mail.LynMail;
import dev.lyn.queue.LynQueue;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.service.LynService;
import dev.lyn.storage.LynStorage;
import dev.lyn.util.Java8;

import javax.net.ssl.HandshakeCompletedListener;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thorough unit and loopback integration tests for Lyn Java batteries:
 * LynCache (including RedisStore RESP2), LynService, LynDb (including JDBC Conn),
 * LynAuth, LynStorage (including S3Disk HTTP), LynMail (including SmtpDriver TLS),
 * LynQueue, LynSchedule, LynEnv, LynJson, and Java8 utilities.
 */
public final class BatteriesCoverageTest {
    private static int assertions = 0;

    private BatteriesCoverageTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        testJava8();
        testJson();
        testEnv();
        testSchedule();
        testQueue();
        testCacheAndRedis();
        testService();
        testStorageAndS3();
        testMailAndSmtp();
        testAuth();
        testDbAndJdbc();
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("BatteriesCoverageTest failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void expectThrows(Class<? extends Throwable> exType, RunnableWithEx fn, String msg) {
        assertions++;
        try {
            fn.run();
        } catch (Throwable t) {
            if (exType.isInstance(t)) return;
            throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but got " + t.getClass().getName() + ": " + t.getMessage(), t);
        }
        throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but nothing was thrown");
    }

    private interface RunnableWithEx { void run() throws Exception; }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    private static void testJava8() throws Exception {
        eq(0, Java8.readNBytes(new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8)), 0).length, "readNBytes 0");
        eq("abc", new String(Java8.readNBytes(new ByteArrayInputStream("abcdef".getBytes(StandardCharsets.UTF_8)), 3), StandardCharsets.UTF_8), "readNBytes exact");
        eq("ab", new String(Java8.readNBytes(new ByteArrayInputStream("ab".getBytes(StandardCharsets.UTF_8)), 10), StandardCharsets.UTF_8), "readNBytes eof");

        eq("", Java8.repeat("x", 0), "repeat 0");
        eq("", Java8.repeat(null, 3), "repeat null");
        eq("", Java8.repeat("", 3), "repeat empty");
        eq("ababab", Java8.repeat("ab", 3), "repeat 3");

        eq(0, Java8.mapOf().size(), "mapOf 0");
        Map<String, Integer> m5 = Java8.mapOf("a", 1, "b", 2, "c", 3, "d", 4, "e", 5);
        eq(5, m5.size(), "mapOf 5");
        eq(5, m5.get("e"), "mapOf 5 get e");

        boolean j9 = Java8.isJava9OrHigher();
        ok(j9 == !System.getProperty("java.specification.version", "1.8").startsWith("1."), "isJava9OrHigher");
    }

    private static void testJson() {
        String quoted = LynJson.quote("a\\b\bc\fd\re\tf\u0001\"");
        ok(quoted.contains("\\\\"), "quote backslash");
        ok(quoted.contains("\\b"), "quote backspace");
        ok(quoted.contains("\\f"), "quote formfeed");
        ok(quoted.contains("\\r"), "quote cr");
        ok(quoted.contains("\\t"), "quote tab");
        ok(quoted.contains("\\u0001"), "quote ctrl");

        LynJson.ToJson custom = new LynJson.ToJson() {
            @Override public Object toJsonValue() { return Java8.mapOf("k", "v"); }
        };
        eq("{\"k\":\"v\"}", LynJson.stringify(custom), "ToJson stringify");
        eq("null", LynJson.stringify(Double.NaN), "NaN -> null");
        eq("null", LynJson.stringify(Double.POSITIVE_INFINITY), "Inf -> null");
        eq("[1,2,3]", LynJson.stringify(new int[] { 1, 2, 3 }), "int[] stringify");
        eq("[\"a\",\"b\"]", LynJson.stringify(new String[] { "a", "b" }), "String[] stringify");
        eq("\"hello\"", LynJson.stringify(new StringBuilder("hello")), "arbitrary Object stringify");

        // Parser escapes & scientific notation
        Object esc = LynJson.parse("\"\\\\\\/\\b\\f\\t\\x\"");
        eq("\\/\b\f\tx", esc, "parse escapes");
        eq(150.0, LynJson.parse("1.5e+2"), "parse e+");
        eq(0.002, LynJson.parse("2E-3"), "parse E-");
        eq(100.0, LynJson.parse("1e2"), "parse e");

        // Parser error paths
        expectThrows(IllegalArgumentException.class, () -> LynJson.parse("{\"a\":1 \"b\":2}"), "obj missing comma");
        expectThrows(IllegalArgumentException.class, () -> LynJson.parse("{\"a\":1"), "obj unclosed");
        expectThrows(IllegalArgumentException.class, () -> LynJson.parse("[1 2]"), "arr missing comma");
        expectThrows(IllegalArgumentException.class, () -> LynJson.parse("[1"), "arr unclosed");
        expectThrows(IllegalArgumentException.class, () -> LynJson.parse("\"unterminated"), "str unclosed");
    }

    private static void testEnv() throws Exception {
        Path tmp = Files.createTempFile("lyn-env-cov-", ".env");
        try {
            Java8.writeString(tmp, "SINGLE_Q='hello world'\nPLAIN_VAL=42 # comment\n");
            LynEnv.clear();
            Map<String, String> loaded = LynEnv.load(tmp);
            eq("hello world", loaded.get("SINGLE_Q"), "single quoted env");
            eq("hello world", LynEnv.require("SINGLE_Q"), "require present");
            expectThrows(IllegalStateException.class, () -> LynEnv.require("MISSING_LYN_ENV_KEY_XYZ"), "require missing");
        } finally {
            Files.deleteIfExists(tmp);
            LynEnv.clear();
        }
    }

    private static void testSchedule() {
        LynSchedule.reset();
        try {
            AtomicInteger hits = new AtomicInteger();
            LynSchedule.everyMinute("em", hits::incrementAndGet);
            LynSchedule.hourly("hr", 30, hits::incrementAndGet);
            LynSchedule.weekly("wk", 1, "09:15", hits::incrementAndGet);
            LynSchedule.cron("rng", "10-20 * * * *", hits::incrementAndGet);

            eq(4, LynSchedule.tasks().size(), "tasks count");
            ZonedDateTime mon915 = ZonedDateTime.of(2026, 3, 2, 9, 15, 0, 0, ZoneOffset.UTC); // Monday
            List<String> ran = LynSchedule.runDue(mon915);
            ok(ran.contains("em") && ran.contains("wk") && ran.contains("rng"), "weekly + range + everyMinute ran");
            ok(!ran.contains("hr"), "hourly(30) not due at :15");

            ZonedDateTime at30 = ZonedDateTime.of(2026, 3, 2, 10, 30, 0, 0, ZoneOffset.UTC);
            List<String> ran30 = LynSchedule.runDue(at30);
            ok(ran30.contains("hr"), "hourly(30) due at :30");
            ok(!ran30.contains("rng"), "range 10-20 not due at :30");

            List<String> nowRan = LynSchedule.runDue();
            ok(nowRan.contains("em"), "runDue() 0-arg ran everyMinute");
        } finally {
            LynSchedule.reset();
        }
    }

    private static void testQueue() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-q-cov-");
        try {
            LynQueue.useDir(tmp);
            ok(LynQueue.manager() != null, "manager non-null");

            AtomicInteger attemptsSeen = new AtomicInteger();
            LynQueue.define("flaky", (payload, ctx) -> {
                if (attemptsSeen.incrementAndGet() == 1) {
                    throw new RuntimeException("transient");
                }
                ctx.progress(50, "half");
                return "done";
            });
            LynQueue.define("okjob", 1, (payload, ctx) -> "ok");
            LynQueue.define("failjob", 1, (payload, ctx) -> { throw new RuntimeException("perm"); });

            String jFlaky = LynQueue.dispatch("flaky", Java8.<String, Object>mapOf("x", 1), 0);
            String jDelayed = LynQueue.dispatch("okjob", Java8.<String, Object>mapOf("y", 2), 3600);
            String jOk = LynQueue.dispatch("okjob", Collections.<String, Object>emptyMap());
            String jFail = LynQueue.dispatch("failjob", Collections.<String, Object>emptyMap());

            // workNext runs jFlaky -> fails first attempt -> re-queued with retry backoff
            Map<String, Object> r1 = LynQueue.workNext();
            eq(jFlaky, r1.get("id"), "workNext ran flaky");
            eq("queued", r1.get("status"), "flaky requeued for retry");
            ok(String.valueOf(r1.get("message")).contains("Retry 1/3"), "retry message");

            // workOnce runs jOk and jFail (jDelayed and jFlaky backoff are in the future)
            int count = LynQueue.workOnce();
            eq(2, count, "workOnce ran 2 jobs");

            // Set jDelayed status to running momentarily to cover 'running' branch in stats()
            LynQueue.manager().updateProgress(jDelayed, 10, "working", "running");
            Map<String, Object> st = LynQueue.stats();
            eq(1, st.get("queued"), "1 queued (flaky retry)");
            eq(1, st.get("running"), "1 running");
            eq(1, st.get("completed"), "1 completed");
            eq(1, st.get("failed"), "1 failed");
        } finally {
            LynQueue.reset();
            deleteTree(tmp);
        }
    }

    private static void testCacheAndRedis() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-cache-cov-");
        try {
            // MemoryStore + static delegates
            LynCache.reset();
            LynCache.MemoryStore mem = new LynCache.MemoryStore();
            LynCache.use(mem);
            ok(LynCache.store() == mem, "store() returns active store");
            LynCache.put("exp", "v", -1);
            eq(null, LynCache.get("exp"), "MemoryStore expired entry returns null");
            LynCache.put("k1", "v1", 60);
            LynCache.flush();
            eq(null, LynCache.get("k1"), "MemoryStore flush clears");

            // FileStore uncovered paths
            LynCache.FileStore fs = new LynCache.FileStore(tmp);
            fs.put("expired", "old", -1);
            eq(null, fs.get("expired"), "FileStore expired entry returns null");

            // Corrupt JSON cache file -> catch returns null
            fs.put("corrupt", "x", 60);
            Files.list(tmp).filter(p -> p.toString().endsWith(".cache")).forEach(p -> {
                try { Java8.writeString(p, "{not valid json"); } catch (IOException ignored) {}
            });
            eq(null, fs.get("corrupt"), "FileStore corrupt file returns null");

            // FileStore increment & forget
            eq(5L, fs.increment("cnt", 5, 60), "FileStore increment from 0");
            eq(8L, fs.increment("cnt", 3, 60), "FileStore increment to 8");
            fs.forget("cnt");
            eq(null, fs.get("cnt"), "FileStore forget");

            // FileStore put IOException -> UncheckedIOException (target file is a directory)
            String dirKey = "is-a-dir";
            Files.createDirectories(tmp.resolve(dev.lyn.compiler.FileCompiler.sha1Hex(dirKey) + ".cache"));
            expectThrows(UncheckedIOException.class, () -> fs.put(dirKey, "val", 60), "FileStore put to dir throws");

            // RedisStore over loopback mock TCP RESP2 server
            final Map<String, String> kv = new HashMap<>();
            final AtomicBoolean running = new AtomicBoolean(true);
            final AtomicReference<String> authSeen = new AtomicReference<>();
            final ServerSocket ss = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            int port = ss.getLocalPort();
            Thread serverThread = new Thread(() -> {
                while (running.get()) {
                    try (Socket s = ss.accept()) {
                        s.setSoTimeout(3000);
                        BufferedInputStream in = new BufferedInputStream(s.getInputStream());
                        OutputStream out = s.getOutputStream();
                        while (true) {
                            List<String> cmd = readRespCommand(in);
                            if (cmd == null || cmd.isEmpty()) break;
                            String op = cmd.get(0).toUpperCase(Locale.ROOT);
                            if ("AUTH".equals(op)) {
                                authSeen.set(cmd.size() > 1 ? cmd.get(1) : "");
                                out.write("+OK\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("SET".equals(op)) {
                                kv.put(cmd.get(1), cmd.get(2));
                                out.write("+OK\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("SETEX".equals(op)) {
                                kv.put(cmd.get(1), cmd.get(3));
                                out.write("+OK\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("GET".equals(op)) {
                                String v = kv.get(cmd.get(1));
                                if (v == null) {
                                    out.write("$-1\r\n".getBytes(StandardCharsets.UTF_8));
                                } else {
                                    byte[] vb = v.getBytes(StandardCharsets.UTF_8);
                                    out.write(("$" + vb.length + "\r\n").getBytes(StandardCharsets.UTF_8));
                                    out.write(vb);
                                    out.write("\r\n".getBytes(StandardCharsets.UTF_8));
                                }
                            } else if ("INCRBY".equals(op)) {
                                String cur = kv.get(cmd.get(1));
                                long next = (cur == null ? 0L : Long.parseLong(cur)) + Long.parseLong(cmd.get(2));
                                kv.put(cmd.get(1), String.valueOf(next));
                                out.write((":" + next + "\r\n").getBytes(StandardCharsets.UTF_8));
                            } else if ("EXPIRE".equals(op)) {
                                out.write(":1\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("DEL".equals(op)) {
                                kv.remove(cmd.get(1));
                                out.write(":1\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("SCAN".equals(op)) {
                                // SCAN 0 MATCH <prefix>* COUNT n: everything on the first page
                                StringBuilder page = new StringBuilder();
                                int found = 0;
                                String prefix = cmd.get(3).substring(0, cmd.get(3).length() - 1);
                                for (String k : kv.keySet()) {
                                    if (!k.startsWith(prefix)) continue;
                                    found++;
                                    page.append("$").append(k.length()).append("\r\n").append(k).append("\r\n");
                                }
                                out.write(("*2\r\n$1\r\n0\r\n*" + found + "\r\n" + page).getBytes(StandardCharsets.UTF_8));
                            } else if ("STRLEN".equals(op)) {
                                String v = kv.get(cmd.get(1));
                                out.write((":" + (v == null ? 0 : v.length()) + "\r\n").getBytes(StandardCharsets.UTF_8));
                            } else if ("TTL".equals(op)) {
                                out.write((":" + (cmd.get(1).endsWith("hits") ? 60 : -1) + "\r\n").getBytes(StandardCharsets.UTF_8));
                            } else if ("RAWBULK".equals(op)) {
                                kv.put("lyn:raw", "not-json{");
                                out.write("+OK\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("ARR".equals(op)) {
                                out.write("*2\r\n$1\r\na\r\n$1\r\nb\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("NULLARR".equals(op)) {
                                out.write("*-1\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("ERRCMD".equals(op)) {
                                out.write("-ERR bad cmd\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("WEIRD".equals(op)) {
                                out.write("~fallback\r\n".getBytes(StandardCharsets.UTF_8));
                            } else if ("CLOSE".equals(op)) {
                                break;
                            }
                            out.flush();
                        }
                    } catch (IOException ignored) {}
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();
            try {
                LynCache.RedisStore redis = new LynCache.RedisStore("127.0.0.1", port, "s3cr3t", null);
                redis.put("k", Java8.mapOf("n", 7), 30);
                eq("s3cr3t", authSeen.get(), "Redis AUTH sent");
                @SuppressWarnings("unchecked")
                Map<String, Object> got = (Map<String, Object>) redis.get("k");
                eq(7L, ((Number) got.get("n")).longValue(), "Redis SETEX + GET json");

                redis.put("k2", "plain", null);
                eq("plain", redis.get("k2"), "Redis SET without TTL + GET");

                eq(null, redis.get("missing"), "Redis GET null bulk");

                redis.command("RAWBULK");
                eq("not-json{", redis.get("raw"), "Redis GET non-JSON fallback");

                eq(3L, redis.increment("hits", 3, 60), "Redis INCRBY + EXPIRE");
                eq(5L, redis.increment("hits", 2, null), "Redis INCRBY no TTL");

                redis.forget("k2");
                eq(null, redis.get("k2"), "Redis DEL");

                List<LynCache.Listed> listed = redis.entries(10);
                eq(3, listed.size(), "Redis entries: raw, hits and k");
                eq("hits", listed.get(0).key, "Redis entries without the prefix, by name");
                ok(listed.get(0).expiresAt > System.currentTimeMillis() / 1000L, "Redis TTL as a Unix time");
                eq(null, listed.get(1).expiresAt, "Redis entry without an expiry");
                redis.command("SET", "other:app", "1");
                redis.flush();
                eq(0, redis.entries(10).size(), "Redis flush removes this store's keys");
                eq("1", redis.command("GET", "other:app"), "Redis flush leaves other applications' keys");

                // Extra RESP2 types: array, null array, error, default prefix, EOF
                Object arr = redis.command("ARR");
                eq(Java8.listOf("a", "b"), arr, "Redis RESP2 array");
                eq(null, redis.command("NULLARR"), "Redis RESP2 null array");
                eq("fallback", redis.command("WEIRD"), "Redis RESP2 default prefix");
                eq(null, redis.command("CLOSE"), "Redis RESP2 empty/EOF");
                expectThrows(RuntimeException.class, () -> redis.command("ERRCMD"), "Redis RESP2 error");

                // RedisStore without password & custom prefix
                LynCache.RedisStore redisNoAuth = new LynCache.RedisStore("127.0.0.1", port, "", "custom:");
                redisNoAuth.put("x", 123, 0);
                eq(123L, ((Number) redisNoAuth.get("x")).longValue(), "Redis custom prefix no auth");
            } finally {
                running.set(false);
                ss.close();
                serverThread.join(2000);
            }

            // Closed port IOException -> RuntimeException
            LynCache.RedisStore badRedis = new LynCache.RedisStore("127.0.0.1", port, null, "lyn:");
            expectThrows(RuntimeException.class, () -> badRedis.get("a"), "Redis connection refused");
        } finally {
            LynCache.reset();
            deleteTree(tmp);
        }
    }

    private static List<String> readRespCommand(BufferedInputStream in) throws IOException {
        String first = readCrlfLine(in);
        if (first == null || first.isEmpty() || first.charAt(0) != '*') return null;
        int n = Integer.parseInt(first.substring(1));
        List<String> parts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            String lenLine = readCrlfLine(in);
            if (lenLine == null || !lenLine.startsWith("$")) return null;
            int len = Integer.parseInt(lenLine.substring(1));
            byte[] data = Java8.readNBytes(in, len);
            Java8.readNBytes(in, 2);
            parts.add(new String(data, StandardCharsets.UTF_8));
        }
        return parts;
    }

    private static String readCrlfLine(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int b;
        boolean saw = false;
        while ((b = in.read()) != -1) {
            saw = true;
            if (b == '\r') { in.read(); break; }
            out.write(b);
        }
        if (!saw) return null;
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void testService() throws Exception {
        LynService.reset();
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final AtomicReference<String> lastSig = new AtomicReference<>();
        final AtomicReference<String> lastSigV2 = new AtomicReference<>();
        final AtomicReference<String> lastTs = new AtomicReference<>();
        srv.createContext("/_lyn/rpc", (HttpExchange ex) -> {
            byte[] reqBytes = Java8.readAllBytes(ex.getRequestBody());
            String reqStr = new String(reqBytes, StandardCharsets.UTF_8);
            lastSig.set(ex.getRequestHeaders().getFirst("X-Lyn-Service-Sig"));
            lastSigV2.set(ex.getRequestHeaders().getFirst("X-Lyn-Service-Sig-V2"));
            lastTs.set(ex.getRequestHeaders().getFirst("X-Lyn-Service-Ts"));
            Map<String, Object> body = LynJson.parseObject(reqStr);
            String fn = String.valueOf(body.get("fn"));
            byte[] resp;
            int status = 200;
            if ("echo".equals(fn)) {
                resp = LynJson.stringify(Java8.mapOf("ok", true, "result", body.get("args"))).getBytes(StandardCharsets.UTF_8);
            } else if ("failMsg".equals(fn)) {
                resp = LynJson.stringify(Java8.mapOf("ok", false, "error", "denied by peer")).getBytes(StandardCharsets.UTF_8);
            } else {
                status = 500;
                resp = "{}".getBytes(StandardCharsets.UTF_8);
            }
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(status, resp.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(resp); }
        });
        srv.start();
        int port = srv.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;
        try {
            LynService.register("billing", baseUrl + "/", "mesh-secret-0123456789abcdef0123456789");
            LynService.registerService("nosecret", baseUrl);
            Map<String, String> all = LynService.services();
            eq(baseUrl, all.get("billing"), "services() strips trailing slash");
            eq(baseUrl, all.get("nosecret"), "registerService registered");

            @SuppressWarnings("unchecked")
            List<Object> resList = (List<Object>) LynService.call("billing", "echo", Java8.<Object>listOf("hello", 9));
            eq("hello", resList.get(0), "service RPC arg 0");
            eq(9L, ((Number) resList.get(1)).longValue(), "service RPC arg 1");
            ok(lastSig.get() != null && lastSigV2.get() != null && lastTs.get() != null, "signed headers sent");

            Object res2 = LynService.call("nosecret", "echo", null);
            eq(Collections.emptyList(), res2, "service RPC with null args & no secret");

            expectThrows(RuntimeException.class, () -> LynService.call("billing", "failMsg", null), "ok=false throws");
            expectThrows(RuntimeException.class, () -> LynService.call("billing", "boom500", null), "HTTP 500 throws");
            expectThrows(IllegalArgumentException.class, () -> LynService.call("unknown", "echo", null), "unknown service throws");
        } finally {
            srv.stop(0);
        }

        // Connection error after server stopped -> catch Exception -> RuntimeException
        expectThrows(RuntimeException.class, () -> LynService.call("billing", "echo", null), "connection refused throws");
        LynService.reset();
    }

    private static void testStorageAndS3() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-store-cov-");
        try {
            LynStorage.reset();
            expectThrows(IllegalStateException.class, () -> LynStorage.disk("missing"), "missing disk throws");

            LynStorage.LocalDisk local = new LynStorage.LocalDisk(tmp, "/files/");
            LynStorage.register("local", local);
            ok(LynStorage.disk("local") == local, "registered disk lookup");

            local.put("a/one.txt", "1");
            local.put("a/two.txt", "2");
            eq(Java8.listOf("a/one.txt", "a/two.txt"), local.list("a"), "LocalDisk list prefix");
            eq(Java8.listOf("a/one.txt", "a/two.txt"), local.list(null), "LocalDisk list null prefix");
            eq(Collections.emptyList(), local.list("nonexistent"), "LocalDisk list non-dir");
            ok(local.delete("a/one.txt"), "LocalDisk delete existing");
            ok(!local.delete("a/one.txt"), "LocalDisk delete missing");

            // LocalDisk put to existing directory -> UncheckedIOException
            Files.createDirectories(tmp.resolve("adir"));
            expectThrows(UncheckedIOException.class, () -> local.put("adir", "x"), "LocalDisk put to dir throws");

            // LocalDisk symlink outside root -> IllegalArgumentException
            Path outside = Files.createTempFile("lyn-out-", ".txt");
            try {
                Path linkDir = tmp.resolve("extlink");
                Files.createSymbolicLink(linkDir, outside.getParent());
                expectThrows(IllegalArgumentException.class, () -> local.put("extlink/evil.txt", "x"), "symlink parent escape blocked");
            } finally {
                Files.deleteIfExists(outside);
            }

            // S3Disk over loopback HttpServer
            final Map<String, byte[]> bucket = new HashMap<>();
            HttpServer s3Srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s3Srv.createContext("/", (HttpExchange ex) -> {
                String method = ex.getRequestMethod();
                String key = ex.getRequestURI().getPath();
                if (key.contains("fail500")) {
                    ex.sendResponseHeaders(500, -1);
                    ex.close();
                    return;
                }
                if ("PUT".equals(method)) {
                    byte[] body = Java8.readAllBytes(ex.getRequestBody());
                    bucket.put(key, body);
                    ex.sendResponseHeaders(200, -1);
                } else if ("GET".equals(method)) {
                    byte[] data = bucket.get(key);
                    if (data == null) {
                        ex.sendResponseHeaders(404, -1);
                    } else {
                        ex.sendResponseHeaders(200, data.length);
                        try (OutputStream os = ex.getResponseBody()) { os.write(data); }
                    }
                } else if ("DELETE".equals(method)) {
                    byte[] prev = bucket.remove(key);
                    ex.sendResponseHeaders(prev != null ? 204 : 404, -1);
                }
                ex.close();
            });
            s3Srv.start();
            int s3Port = s3Srv.getAddress().getPort();
            LynStorage.S3Disk s3 = new LynStorage.S3Disk("mybucket", "us-east-1", "http://127.0.0.1:" + s3Port, "AKIA", "SECRET");
            try {
                ok(s3.signedUrl("dir/a.txt", "GET", 60).contains("X-Amz-Signature="), "S3 3-arg signedUrl");
                eq("dir/a.txt", s3.put("dir/a.txt", "hello-s3"), "S3 put");
                ok(s3.exists("dir/a.txt"), "S3 exists true");
                eq("hello-s3", new String(s3.get("dir/a.txt"), StandardCharsets.UTF_8), "S3 get");
                ok(!s3.exists("dir/nope.txt"), "S3 exists false (404)");
                eq(null, s3.get("dir/nope.txt"), "S3 get 404 -> null");
                ok(s3.delete("dir/a.txt"), "S3 delete 204");
                ok(s3.delete("dir/a.txt"), "S3 delete 404 -> true");
                ok(!s3.delete("fail500"), "S3 delete 500 -> false");
                expectThrows(RuntimeException.class, () -> s3.put("fail500", "x"), "S3 put 500 throws");
                expectThrows(RuntimeException.class, () -> s3.get("fail500"), "S3 get 500 throws");
            } finally {
                s3Srv.stop(0);
            }
            // Stopped server -> IOException branches
            expectThrows(RuntimeException.class, () -> s3.put("k", "v"), "S3 put IO fail");
            expectThrows(RuntimeException.class, () -> s3.get("k"), "S3 get IO fail");
            ok(!s3.delete("k"), "S3 delete IO fail -> false");
        } finally {
            LynStorage.reset();
            deleteTree(tmp);
        }
    }

    private static void testMailAndSmtp() throws Exception {
        LynMail.reset();
        try {
            LynMail.ArrayDriver arr = new LynMail.ArrayDriver();
            LynMail.use(arr);
            ok(LynMail.driver() == arr, "driver() getter");
            LynMail.deliver("u@example.com", "Hi", "<p>hi</p>", null);
            eq(1, arr.sent().size(), "sent 1");
            arr.clear();
            eq(0, arr.sent().size(), "ArrayDriver clear");

            // No-arg LogDriver constructor
            PrintStream origOut = System.out;
            ByteArrayOutputStream cap = new ByteArrayOutputStream();
            try {
                System.setOut(new PrintStream(cap, true, "UTF-8"));
                LynMail.LogDriver logDrv = new LynMail.LogDriver();
                logDrv.deliver(new LynMail.Message("a@b.com", "c@d.com", "Sub", null, "body"));
            } finally {
                System.setOut(origOut);
            }
            ok(cap.toString("UTF-8").contains("[LynMail] To: a@b.com"), "default LogDriver wrote to System.out");

            // Mock SSLSocketFactory that wraps a plain socket with a pass-through SSLSocket
            SSLSocketFactory passthroughSsl = new SSLSocketFactory() {
                @Override public String[] getDefaultCipherSuites() { return new String[0]; }
                @Override public String[] getSupportedCipherSuites() { return new String[0]; }
                @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) {
                    return new PassThroughSslSocket(s);
                }
                @Override public Socket createSocket(String host, int port) { throw new UnsupportedOperationException(); }
                @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) { throw new UnsupportedOperationException(); }
                @Override public Socket createSocket(InetAddress host, int port) { throw new UnsupportedOperationException(); }
                @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) { throw new UnsupportedOperationException(); }
            };

            // 1) STARTTLS + AUTH PLAIN
            runMockSmtp("starttls", (port) -> {
                LynMail.SmtpDriver smtp = new LynMail.SmtpDriver("127.0.0.1", port, "lyn.test")
                    .startTls()
                    .auth("user", "pass")
                    .sslSocketFactory(passthroughSsl);
                smtp.deliver(new LynMail.Message("to@example.com", "from@example.com", "Hello", null, "Plain body"));
            });

            // 2) IMPLICIT TLS
            runMockSmtp("implicit", (port) -> {
                LynMail.SmtpDriver smtp = new LynMail.SmtpDriver("127.0.0.1", port, "lyn.test")
                    .implicitTls()
                    .sslSocketFactory(passthroughSsl);
                smtp.deliver(new LynMail.Message("to@example.com", "from@example.com", "Hello", "<p>Hi</p>", null));
            });

            // 3) Refusing plaintext AUTH to non-loopback host (0.0.0.0 connects locally, isLoopbackHost == false)
            runMockSmtp("plain-no-tls", (port) -> {
                LynMail.SmtpDriver smtp = new LynMail.SmtpDriver("0.0.0.0", port, "lyn.test")
                    .auth("user", "pass");
                expectThrows(RuntimeException.class,
                    () -> smtp.deliver(new LynMail.Message("to@example.com", "from@example.com", "Hi", null, "x")),
                    "refuse plaintext AUTH to non-loopback");
            });

            // The server has the message once it answered 250 to it: what goes wrong at the goodbye is no error, or the queue would send it again
            for (String goodbye : new String[] { "eof-quit", "error-quit" }) runMockSmtp(goodbye, (port) -> {
                List<LynMail.Message> failed = new ArrayList<>();
                try {
                    new LynMail.SmtpDriver("127.0.0.1", port, "lyn.test").deliver(new LynMail.Message("to@example.com", "from@example.com", "Hi", null, "x"));
                } catch (RuntimeException e) { failed.add(null); }
                eq(0, failed.size(), goodbye + ": delivered");
            });

            // 4) EOF during EHLO (cmdLines line 152)
            runMockSmtp("eof-ehlo", (port) -> {
                LynMail.SmtpDriver smtp = new LynMail.SmtpDriver("127.0.0.1", port, "lyn.test");
                expectThrows(RuntimeException.class,
                    () -> smtp.deliver(new LynMail.Message("to@example.com", "from@example.com", "Hi", null, "x")),
                    "SMTP EOF on EHLO");
            });

            // 5) EOF immediately on connect (expect line 190)
            runMockSmtp("eof-banner", (port) -> {
                LynMail.SmtpDriver smtp = new LynMail.SmtpDriver("127.0.0.1", port, "lyn.test");
                expectThrows(RuntimeException.class,
                    () -> smtp.deliver(new LynMail.Message("to@example.com", "from@example.com", "Hi", null, "x")),
                    "SMTP EOF on banner");
            });
        } finally {
            LynMail.reset();
        }
    }

    private interface IntConsumerEx { void accept(int port) throws Exception; }

    private static void runMockSmtp(String mode, IntConsumerEx clientAction) throws Exception {
        final ServerSocket ss = new ServerSocket(0);
        int port = ss.getLocalPort();
        Thread t = new Thread(() -> {
            try (Socket s = ss.accept()) {
                s.setSoTimeout(3000);
                if ("eof-banner".equals(mode)) return;
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = s.getOutputStream();
                writeSmtp(out, "220 mock.smtp Ready\r\n");
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("EHLO")) {
                        if ("eof-ehlo".equals(mode)) return;
                        if ("starttls".equals(mode)) {
                            writeSmtp(out, "250-mock.smtp\r\n250 STARTTLS\r\n");
                        } else {
                            writeSmtp(out, "250 mock.smtp\r\n");
                        }
                    } else if (line.equals("STARTTLS")) {
                        writeSmtp(out, "220 Go ahead\r\n");
                    } else if (line.startsWith("AUTH ")) {
                        writeSmtp(out, "235 Auth OK\r\n");
                    } else if (line.startsWith("MAIL FROM:") || line.startsWith("RCPT TO:")) {
                        writeSmtp(out, "250 OK\r\n");
                    } else if (line.equals("DATA")) {
                        writeSmtp(out, "354 End with .\r\n");
                        while ((line = in.readLine()) != null) {
                            if (".".equals(line)) break;
                        }
                        writeSmtp(out, "250 Queued\r\n");
                    } else if (line.equals("QUIT")) {
                        if ("eof-quit".equals(mode)) return;
                        writeSmtp(out, "error-quit".equals(mode) ? "421 Too late\r\n" : "221 Bye\r\n");
                        break;
                    }
                }
            } catch (IOException ignored) {}
        });
        t.setDaemon(true);
        t.start();
        try {
            clientAction.accept(port);
        } finally {
            ss.close();
            t.join(2000);
        }
    }

    private static void writeSmtp(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static final class PassThroughSslSocket extends SSLSocket {
        private final Socket delegate;
        private SSLParameters params = new SSLParameters();

        PassThroughSslSocket(Socket delegate) { this.delegate = delegate; }
        @Override public InputStream getInputStream() throws IOException { return delegate.getInputStream(); }
        @Override public OutputStream getOutputStream() throws IOException { return delegate.getOutputStream(); }
        @Override public synchronized void close() throws IOException { delegate.close(); }
        @Override public SSLParameters getSSLParameters() { return params; }
        @Override public void setSSLParameters(SSLParameters p) { this.params = p; }
        @Override public void startHandshake() {}
        @Override public String[] getSupportedCipherSuites() { return new String[0]; }
        @Override public String[] getEnabledCipherSuites() { return new String[0]; }
        @Override public void setEnabledCipherSuites(String[] suites) {}
        @Override public String[] getSupportedProtocols() { return new String[0]; }
        @Override public String[] getEnabledProtocols() { return new String[0]; }
        @Override public void setEnabledProtocols(String[] protocols) {}
        @Override public SSLSession getSession() { return null; }
        @Override public void addHandshakeCompletedListener(HandshakeCompletedListener l) {}
        @Override public void removeHandshakeCompletedListener(HandshakeCompletedListener l) {}
        @Override public void setUseClientMode(boolean mode) {}
        @Override public boolean getUseClientMode() { return true; }
        @Override public void setNeedClientAuth(boolean need) {}
        @Override public boolean getNeedClientAuth() { return false; }
        @Override public void setWantClientAuth(boolean want) {}
        @Override public boolean getWantClientAuth() { return false; }
        @Override public void setEnableSessionCreation(boolean flag) {}
        @Override public boolean getEnableSessionCreation() { return true; }
    }

    private static void testAuth() {
        String prevSecret = null;
        try {
            LynAuth.reset();
            LynAuth.setSecret("auth-coverage-secret-0123456789abcdef0123456789");

            LynAuth.PkcePair pkce = LynAuth.pkcePair();
            ok(pkce.verifier() != null && pkce.verifier().length() >= 32, "pkce verifier()");

            // configure, resolvers, table config
            Map<String, Object> resolvedUser = Java8.<String, Object>mapOf("id", 9, "email", "r@x.com", "password", "hide", "password_hash", "hide2");
            LynAuth.configure("accounts", "uid", "pw_hash", "/signin",
                () -> resolvedUser,
                () -> Java8.<Map<String, Object>>listOf(resolvedUser));
            eq("accounts", LynAuth.tableName(), "configure tableName");
            eq("uid", LynAuth.idColumn(), "configure idColumn");
            eq("pw_hash", LynAuth.passwordColumn(), "configure passwordColumn");
            eq("/signin", LynAuth.loginRedirect(), "configure loginRedirect");
            eq(resolvedUser, LynAuth.user(), "user() from resolver");
            ok(LynAuth.check() && !LynAuth.guest(), "check/guest with resolver user");

            List<Map<String, Object>> accts = LynAuth.impersonatableAccounts(10);
            eq(1, accts.size(), "impersonatableAccounts from accountsResolver");
            ok(!accts.get(0).containsKey("password") && !accts.get(0).containsKey("password_hash"), "stripPassword removed sensitive cols");

            LynAuth.setCurrentUserResolver(null);
            LynAuth.setAccountsResolver(null);
            LynAuth.setTableConfig("users", "id", "password");
            ok(!LynAuth.check() && LynAuth.guest(), "guest when no user");

            // login / logout / withUser (nested)
            Map<String, Object> u1 = Java8.<String, Object>mapOf("id", 1, "role", "admin");
            Map<String, Object> u2 = Java8.<String, Object>mapOf("id", 2, "role", "guest");
            LynAuth.login(u1);
            eq(u1, LynAuth.user(), "login sets override");

            String nestedRes = LynAuth.withUser(u2, () -> {
                eq(u2, LynAuth.user(), "withUser nested override");
                return "ok";
            });
            eq("ok", nestedRes, "withUser returned value");
            eq(u1, LynAuth.user(), "withUser restored previous override");

            LynAuth.logout();
            eq(null, LynAuth.user(), "logout clears override");
            LynAuth.withUser(u1, () -> {
                eq(u1, LynAuth.user(), "withUser from no-override");
                return null;
            });
            eq(null, LynAuth.user(), "withUser cleared when no prior override");

            // Gates & authorize
            LynAuth.defineGate("edit-post", u -> u instanceof Map && "admin".equals(((Map<?, ?>) u).get("role")));
            ok(LynAuth.hasGate("edit-post"), "hasGate true");
            ok(!LynAuth.hasGate("nope"), "hasGate false");
            expectThrows(LynErrors.HttpError.class, () -> LynAuth.authorize("edit-post"), "authorize 401 when guest");

            LynAuth.login(u1);
            ok(LynAuth.can("edit-post"), "can 1-arg true");
            LynAuth.authorize("edit-post"); // passes
            LynAuth.authorize(""); // null/blank ability passes when logged in

            LynAuth.login(u2);
            ok(!LynAuth.can("edit-post"), "can 1-arg false");
            expectThrows(LynErrors.HttpError.class, () -> LynAuth.authorize("edit-post"), "authorize 403 when forbidden");
            LynAuth.logout();

            // Password hashing & edge cases
            String defaultHash = LynAuth.hashPassword("pw-test-1");
            ok(LynAuth.verifyPassword("pw-test-1", defaultHash), "default hashPassword verifies");
            ok(!LynAuth.needsRehash(defaultHash), "default hashPassword needsRehash=false");
            ok(LynAuth.needsRehash("pbkdf2$badnum$aa$bb"), "needsRehash bad iterations -> true");
            ok(!LynAuth.verifyPassword("pw", "pbkdf2$badnum$aa$bb"), "verifyPassword bad iterations -> false");

            // decodeSession with valid HMAC over invalid JSON -> catch returns null
            String badB64 = Base64.getUrlEncoder().withoutPadding().encodeToString("{bad-json".getBytes(StandardCharsets.UTF_8));
            String sig = LynAuth.hmacHex(badB64, LynAuth.secret());
            eq(null, LynAuth.decodeSession(badB64 + "." + sig), "decodeSession invalid JSON returns null");

            LynAuth.clearCache();
        } finally {
            LynAuth.reset();
            LynAuth.setSecret(prevSecret);
        }
    }

    private static void testDbAndJdbc() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-db-cov-");
        try {
            LynDb.reset();
            expectThrows(IllegalStateException.class, () -> LynDb.connection("missing_conn"), "missing connection throws");

            // 1-arg register + WAL mode + Query select/offset/empty IN + Model.all
            Path dbFile = tmp.resolve("wal.db");
            LynDb.register(() -> new LynDb.Conn(dbFile.toString(), true, null));
            LynDb.connection().execute("CREATE TABLE items (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, score INT);");
            LynDb.Model model = new LynDb.Model("items", "items").fillable("name", "score");
            model.create(Java8.<String, Object>mapOf("name", "a", "score", 10));
            model.create(Java8.<String, Object>mapOf("name", "b", "score", 20));
            eq(2, model.all().size(), "Model.all()");

            List<Map<String, Object>> sel = LynDb.table("items", "default")
                .select("name")
                .orderBy("score", "ASC")
                .limit(1)
                .offset(1)
                .get();
            eq(1, sel.size(), "select + offset");
            eq("b", sel.get(0).get("name"), "offset skipped first row");

            List<Map<String, Object>> emptyIn = LynDb.table("items").where("name", "IN", Collections.emptyList()).get();
            eq(0, emptyIn.size(), "where IN empty list returns 0 rows");

            // A database that can't be read isn't one without the table
            LynDb.Conn badPathConn = new LynDb.Conn(tmp.toString(), false, null);
            expectThrows(RuntimeException.class, () -> badPathConn.hasTable("items"), "hasTable on a path that is a directory");
            expectThrows(RuntimeException.class, () -> badPathConn.columns("items"), "and columns");

            // Pure Java 8 Proxy JDBC Connection to cover all JDBC paths in LynDb.Conn + LynDb.connectJdbc + Query.insert
            final AtomicBoolean failExecute = new AtomicBoolean(false);
            final AtomicBoolean failQuery = new AtomicBoolean(false);
            final AtomicBoolean failMeta = new AtomicBoolean(false);
            final AtomicBoolean failCols = new AtomicBoolean(false);
            final AtomicBoolean failInsert = new AtomicBoolean(false);
            final AtomicBoolean returnGenKey = new AtomicBoolean(true);

            ResultSetMetaData rsmd = (ResultSetMetaData) Proxy.newProxyInstance(
                BatteriesCoverageTest.class.getClassLoader(),
                new Class<?>[] { ResultSetMetaData.class },
                (p, m, a) -> {
                    if ("getColumnCount".equals(m.getName())) return 2;
                    if ("getColumnLabel".equals(m.getName())) return ((Integer) a[0]) == 1 ? "id" : "name";
                    return null;
                });

            DatabaseMetaData dbmd = (DatabaseMetaData) Proxy.newProxyInstance(
                BatteriesCoverageTest.class.getClassLoader(),
                new Class<?>[] { DatabaseMetaData.class },
                (p, m, a) -> {
                    if ("getTables".equals(m.getName())) {
                        if (failMeta.get()) throw new SQLException("meta fail");
                        return mockResultSet(Java8.listOf(Java8.<String, Object>mapOf("TABLE_NAME", "users")), null);
                    }
                    if ("getColumns".equals(m.getName())) {
                        if (failCols.get()) throw new SQLException("cols fail");
                        return mockResultSet(Java8.listOf(
                            Java8.<String, Object>mapOf("COLUMN_NAME", "id"),
                            Java8.<String, Object>mapOf("COLUMN_NAME", "name")
                        ), null);
                    }
                    return null;
                });

            Connection jdbcConn = (Connection) Proxy.newProxyInstance(
                BatteriesCoverageTest.class.getClassLoader(),
                new Class<?>[] { Connection.class },
                (p, m, a) -> {
                    if ("getMetaData".equals(m.getName())) return dbmd;
                    if ("prepareStatement".equals(m.getName())) {
                        final String sql = (String) a[0];
                        return Proxy.newProxyInstance(
                            BatteriesCoverageTest.class.getClassLoader(),
                            new Class<?>[] { PreparedStatement.class },
                            (ps, pm, pa) -> {
                                String mn = pm.getName();
                                if ("setObject".equals(mn) || "close".equals(mn)) return null;
                                if ("executeUpdate".equals(mn)) {
                                    if (failExecute.get() || failInsert.get()) throw new SQLException("exec fail: " + sql);
                                    return 1;
                                }
                                if ("executeQuery".equals(mn)) {
                                    if (failQuery.get()) throw new SQLException("query fail: " + sql);
                                    return mockResultSet(Java8.listOf(Java8.<String, Object>mapOf("id", 7L, "name", "alice")), rsmd);
                                }
                                if ("getGeneratedKeys".equals(mn)) {
                                    if (returnGenKey.get()) {
                                        return mockResultSet(Java8.listOf(Java8.<String, Object>mapOf("1", 42L)), null);
                                    }
                                    return mockResultSet(Collections.<Map<String, Object>>emptyList(), null);
                                }
                                return null;
                            });
                    }
                    return null;
                });

            LynDb.Conn jc = LynDb.connectJdbc(jdbcConn, "pg");
            ok(jc.isJdbc(), "connectJdbc isJdbc=true");
            ok(jc.execute("UPDATE users SET name = ?", Java8.<Object>listOf("bob")), "JDBC execute");
            ok(jc.execute("DELETE FROM users", null), "JDBC execute null params");
            List<Map<String, Object>> rows = jc.query("SELECT id, name FROM users WHERE id = ?", Java8.<Object>listOf(7));
            eq(1, rows.size(), "JDBC query row count");
            eq("alice", rows.get(0).get("name"), "JDBC query row value");

            ok(jc.hasTable("users"), "JDBC hasTable true");
            ok(!jc.hasTable("orders"), "JDBC hasTable false");
            eq(Java8.listOf("id", "name"), jc.columns("users"), "JDBC columns");

            // JDBC insert via Query.insert (covers line 445 + insertJdbc with key & without key)
            Long genId = LynDb.table("users", "pg").insert(Java8.<String, Object>mapOf("name", "eve"));
            eq(42L, genId, "JDBC Query.insert returns generated key");
            returnGenKey.set(false);
            eq(null, jc.insertJdbc("INSERT INTO users (name) VALUES (?)", Java8.<Object>listOf("z")), "JDBC insertJdbc no key -> null");

            // JDBC SQLException error branches
            failMeta.set(true);
            ok(jc.hasTable("users"), "JDBC hasTable fallback SELECT succeeds");
            failQuery.set(true);
            expectThrows(RuntimeException.class, () -> jc.hasTable("users"), "JDBC hasTable when the fallback SELECT fails too");
            expectThrows(RuntimeException.class, () -> jc.query("SELECT 1"), "JDBC query SQLException");
            failExecute.set(true);
            expectThrows(RuntimeException.class, () -> jc.execute("UPDATE t SET x=1"), "JDBC execute SQLException");
            failCols.set(true);
            expectThrows(RuntimeException.class, () -> jc.columns("users"), "JDBC columns SQLException");
            failInsert.set(true);
            expectThrows(RuntimeException.class, () -> jc.insertJdbc("INSERT INTO t VALUES (1)", null), "JDBC insertJdbc SQLException");
        } finally {
            LynDb.reset();
            deleteTree(tmp);
        }
    }

    private static ResultSet mockResultSet(final List<Map<String, Object>> rows, final ResultSetMetaData md) {
        final AtomicInteger idx = new AtomicInteger(-1);
        return (ResultSet) Proxy.newProxyInstance(
            BatteriesCoverageTest.class.getClassLoader(),
            new Class<?>[] { ResultSet.class },
            new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    String n = method.getName();
                    if ("next".equals(n)) {
                        return idx.incrementAndGet() < rows.size();
                    }
                    if ("getMetaData".equals(n)) return md;
                    if ("getString".equals(n)) {
                        Map<String, Object> r = rows.get(idx.get());
                        Object v = r.get(String.valueOf(args[0]));
                        return v == null ? null : String.valueOf(v);
                    }
                    if ("getObject".equals(n)) {
                        Map<String, Object> r = rows.get(idx.get());
                        int col = ((Integer) args[0]).intValue();
                        List<Object> vals = new ArrayList<>(r.values());
                        return col >= 1 && col <= vals.size() ? vals.get(col - 1) : null;
                    }
                    if ("close".equals(n)) return null;
                    return null;
                }
            });
    }
}
