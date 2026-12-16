package dev.lyn.queue;

import dev.lyn.json.LynJson;
import dev.lyn.runtime.LiveHub;
import dev.lyn.util.Java8;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiFunction;
import java.util.stream.Stream;

/**
 * Durable zero-dependency Job Queue with exponential retries, dead-letter failed tracking,
 * and live UI progress broadcasting (`job.progress(pct, msg)` -> `live("job:" + id, jobProgress(id))`) (Java 8+).
 */
public final class LynQueue {
    private static final List<String> PROGRESS_KEYS = Java8.listOf("id", "name", "status", "percent", "message", "attempts", "error", "result");

    public static final class JobContext {
        private final Manager mgr;
        public final String id, name;
        public final Map<String, Object> payload;
        public final int attempts;

        @SuppressWarnings("unchecked")
        JobContext(Manager mgr, Map<String, Object> rec) {
            this.mgr = mgr;
            this.id = String.valueOf(rec.get("id"));
            this.name = String.valueOf(rec.get("name"));
            Object pObj = rec.get("payload");
            this.payload = pObj instanceof Map<?, ?> ? (Map<String, Object>) pObj : Collections.<String, Object>emptyMap();
            this.attempts = ((Number) rec.get("attempts")).intValue();
        }

        public void progress(int percent, String message) {
            int pct = Math.max(0, Math.min(100, percent));
            mgr.updateProgress(id, pct, message, pct >= 100 ? "completed" : "running");
        }
    }

    private static final class HandlerSpec {
        final BiFunction<Map<String, Object>, JobContext, Object> handler;
        final int maxAttempts;
        HandlerSpec(BiFunction<Map<String, Object>, JobContext, Object> handler, int maxAttempts) {
            this.handler = handler;
            this.maxAttempts = maxAttempts;
        }
    }

    public static final class Manager {
        private static final java.security.SecureRandom ID_RNG = new java.security.SecureRandom();
        private final Path storageDir;
        private final Map<String, HandlerSpec> handlers = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> jobs = new LinkedHashMap<>();
        private final List<String> order = new ArrayList<>();

        public Manager(Path storageDir) {
            this.storageDir = storageDir;
            if (storageDir != null) {
                try { Java8.createPrivateDirectories(storageDir); } catch (IOException ignored) {}
                loadPersisted();
            }
        }

        public synchronized void define(String name, int maxAttempts, BiFunction<Map<String, Object>, JobContext, Object> handler) {
            handlers.put(name, new HandlerSpec(handler, maxAttempts));
        }

        public synchronized String dispatch(String name, Map<String, Object> payload, long delaySeconds) {
            // 128 random bits: "job:<id>" is a live channel, so the id is the capability to read the job's progress
            byte[] rnd = new byte[16];
            ID_RNG.nextBytes(rnd);
            StringBuilder hex = new StringBuilder("job_");
            for (byte b : rnd) hex.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
            String id = hex.toString();
            HandlerSpec spec = handlers.get(name);
            long now = System.currentTimeMillis();
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("id", id);
            rec.put("name", name);
            rec.put("payload", payload != null ? payload : Collections.<String, Object>emptyMap());
            rec.put("status", "queued");
            rec.put("percent", 0);
            rec.put("message", "Queued");
            rec.put("attempts", 0);
            rec.put("max_attempts", spec != null ? spec.maxAttempts : 3);
            rec.put("available_at", now + delaySeconds * 1000L);
            rec.put("created_at", now);
            rec.put("error", null);
            rec.put("result", null);
            jobs.put(id, rec);
            order.add(id);
            persist(rec);
            publish(rec);
            return id;
        }

        public synchronized void updateProgress(String id, int percent, String message, String status) {
            Map<String, Object> rec = jobs.get(id);
            if (rec == null) return;
            rec.put("percent", percent);
            if (message != null) rec.put("message", message);
            if (status != null) rec.put("status", status);
            persist(rec);
            publish(rec);
        }

        public synchronized Map<String, Object> progress(String id) {
            Map<String, Object> rec = jobs.get(id);
            if (rec == null) return null;
            Map<String, Object> out = new LinkedHashMap<>();
            for (String k : PROGRESS_KEYS) out.put(k, rec.get(k));
            return out;
        }

        public Map<String, Object> workNext() { return workNext(System.currentTimeMillis()); }

        public Map<String, Object> workNext(long nowMs) {
            Map<String, Object> rec = null;
            HandlerSpec spec;
            synchronized (this) {
                for (String jid : order) {
                    Map<String, Object> j = jobs.get(jid);
                    if (j != null && "queued".equals(j.get("status")) && ((Number) j.get("available_at")).longValue() <= nowMs) {
                        rec = j;
                        break;
                    }
                }
                if (rec == null) return null;
                rec.put("status", "running");
                rec.put("attempts", ((Number) rec.get("attempts")).intValue() + 1);
                persist(rec);
                spec = handlers.get(String.valueOf(rec.get("name")));
            }
            publish(rec);
            if (spec == null) return fail(rec, "No job handler defined for '" + rec.get("name") + "'");

            try {
                JobContext ctx = new JobContext(this, rec);
                Object result = spec.handler.apply(ctx.payload, ctx);
                synchronized (this) {
                    rec.put("status", "completed");
                    rec.put("percent", 100);
                    if ("Queued".equals(rec.get("message"))) rec.put("message", "Completed");
                    rec.put("result", result);
                    rec.put("error", null);
                    persist(rec);
                }
                publish(rec);
                return rec;
            } catch (Exception e) {
                return fail(rec, e.getMessage() != null ? e.getMessage() : e.toString());
            }
        }

        public List<Map<String, Object>> workAll() {
            List<Map<String, Object>> ran = new ArrayList<>();
            Map<String, Object> j;
            while ((j = workNext()) != null) ran.add(j);
            return ran;
        }

        public synchronized Map<String, Object> stats() {
            int q = 0, r = 0, c = 0, f = 0;
            for (Map<String, Object> j : jobs.values()) {
                String st = String.valueOf(j.get("status"));
                if ("queued".equals(st)) q++;
                else if ("running".equals(st)) r++;
                else if ("completed".equals(st)) c++;
                else if ("failed".equals(st)) f++;
            }
            List<Map<String, Object>> recent = new ArrayList<>();
            int start = Math.max(0, order.size() - 25);
            for (int i = order.size() - 1; i >= start; i--) recent.add(progress(order.get(i)));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("queued", q);
            out.put("running", r);
            out.put("completed", c);
            out.put("failed", f);
            out.put("recent", recent);
            return out;
        }

        public synchronized List<Map<String, Object>> failedJobs() {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> j : jobs.values()) if ("failed".equals(j.get("status"))) out.add(j);
            return out;
        }

        private Map<String, Object> fail(Map<String, Object> rec, String msg) {
            synchronized (this) {
                rec.put("error", msg);
                int att = ((Number) rec.get("attempts")).intValue();
                int max = ((Number) rec.get("max_attempts")).intValue();
                if (att < max) {
                    rec.put("status", "queued");
                    rec.put("available_at", System.currentTimeMillis() + (long) Math.pow(2, att) * 1000L);
                    rec.put("message", "Retry " + att + "/" + max + ": " + msg);
                } else {
                    rec.put("status", "failed");
                    rec.put("message", "Failed: " + msg);
                }
                persist(rec);
            }
            publish(rec);
            return rec;
        }

        private void publish(Map<String, Object> rec) {
            String id = String.valueOf(rec.get("id"));
            LiveHub.global().notify("job:" + id, progress(id));
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("id", id);
            summary.put("name", rec.get("name"));
            summary.put("status", rec.get("status"));
            summary.put("percent", rec.get("percent"));
            LiveHub.global().notify("jobs", summary);
        }

        private void persist(Map<String, Object> rec) {
            if (storageDir == null) return;
            try {
                Java8.writePrivate(storageDir.resolve(rec.get("id") + ".json"), LynJson.stringify(rec));
            } catch (IOException ignored) {}
        }

        private void loadPersisted() {
            try (Stream<Path> stream = Files.list(storageDir)) {
                stream.filter(p -> p.getFileName().toString().startsWith("job_") && p.toString().endsWith(".json"))
                      .sorted()
                      .forEach(p -> {
                          try {
                              Map<String, Object> rec = LynJson.parseObject(Java8.readString(p));
                              if (rec.get("id") instanceof String) {
                                  String id = (String) rec.get("id");
                                  jobs.put(id, rec);
                                  order.add(id);
                              }
                          } catch (Exception ignored) {}
                      });
            } catch (IOException ignored) {}
        }
    }

    private static volatile Manager MANAGER = new Manager(null);

    private LynQueue() {}

    public static Manager manager() { return MANAGER; }
    public static void useDirectory(Path dir) { MANAGER = new Manager(dir); }
    public static void useDir(Path dir) { useDirectory(dir); }
    public static void reset() { MANAGER = new Manager(null); }

    public static void define(String name, BiFunction<Map<String, Object>, JobContext, Object> handler) { MANAGER.define(name, 3, handler); }
    public static void define(String name, int maxAttempts, BiFunction<Map<String, Object>, JobContext, Object> handler) { MANAGER.define(name, maxAttempts, handler); }
    public static String dispatch(String name, Map<String, Object> payload) { return MANAGER.dispatch(name, payload, 0); }
    public static String dispatch(String name, Map<String, Object> payload, long delaySec) { return MANAGER.dispatch(name, payload, delaySec); }
    public static Map<String, Object> progress(String id) { return MANAGER.progress(id); }
    public static Map<String, Object> workNext() { return MANAGER.workNext(); }
    public static List<Map<String, Object>> workAll() { return MANAGER.workAll(); }
    public static int workOnce() { return MANAGER.workAll().size(); }
    public static Map<String, Object> stats() { return MANAGER.stats(); }
    public static List<Map<String, Object>> failedJobs() { return MANAGER.failedJobs(); }
}
