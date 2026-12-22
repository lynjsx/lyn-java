package dev.lyn;

import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * End-to-end tests for Hot Module Replacement (HMR):
 * - Dev/Prod HTML markers (<meta name="lyn-hmr">, data-lyn-runtime, data-lyn-components, 0-JS static prod MPA)
 * - Security guards on GET /_lyn/hmr (dev + non-prod + loopback + local Host + no proxy/cross-site headers)
 * - LynProject.hmrFingerprint() for .lynj, public/*.css, src/*.java, lyn.json
 * - Hot recompilation, compile-error 500 resilience (no poisoned dirty hash), and recovery
 * - Live JDK DevServer SSE push (Accept: text/event-stream) + JSON poll fallback
 * - Real Node.js browser runtime (hmr.js) state-preserving hotSwap, CSS reload, and error overlay E2E
 */
public final class HmrTest {
    private static int assertions = 0;

    private HmrTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        testDevAndProdHtmlAndSecurity();
        testFingerprintHotReloadAndCompileErrorRecovery();
        testLiveDevServerSseAndPollAndNodeHmr();
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("HmrTest failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    private static Path createSampleProject() throws IOException {
        Path tmp = Files.createTempDirectory("lynj-hmr-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("public"));
        Files.createDirectories(tmp.resolve("src"));

        Java8.writeString(tmp.resolve("lyn.json"), "{\"title\":\"HMR Demo\",\"navigation\":\"spa\",\"dev\":true,\"studio\":true}\n");
        Java8.writeString(tmp.resolve("public/style.css"), "body { color: #111; }\n");
        Java8.writeString(tmp.resolve("src/GreeterHelper.java"), String.join("\n",
            "package dev.lyn.compiled;",
            "public final class GreeterHelper {",
            "    public static String tag() { return \"helper-v1\"; }",
            "}",
            ""
        ));
        Java8.writeString(tmp.resolve("ui/pages/layout.lynj"), String.join("\n",
            "public LynNode Layout(Map<String, Object> props) {",
            "    Object children = props.get(\"children\");",
            "    return (",
            "        <html lang=\"en\">",
            "        <head>",
            "            <meta charset=\"utf-8\" />",
            "            <link rel=\"stylesheet\" href=\"/style.css\" />",
            "        </head>",
            "        <body>{children}</body>",
            "        </html>",
            "    );",
            "}",
            ""
        ));
        Java8.writeString(tmp.resolve("ui/pages/index.lynj"), String.join("\n",
            "public LynNode Counter() {",
            "    int c = state(0);",
            "    String h = GreeterHelper.tag();",
            "    return (",
            "        <main>",
            "            <h1>Counter v1</h1>",
            "            <span class=\"helper\">{h}</span>",
            "            <strong>{c}</strong>",
            "            <button onClick={() -> { c = c + 1; }}>Inc</button>",
            "        </main>",
            "    );",
            "}",
            ""
        ));
        Java8.writeString(tmp.resolve("ui/pages/about.lynj"), String.join("\n",
            "public LynNode About() {",
            "    return (<section><h2>Static About</h2></section>);",
            "}",
            ""
        ));
        return tmp;
    }

    private static void testDevAndProdHtmlAndSecurity() throws Exception {
        Path tmp = createSampleProject();
        try {
            // 1) Dev mode HTML: <meta name="lyn-hmr">, data-lyn-runtime on ALL external scripts, data-lyn-components on inline script
            LynApp devApp = LynApp.fromDir(tmp);
            try {
                LynAppTester dev = new LynAppTester(devApp);
                String html = dev.get("/").assertOk().body();
                ok(html.contains("<meta name=\"lyn-hmr\" content=\"/_lyn/hmr\">"),
                    "Dev HTML must emit <meta name=\"lyn-hmr\" content=\"/_lyn/hmr\">");

                // Every external <script src="/_lyn/assets/..."> tag must have data-lyn-runtime
                Pattern extScript = Pattern.compile("<script\\s+[^>]*src=\"/_lyn/assets/([^\"]+)\"[^>]*>");
                Matcher m = extScript.matcher(html);
                List<String> loadedAssets = new ArrayList<>();
                while (m.find()) {
                    String tag = m.group(0);
                    String asset = m.group(1);
                    loadedAssets.add(asset);
                    ok(tag.contains("data-lyn-runtime"), "External runtime script must have data-lyn-runtime: " + tag);
                }
                for (String mod : Arrays.asList("lyn.js", "blocks.js", "components.js", "context.js", "server.js", "live.js", "call.js", "nav.js", "hmr.js")) {
                    boolean found = false;
                    for (String a : loadedAssets) if (a.startsWith(mod)) { found = true; break; }
                    ok(found, "Dev mode should load runtime module " + mod);
                }
                ok(html.contains("<script data-lyn-components>"), "Inline component/helper script must carry data-lyn-components");

                // Static page in dev mode still gets HMR meta + hmr.js so edits hot-reload
                String devAbout = dev.get("/about").assertOk().body();
                ok(devAbout.contains("<meta name=\"lyn-hmr\" content=\"/_lyn/hmr\">"), "Dev static page emits lyn-hmr meta");
                ok(devAbout.contains("hmr.js") && devAbout.contains("data-lyn-runtime"), "Dev static page loads hmr.js with data-lyn-runtime");

                // /_lyn/hmr allowed from loopback with local Host
                dev.withHeader("Host", "localhost:8084")
                   .get("/_lyn/hmr")
                   .assertOk()
                   .assertHeader("Cache-Control", "no-store");
                dev.fromIp("::1")
                   .withHeader("Host", "[::1]:8084")
                   .get("/_lyn/hmr")
                   .assertOk();

                // Security guards on /_lyn/hmr: non-loopback, evil Host, proxy headers, cross-site, POST -> 404
                dev.fromIp("203.0.113.5").get("/_lyn/hmr").assertStatus(404);
                dev.withHeader("Host", "evil.example").get("/_lyn/hmr").assertStatus(404);
                dev.withHeader("X-Forwarded-For", "203.0.113.9").get("/_lyn/hmr").assertStatus(404);
                dev.withHeader("Forwarded", "for=203.0.113.9").get("/_lyn/hmr").assertStatus(404);
                dev.withHeader("X-Real-IP", "203.0.113.9").get("/_lyn/hmr").assertStatus(404);
                dev.withHeader("X-Forwarded-Host", "abc.example-tunnel.dev").get("/_lyn/hmr").assertStatus(404);
                dev.withHeader("Sec-Fetch-Site", "cross-site").get("/_lyn/hmr").assertStatus(404);
                dev.withHeader("Origin", "https://evil.example").get("/_lyn/hmr").assertStatus(404);
                dev.post("/_lyn/hmr", new byte[0], "application/json").assertStatus(404);
            } finally {
                devApp.project().close();
            }

            // 2) Prod mode (dev = false, MPA): NO lyn-hmr meta, NO hmr.js, 0 B JS on static page, tree-shaken interactive page, 404 on /_lyn/hmr
            LynConfig prodCfg = LynConfig.load(tmp);
            prodCfg.dev = false;
            prodCfg.studio = false;
            prodCfg.navigation = "mpa";
            LynApp prodApp = new LynApp(prodCfg);
            try {
                LynAppTester prod = new LynAppTester(prodApp);
                prod.get("/about")
                    .assertOk()
                    .assertDontSee("lyn-hmr")
                    .assertDontSee("<script");

                String prodHome = prod.get("/").assertOk().body();
                ok(!prodHome.contains("lyn-hmr"), "Prod interactive page must NOT include lyn-hmr meta");
                ok(!prodHome.contains("hmr.js"), "Prod interactive page must NOT load hmr.js");
                ok(!prodHome.contains("live.js") && !prodHome.contains("call.js"), "Prod interactive page stays tree-shaken");
                ok(prodHome.contains("lyn.js") && prodHome.contains("data-lyn-runtime"), "Prod interactive page marks lyn.js with data-lyn-runtime");
                ok(prodHome.contains("<script data-lyn-components>"), "Prod interactive page marks inline script with data-lyn-components");

                prod.get("/_lyn/hmr").assertStatus(404);
            } finally {
                prodApp.project().close();
            }

            // 3) LYN_ENV=production disables HMR even if config.dev was toggled to true
            LynEnv.set("LYN_ENV", "production");
            try {
                LynConfig envProdCfg = LynConfig.load(tmp);
                envProdCfg.dev = true; // simulate someone overriding dev=true despite LYN_ENV=production
                ok(envProdCfg.isProduction(), "isProduction() must be true when LYN_ENV=production");
                ok(!envProdCfg.hmrEnabled(), "hmrEnabled() must be false when LYN_ENV=production");
                LynApp envProdApp = new LynApp(envProdCfg);
                try {
                    LynAppTester ep = new LynAppTester(envProdApp);
                    ep.get("/").assertOk().assertDontSee("lyn-hmr").assertDontSee("hmr.js");
                    ep.get("/_lyn/hmr").assertStatus(404);
                } finally {
                    envProdApp.project().close();
                }
            } finally {
                LynEnv.unset("LYN_ENV");
            }
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testFingerprintHotReloadAndCompileErrorRecovery() throws Exception {
        Path tmp = createSampleProject();
        LynApp app = LynApp.fromDir(tmp);
        try {
            LynAppTester t = new LynAppTester(app);
            Path indexFile = tmp.resolve("ui/pages/index.lynj");
            Path cssFile = tmp.resolve("public/style.css");
            Path helperFile = tmp.resolve("src/GreeterHelper.java");
            Path lynJson = tmp.resolve("lyn.json");

            // Initial fingerprint
            Map<String, Object> fp1 = t.get("/_lyn/hmr").assertOk().assertHeader("Cache-Control", "no-store").jsonMap();
            String code1 = String.valueOf(fp1.get("code"));
            String css1 = String.valueOf(fp1.get("css"));
            eq(code1, String.valueOf(fp1.get("version")), "hmr version must equal code");
            ok(code1.length() == 40 && css1.length() == 40, "code and css hashes are 40-char SHA-1 hex");

            // Unchanged poll returns identical hashes
            Map<String, Object> fp1Again = t.get("/_lyn/hmr").assertOk().jsonMap();
            eq(code1, fp1Again.get("code"), "unchanged code hash stays stable");
            eq(css1, fp1Again.get("css"), "unchanged css hash stays stable");

            // Initial page render
            t.get("/").assertOk().assertSee("Counter v1").assertSee("helper-v1");

            // Edit .lynj -> code changes, css does NOT change; next GET / hot-recompiles
            String origIndex = Java8.readString(indexFile);
            Java8.writeString(indexFile, origIndex.replace("Counter v1", "Counter v2"));
            Map<String, Object> fp2 = t.get("/_lyn/hmr").assertOk().jsonMap();
            String code2 = String.valueOf(fp2.get("code"));
            ok(!code2.equals(code1), "Editing .lynj must change code hash");
            eq(css1, fp2.get("css"), "Editing .lynj must NOT change css hash");
            eq(code2, fp2.get("version"), "version must match updated code");
            t.get("/").assertOk().assertSee("Counter v2");

            // Edit public/*.css -> css changes, code does NOT change
            Java8.writeString(cssFile, "body { color: #999; }\n");
            Map<String, Object> fp3 = t.get("/_lyn/hmr").assertOk().jsonMap();
            String css3 = String.valueOf(fp3.get("css"));
            eq(code2, fp3.get("code"), "Editing CSS must NOT change code hash");
            ok(!css3.equals(css1), "Editing CSS must change css hash");

            // Edit helper src/*.java -> code changes & triggers recompile on next GET /
            Java8.writeString(helperFile, "package dev.lyn.compiled;\npublic final class GreeterHelper { public static String tag() { return \"helper-v2\"; } }\n");
            Map<String, Object> fp4 = t.get("/_lyn/hmr").assertOk().jsonMap();
            String code4 = String.valueOf(fp4.get("code"));
            ok(!code4.equals(code2), "Editing src/*.java helper must change code hash");
            eq(css3, fp4.get("css"), "Editing src/*.java must NOT change css hash");
            t.get("/").assertOk().assertSee("helper-v2");

            // Edit lyn.json -> code changes
            Java8.writeString(lynJson, "{\"title\":\"HMR Demo 2\",\"navigation\":\"spa\",\"dev\":true,\"studio\":true}\n");
            Map<String, Object> fp5 = t.get("/_lyn/hmr").assertOk().jsonMap();
            String code5 = String.valueOf(fp5.get("code"));
            ok(!code5.equals(code4), "Editing lyn.json must change code hash");

            // Break .lynj with JSX syntax error -> /_lyn/hmr STILL returns 200 with new code hash, GET / returns 500 with <pre>
            Java8.writeString(indexFile, "public LynNode Counter() { return (<div><span>broken</div>); }\n");
            Map<String, Object> fpBroken1 = t.get("/_lyn/hmr").assertOk().jsonMap();
            String codeBroken1 = String.valueOf(fpBroken1.get("code"));
            ok(!codeBroken1.equals(code5), "Breaking .lynj syntax must still produce a new code hash on /_lyn/hmr");

            String errHtml1 = t.get("/").assertStatus(500).assertHeader("Cache-Control", "no-store").body();
            ok(errHtml1.contains("<title>Lyn error</title>"), "500 page must use <title>Lyn error</title> for hmr.js overlay");
            ok(errHtml1.contains("<pre") && errHtml1.contains("Mismatched closing tag"), "500 page must include compile error in <pre>");

            // Repeat GET / while still broken -> MUST STILL return 500 (dirty hash not poisoned!)
            t.get("/").assertStatus(500).assertSee("Mismatched closing tag");

            // Break .lynj with javac type error -> /_lyn/hmr STILL returns 200 with new code hash, GET / returns 500
            Java8.writeString(indexFile, "public LynNode Counter() { int x = \"not-an-int\"; return (<p>{x}</p>); }\n");
            Map<String, Object> fpBroken2 = t.get("/_lyn/hmr").assertOk().jsonMap();
            String codeBroken2 = String.valueOf(fpBroken2.get("code"));
            ok(!codeBroken2.equals(codeBroken1), "Changing broken .lynj to javac error must update code hash");
            t.get("/").assertStatus(500).assertSee("incompatible types");

            // Fix .lynj -> /_lyn/hmr returns new code hash, next GET / immediately recompiles and returns 200!
            Java8.writeString(indexFile, origIndex.replace("Counter v1", "Counter Fixed"));
            Map<String, Object> fpFixed = t.get("/_lyn/hmr").assertOk().jsonMap();
            ok(!String.valueOf(fpFixed.get("code")).equals(codeBroken2), "Fixing .lynj must update code hash");
            t.get("/").assertOk().assertSee("Counter Fixed").assertSee("helper-v2");
        } finally {
            app.project().close();
            deleteTree(tmp);
        }
    }

    @SuppressWarnings("unchecked")
    private static void testLiveDevServerSseAndPollAndNodeHmr() throws Exception {
        Path tmp = createSampleProject();
        LynApp app = LynApp.fromDir(tmp);
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            String base = srv.baseUrl();
            Path indexFile = tmp.resolve("ui/pages/index.lynj");
            Path cssFile = tmp.resolve("public/style.css");

            // 1) Plain JSON snapshot over live TCP (no Accept: text/event-stream)
            Java8.HttpResult jsonRes = Java8.httpRequest("GET", base + "/_lyn/hmr",
                Java8.stringMap("Accept", "application/json"), null, 5000);
            eq(200, jsonRes.status, "Live TCP JSON /_lyn/hmr returns 200");
            ok(jsonRes.bodyString().contains("\"code\"") && jsonRes.bodyString().contains("\"css\""),
                "Live TCP JSON /_lyn/hmr returns code & css");

            // 2) Live SSE push stream (Accept: text/event-stream)
            HttpURLConnection conn = (HttpURLConnection) new URL(base + "/_lyn/hmr").openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "text/event-stream");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            eq(200, conn.getResponseCode(), "Live SSE /_lyn/hmr returns 200");
            String ct = conn.getHeaderField("Content-Type");
            ok(ct != null && ct.toLowerCase(Locale.ROOT).contains("text/event-stream"),
                "Live SSE Content-Type must be text/event-stream, got: " + ct);
            eq("no-store", conn.getHeaderField("Cache-Control"), "Live SSE Cache-Control must be no-store");

            BlockingQueue<Map<String, Object>> events = new LinkedBlockingQueue<>();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.startsWith("data: ")) {
                            Object parsed = LynJson.parse(line.substring(6).trim());
                            if (parsed instanceof Map<?, ?>) events.offer((Map<String, Object>) parsed);
                        }
                    }
                } catch (IOException ignored) {}
            }, "hmr-sse-test-reader");
            reader.setDaemon(true);
            reader.start();

            // Event 1: immediate initial fingerprint
            Map<String, Object> ev1 = events.poll(3, TimeUnit.SECONDS);
            ok(ev1 != null && ev1.get("code") != null && ev1.get("css") != null, "SSE immediately pushes initial fingerprint");

            // Edit .lynj -> Event 2 pushed within ~150ms; concurrent GET / responds with updated HTML
            String orig = Java8.readString(indexFile);
            Java8.writeString(indexFile, orig.replace("Counter v1", "Counter SSE"));
            Map<String, Object> ev2 = events.poll(3, TimeUnit.SECONDS);
            ok(ev2 != null && !ev2.get("code").equals(ev1.get("code")), "SSE pushes new code hash when .lynj changes");
            eq(ev1.get("css"), ev2.get("css"), "SSE keeps css hash unchanged on .lynj edit");

            Java8.HttpResult pageAfter = Java8.httpRequest("GET", base + "/", Collections.<String, String>emptyMap(), null, 5000);
            eq(200, pageAfter.status, "GET / responds while SSE stream is open");
            ok(pageAfter.bodyString().contains("Counter SSE"), "GET / returns updated HTML");

            // Edit CSS -> Event 3 pushed with updated css hash
            Java8.writeString(cssFile, "body { color: #333; }\n");
            Map<String, Object> ev3 = events.poll(3, TimeUnit.SECONDS);
            ok(ev3 != null && !ev3.get("css").equals(ev2.get("css")), "SSE pushes new css hash when CSS changes");
            eq(ev2.get("code"), ev3.get("code"), "SSE keeps code hash unchanged on CSS edit");

            conn.disconnect();
            reader.join(2000);

            // Restore v1 for real Node.js hmr.js E2E
            Java8.writeString(indexFile, orig);
            Java8.writeString(cssFile, "body { color: #111; }\n");

            // 3) Real Node.js hmr.js E2E against live DevServer!
            ProcessBuilder pb = new ProcessBuilder(
                "node",
                Paths.get("test/node_hmr_test.mjs").toAbsolutePath().toString(),
                base,
                indexFile.toAbsolutePath().toString(),
                cssFile.toAbsolutePath().toString()
            );
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            int exitCode = proc.waitFor();
            ok(exitCode == 0, "Node HMR E2E failed (exit=" + exitCode + "):\n" + output);
            ok(output.contains("NODE HMR STATE-PRESERVING + CSS + ERROR OVERLAY E2E PASSED!"), "Node HMR E2E banner");
        } finally {
            srv.stop();
            app.project().close();
        }

        // 4) Prod DevServer must return 404 on /_lyn/hmr even with Accept: text/event-stream
        LynConfig prodCfg = LynConfig.load(tmp);
        prodCfg.dev = false;
        prodCfg.studio = false;
        LynApp prodApp = new LynApp(prodCfg);
        DevServer prodSrv = new DevServer(prodApp, "127.0.0.1", 0, true).start();
        try {
            Java8.HttpResult r404 = Java8.httpRequest("GET", prodSrv.baseUrl() + "/_lyn/hmr",
                Java8.stringMap("Accept", "text/event-stream"), null, 5000);
            eq(404, r404.status, "Prod DevServer must return 404 on SSE /_lyn/hmr");
        } finally {
            prodSrv.stop();
            prodApp.project().close();
            deleteTree(tmp);
        }
    }
}
