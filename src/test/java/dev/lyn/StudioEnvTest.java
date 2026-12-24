package dev.lyn;

import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Studio's .env view: a secret's value arrives with its middle hidden, and its full value only comes from
 * POST env/reveal, behind Studio's guard, for values loaded from .env files.
 */
public final class StudioEnvTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("StudioEnvTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        maskMiddleRule();
        try {
            overviewAndReveal();
        } finally {
            LynEnv.clear();
        }
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private static void maskMiddleRule() {
        eq("••••••••", LynStudio.maskMiddle(""), "empty");
        eq("••••••••", LynStudio.maskMiddle("1234567"), "7 characters hidden whole");
        eq("12••••••••78", LynStudio.maskMiddle("12345678"), "8 characters keep 2 at each end");
        eq("ab••••••••no", LynStudio.maskMiddle("abcdefghijklmno"), "15 characters keep 2");
        eq("sk_l••••••••3f9a", LynStudio.maskMiddle("sk_live_abcdef123f9a"), "16+ characters keep 4");
        // By character, not UTF-16 unit or byte: "é" and an emoji outside the BMP are never cut in half
        eq("éé••••••••éé", LynStudio.maskMiddle("ééééééééé"), "multibyte characters");
        eq("\uD83D\uDD11\uD83D\uDD11••••••••\uD83D\uDD11\uD83D\uDD11",
            LynStudio.maskMiddle("\uD83D\uDD11\uD83D\uDD11abcdef\uD83D\uDD11\uD83D\uDD11"), "surrogate pairs counted as one character");
        eq("••••••••", LynStudio.maskMiddle("\uD83D\uDD11\uD83D\uDD11\uD83D\uDD11\uD83D\uDD11"), "4 emoji are 4 characters, not 8");
    }

    private static LynResponse call(LynApp app, String method, String body, Map<String, String> extra) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Host", "localhost");
        h.put("Content-Type", "application/json");
        h.putAll(extra);
        return app.handle(new LynRequest(method, "/_lyn/studio/api/env/reveal", "", h,
            body == null ? null : body.getBytes(StandardCharsets.UTF_8), "127.0.0.1"));
    }

    private static void overviewAndReveal() throws Exception {
        String secret = "sk_live_51HxQ_full_secret_value_3f9a";
        Path tmp = Files.createTempDirectory("lynj-studio-env-");
        Java8.writeString(tmp.resolve("lyn.json"), "{\"navigation\":\"mpa\"}");
        LynApp app = LynApp.fromDir(tmp); // dev mode (the default)
        LynEnv.clear();
        Path envFile = tmp.resolve(".env");
        Java8.writeString(envFile, "LYN_STRIPE_SECRET=" + secret + "\nLYN_SHORT_TOKEN=abc12\nLYN_REGION=eu\n"
            + "SPRING_DATASOURCE_URL=postgres://app:hunter2pw@db/app\nOTHER_SECRET=not-listed-value\n");
        LynEnv.load(envFile, true);
        LynEnv.set("LYN_SET_IN_CODE_TOKEN", "set-in-code-value-123456");

        Map<String, String> studio = Java8.mapOf("X-Lyn-Studio", "1");
        String ov = app.handle(new LynRequest("GET", "/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost"), null, "127.0.0.1")).body();
        ok(!ov.contains(secret) && !ov.contains("abc12") && !ov.contains("hunter2pw") && !ov.contains("set-in-code-value"),
            "the overview never carries a masked value in full: " + ov);
        ok(ov.contains("{\"key\":\"LYN_STRIPE_SECRET\",\"value\":\"sk_l••••••••3f9a\",\"masked\":true}"), "secret middle hidden: " + ov);
        ok(ov.contains("{\"key\":\"LYN_SHORT_TOKEN\",\"value\":\"••••••••\",\"masked\":true}"), "short secret hidden whole");
        ok(ov.contains("{\"key\":\"LYN_REGION\",\"value\":\"eu\",\"masked\":false}"), "plain value as is");
        ok(ov.contains("{\"key\":\"SPRING_DATASOURCE_URL\",\"value\":\"postgres://••••••••@db/app\",\"masked\":true}"), "URL password hidden: " + ov);
        ok(ov.contains("{\"key\":\"OTHER_SECRET\",\"value\":\"not-••••••••alue\",\"masked\":true}"), "every .env variable is listed");
        ok(!ov.contains("LYN_SET_IN_CODE_TOKEN") && !ov.contains("\"key\":\"PATH\""), "only .env's variables: not set()'s, not the process's");

        LynResponse r = call(app, "POST", "{\"key\":\"LYN_STRIPE_SECRET\"}", studio);
        eq(200, r.status, "reveal answers Studio's page");
        eq("{\"key\":\"LYN_STRIPE_SECRET\",\"value\":\"" + secret + "\"}", r.body(), "reveal gives the full value");
        eq(200, call(app, "POST", "{\"key\":\"SPRING_DATASOURCE_URL\"}", studio).status, "reveal a URL with its password");

        r = call(app, "GET", null, studio);
        eq(405, r.status, "GET env/reveal");
        eq("POST", r.header("Allow"), "405 names the method");
        r = call(app, "POST", "{\"key\":\"LYN_STRIPE_SECRET\"}", Collections.<String, String>emptyMap());
        eq(403, r.status, "no X-Lyn-Studio header");
        ok(!r.body().contains(secret), "403 without the value");
        // As every Studio request (common hardening H-01), a cross-site one never reaches Studio: 403
        r = call(app, "POST", "{\"key\":\"LYN_STRIPE_SECRET\"}", Java8.mapOf("X-Lyn-Studio", "1", "Sec-Fetch-Site", "cross-site"));
        eq(403, r.status, "cross-site reveal refused");
        ok(!r.body().contains(secret), "cross-site reveal without the value");
        r = call(app, "POST", "{\"key\":\"LYN_STRIPE_SECRET\"}", Java8.mapOf("X-Lyn-Studio", "1", "Origin", "http://evil.example"));
        eq(403, r.status, "cross-origin reveal refused");
        ok(!r.body().contains(secret), "cross-origin reveal without the value");

        String processKey = null;
        for (String k : System.getenv().keySet()) if (k.startsWith("JAVA") || k.equals("PATH")) { processKey = k; break; }
        for (String key : new String[] { processKey == null ? "PATH" : processKey, "PATH", "LYN_SET_IN_CODE_TOKEN", "LYN_NOPE", "" }) {
            r = call(app, "POST", "{\"key\":\"" + key + "\"}", studio);
            eq(404, r.status, "reveal " + key + " (not a .env value)");
        }
        eq(404, call(app, "POST", "{}", studio).status, "reveal without a key");
        eq(404, call(app, "POST", "{\"key\":42}", studio).status, "reveal with a non-string key");

        String page = app.handle(new LynRequest("GET", "/_lyn/studio", "", Java8.mapOf("Host", "localhost"), null, "127.0.0.1")).body();
        for (String want : new String[] { "env/reveal", "copyEnv", "toggleEnv", "isSecureContext", "execCommand('copy')" }) {
            ok(page.contains(want), "Studio page has " + want);
        }
    }
}
