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
            hdrs.put("X-Lyn-Service-Sig", sign(body, t.secret()));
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
