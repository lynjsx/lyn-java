package dev.lyn.auth;

import dev.lyn.json.LynJson;

import javax.crypto.*;
import javax.crypto.spec.*;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/**
 * Zero-dependency JCA security primitives: PBKDF2WithHmacSHA256 password hashing,
 * HMAC-SHA256 signed stateless sessions, constant-time CSRF verification, and OAuth 2.0 PKCE (Java 8+).
 */
public final class LynAuth {
    public static final class PkcePair {
        private final String verifier, challenge, method;
        public PkcePair(String verifier, String challenge, String method) {
            this.verifier = verifier; this.challenge = challenge; this.method = method;
        }
        public String verifier() { return verifier; }
        public String challenge() { return challenge; }
        public String method() { return method; }
    }

    private static final SecureRandom RNG = new SecureRandom();
    private static volatile String SECRET;

    private LynAuth() {}

    public static void setSecret(String s) { SECRET = s; }

    public static String secret() {
        if (SECRET != null && !SECRET.isEmpty()) return SECRET;
        String env = System.getenv("LYN_APP_SECRET");
        return (env != null && !env.isEmpty()) ? env : "lyn-dev-secret-change-in-production";
    }

    public static String hashPassword(String password) { return hashPassword(password, 100_000); }

    public static String hashPassword(String password, int iterations) {
        byte[] salt = new byte[16];
        RNG.nextBytes(salt);
        String saltHex = hex(salt);
        String dkHex = pbkdf2(password, saltHex, iterations);
        return "pbkdf2$" + iterations + "$" + saltHex + "$" + dkHex;
    }

    public static boolean verifyPassword(String password, String stored) {
        if (stored == null) return false;
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !"pbkdf2".equals(parts[0])) return false;
        try {
            String dk = pbkdf2(password, parts[2], Integer.parseInt(parts[1]));
            return secureCompare(dk, parts[3]);
        } catch (Exception e) {
            return false;
        }
    }

    public static String encodeSession(Map<String, Object> payload, long ttlSeconds) {
        Map<String, Object> data = new LinkedHashMap<>(payload);
        data.put("_exp", (System.currentTimeMillis() / 1000L) + ttlSeconds);
        String b64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(LynJson.stringify(data).getBytes(StandardCharsets.UTF_8));
        String sig = hmacHex(b64, secret());
        return b64 + "." + sig;
    }

    public static Map<String, Object> decodeSession(String token) {
        if (token == null) return null;
        int dot = token.indexOf('.');
        if (dot <= 0 || dot == token.length() - 1) return null;
        String b64 = token.substring(0, dot);
        String sig = token.substring(dot + 1);
        if (!secureCompare(sig, hmacHex(b64, secret()))) return null;
        try {
            String json = new String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8);
            Map<String, Object> parsed = LynJson.parseObject(json);
            if (parsed.get("_exp") instanceof Number && (System.currentTimeMillis() / 1000L) > ((Number) parsed.get("_exp")).longValue()) {
                return null;
            }
            return parsed;
        } catch (Exception e) {
            return null;
        }
    }

    public static String generateCsrfToken() {
        byte[] b = new byte[24];
        RNG.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static boolean verifyCsrf(String sessionTok, String providedTok) {
        if (sessionTok == null || providedTok == null || sessionTok.isEmpty() || providedTok.isEmpty()) return false;
        return secureCompare(sessionTok, providedTok);
    }

    public static boolean secureCompare(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    public static PkcePair pkcePair() {
        byte[] b = new byte[32];
        RNG.nextBytes(b);
        String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8));
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(dig);
            return new PkcePair(verifier, challenge, "S256");
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    public static String oauthAuthorizeUrl(String endpoint, String clientId, String redirectUri,
                                           String scope, String state, String codeChallenge) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("response_type", "code");
        p.put("client_id", clientId);
        p.put("redirect_uri", redirectUri);
        p.put("scope", scope == null ? "openid email profile" : scope);
        if (state != null) p.put("state", state);
        if (codeChallenge != null) {
            p.put("code_challenge", codeChallenge);
            p.put("code_challenge_method", "S256");
        }
        List<String> pairs = new ArrayList<>();
        for (Map.Entry<String, String> e : p.entrySet()) {
            pairs.add(urlEncode(e.getKey()) + "=" + urlEncode(e.getValue()));
        }
        return endpoint + "?" + String.join("&", pairs);
    }

    private static String urlEncode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); }
        catch (UnsupportedEncodingException e) { throw new RuntimeException(e); }
    }

    private static String pbkdf2(String password, String salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt.getBytes(StandardCharsets.UTF_8), iterations, 256);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return hex(skf.generateSecret(spec).getEncoded());
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    public static String hmacHex(String data, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
