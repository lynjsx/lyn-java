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
        String sec = secret != null ? secret : System.getenv("LYN_SERVICE_SECRET");
        REGISTRY.put(name, new Target(baseUrl.replaceAll("/+$", ""), sec, rpcPath));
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
     * Verifies a service request on the receiving side: X-Lyn-Service-Sig-V2 over X-Lyn-Service-Ts + body, with the
     * timestamp within {@code maxSkewSeconds} of now (e.g. 300). Prefer this to {@link #verifySignature}.
     */
    public static boolean verifyRequest(dev.lyn.http.LynRequest req, String secret, long maxSkewSeconds) {
        if (req == null || secret == null || secret.isEmpty()) return false;
        String ts = req.header("x-lyn-service-ts");
        String sig = req.header("x-lyn-service-sig-v2");
        if (ts == null || sig == null) return false;
        long t;
        try { t = Long.parseLong(ts.trim()); } catch (NumberFormatException e) { return false; }
        long now = System.currentTimeMillis() / 1000L;
        if (Math.abs(now - t) > Math.max(1, maxSkewSeconds)) return false;
        return LynAuth.secureCompare(sig, signV2(ts.trim(), req.rawBody(), secret));
    }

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
            hdrs.put("X-Lyn-Service-Sig-V2", signV2(ts, body, t.secret()));
        }

        try {
            Java8.HttpResult res = Java8.httpRequest("POST", t.baseUrl() + t.rpcPath(), hdrs, body.getBytes(StandardCharsets.UTF_8), 10000);
            Map<String, Object> parsed = LynJson.parseObject(res.bodyString());
            if (res.status < 200 || res.status >= 300 || Boolean.FALSE.equals(parsed.get("ok"))) {
                String msg = parsed.get("error") != null ? String.valueOf(parsed.get("error")) : ("Service RPC failed (HTTP " + res.status + ")");
                throw new RuntimeException(msg);
            }
            return parsed.get("result");
        } catch (RuntimeException re) { throw re; }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    public static void reset() { REGISTRY.clear(); }
}
