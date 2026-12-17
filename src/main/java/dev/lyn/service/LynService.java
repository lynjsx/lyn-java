package dev.lyn.service;

import dev.lyn.auth.LynAuth;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Microservices RPC mesh client with HMAC-SHA256 signing (`X-Lyn-Service-Sig`) over HttpURLConnection (Java 8+). */
public final class LynService {
    public static final class Target {
        private final String baseUrl, secret, rpcPath;
        public Target(String baseUrl, String secret, String rpcPath) {
            this.baseUrl = baseUrl; this.secret = secret; this.rpcPath = rpcPath;
        }
        public String baseUrl() { return baseUrl; }
        public String secret() { return secret; }
        public String rpcPath() { return rpcPath; }
    }

    private static final Map<String, Target> REGISTRY = new ConcurrentHashMap<>();

    private LynService() {}

    public static void registerService(String name, String baseUrl) {
        register(name, baseUrl, null, "/_lyn/rpc");
    }

    public static void register(String name, String baseUrl, String secret) {
        register(name, baseUrl, secret, "/_lyn/rpc");
    }

    public static void register(String name, String baseUrl, String secret, String rpcPath) {
        String sec = secret != null ? secret : serviceSecret();
        REGISTRY.put(name, new Target(baseUrl.replaceAll("/+$", ""), sec, rpcPath));
    }

    /** This node's mesh secret: LYN_SERVICE_SECRET from the process environment or a .env loaded by LynEnv. */
    public static String serviceSecret() {
        String s = dev.lyn.env.LynEnv.get("LYN_SERVICE_SECRET");
        return s == null || s.isEmpty() ? null : s;
    }

    public static Map<String, String> services() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Target> e : REGISTRY.entrySet()) out.put(e.getKey(), e.getValue().baseUrl());
        return out;
    }

    public static String sign(String body, String secret) {
        return LynAuth.hmacHex(body, secret);
    }

    public static boolean verifySignature(String body, String providedSig, String secret) {
        if (providedSig == null || secret == null || providedSig.isEmpty() || secret.isEmpty()) return false;
        return LynAuth.secureCompare(providedSig, sign(body, secret));
    }

    /** V2 signature: HMAC over "<unix-seconds>.<body>", so a captured request can't be replayed later. */
    public static String signV2(String timestamp, String body, String secret) {
        return LynAuth.hmacHex(timestamp + "." + body, secret);
    }

    /**
     * V3 signature: HMAC over "&lt;unix-seconds&gt;.&lt;METHOD&gt;.&lt;path&gt;.&lt;body&gt;", so a captured call can't be replayed later,
     * sent to another path, or re-sent with another method. The path is the receiver's RPC path (e.g. /_lyn/rpc),
     * so a proxy prefix in the caller's base URL doesn't change it.
     */
    public static String signV3(String timestamp, String method, String path, String body, String secret) {
        return LynAuth.hmacHex(timestamp + "." + method.toUpperCase(java.util.Locale.ROOT) + "." + path + "." + body, secret);
    }

    /** Accepted signatures until their timestamp leaves the window: a captured request can't be replayed. */
    private static final Map<String, Long> SEEN = new ConcurrentHashMap<>();
    private static final int MAX_SEEN = 100_000;

    /**
     * Verifies a service request on the receiving side: X-Lyn-Service-Sig-V3 over X-Lyn-Service-Ts, the method,
     * the path and the body, with the timestamp within {@code maxSkewSeconds} of now (e.g. 300), and each signature
     * accepted only once. (V2, which doesn't cover the method and path, is no longer accepted.)
     * Prefer this to {@link #verifySignature}.
     */
    public static boolean verifyRequest(dev.lyn.http.LynRequest req, String secret, long maxSkewSeconds) {
        if (req == null || secret == null || secret.isEmpty()) return false;
        if (req.serviceVerified != null) return req.serviceVerified;
        boolean ok = checkV2(req, secret, maxSkewSeconds);
        req.serviceVerified = ok;
        return ok;
    }

    private static boolean checkV2(dev.lyn.http.LynRequest req, String secret, long maxSkewSeconds) {
        String ts = req.header("x-lyn-service-ts");
        String sig = req.header("x-lyn-service-sig-v3");
        if (ts == null || sig == null) return false;
        long t;
        try { t = Long.parseLong(ts.trim()); } catch (NumberFormatException e) { return false; }
        long now = System.currentTimeMillis() / 1000L;
        long skew = Math.max(1, maxSkewSeconds);
        if (Math.abs(now - t) > skew) return false;
        if (!LynAuth.secureCompare(sig, signV3(ts.trim(), req.method, req.path, req.rawBody(), secret))) return false;
        if (SEEN.size() > MAX_SEEN) SEEN.values().removeIf(exp -> exp < now);
        if (SEEN.size() > MAX_SEEN) return false; // flooded with fresh valid signatures: refuse rather than forget
        if (SEEN.putIfAbsent(sig.toLowerCase(java.util.Locale.ROOT), t + skew) != null) return false;
        dev.lyn.cache.LynCache.Store store = dev.lyn.cache.LynCache.store();
        if (store == null || !store.shared()) return true;
        // Several nodes behind one address: the same request must not be replayed to another of them
        try {
            return store.add("lyn:nonce:" + sig.toLowerCase(java.util.Locale.ROOT), 1, (int) Math.min(Integer.MAX_VALUE, 2 * skew + 1));
        } catch (RuntimeException e) {
            System.err.println("[lyn] service call refused: the shared cache that remembers used signatures can't be reached: "
                + dev.lyn.util.LogText.line(e.getMessage()));
            return false;
        }
    }

    /** Largest answer accepted from another node (the limit it accepts from us is 1 MiB by default). */
    private static final long MAX_RESPONSE_BYTES = 10L * 1024 * 1024;

    public static Object call(String serviceName, String fnName, List<Object> args) {
        Target t = REGISTRY.get(serviceName);
        if (t == null) throw new IllegalArgumentException("Unknown Lyn service '" + serviceName + "'");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("fn", fnName);
        payload.put("args", args != null ? args : Collections.emptyList());
        String body = LynJson.stringify(payload);

        Map<String, String> hdrs = new LinkedHashMap<>();
        hdrs.put("Content-Type", "application/json");
        hdrs.put("Accept", "application/json");
        hdrs.put("X-Lyn-Rpc", "1");
        if (t.secret() != null && !t.secret().isEmpty()) {
            String ts = String.valueOf(System.currentTimeMillis() / 1000L);
            hdrs.put("X-Lyn-Service-Sig", sign(body, t.secret())); // legacy, body-only (other Lyn ports)
            hdrs.put("X-Lyn-Service-Ts", ts);
            hdrs.put("X-Lyn-Service-Sig-V2", signV2(ts, body, t.secret())); // older lyn-java receivers
            hdrs.put("X-Lyn-Service-Sig-V3", signV3(ts, "POST", t.rpcPath(), body, t.secret()));
        }

        try {
            Java8.HttpResult res = Java8.httpRequest("POST", t.baseUrl() + t.rpcPath(), hdrs, body.getBytes(StandardCharsets.UTF_8), 10000, MAX_RESPONSE_BYTES);
            Map<String, Object> parsed = LynJson.parseObject(res.bodyString());
            if (res.status < 200 || res.status >= 300 || Boolean.FALSE.equals(parsed.get("ok"))) {
                String msg = parsed.get("error") != null ? String.valueOf(parsed.get("error")) : ("Service RPC failed (HTTP " + res.status + ")");
                throw new RuntimeException(msg);
            }
            return parsed.get("result");
        } catch (RuntimeException re) { throw re; }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    public static void reset() { REGISTRY.clear(); SEEN.clear(); }
}
