package dev.lyn;

import com.sun.net.httpserver.HttpServer;
import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;
import dev.lyn.service.LynService;
import dev.lyn.storage.LynStorage;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/**
 * Regression tests for the cross-port common hardening baseline (feedback/hardening-baseline.md, H-01..H-35):
 * one block per item that needed a change in lyn-java.
 */
public final class CommonHardeningTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("CommonHardeningTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        runIsolated(CommonHardeningTest::studioCrossSiteAndProductionConfig);   // H-01, H-02
        runIsolated(CommonHardeningTest::secretsPurposesAndRevocation);        // H-03, H-11, H-17
        runIsolated(CommonHardeningTest::headersLimitsAndRequestTargets);      // H-05, H-06, H-09 (server side)
        runIsolated(CommonHardeningTest::redirectsAndPageRateLimit);           // H-09, H-12, H-13, H-14
        runIsolated(CommonHardeningTest::adminSessionsAndPasswords);           // H-11, H-15, H-17
        runIsolated(CommonHardeningTest::serviceSignatureCoversMethodAndPath); // H-18
        runIsolated(CommonHardeningTest::validationAndAttributes);             // H-23, H-25
        runIsolated(CommonHardeningTest::storageFilesAndOutbound);             // H-30, H-31
        return assertions;
    }

    private interface Case { void run() throws Exception; }

    private static void runIsolated(Case c) throws Exception {
        resetAll();
        try {
            c.run();
        } finally {
            resetAll();
        }
    }

    private static void resetAll() {
        AdminRegistry.reset();
        Permissions.reset();
        LynAuth.reset();
        LynAuth.setSecret(null);
        LynDb.reset();
        LynEnv.clear();
        LynService.reset();
        AdminPanel.clearRateLimits();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("CommonHardeningTest assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    private static void withEnv(String content, ThrowingRunnable body) throws Exception {
        Path envFile = Files.createTempFile("lynj-hard-env-", ".env");
        Java8.writeString(envFile, content);
        LynEnv.load(envFile, true);
        try { body.run(); } finally { LynEnv.clear(); }
    }

    private static Path project(String lynJson, String... files) throws IOException {
        Path tmp = Files.createTempDirectory("lynj-hard-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Files.createDirectories(tmp.resolve("public"));
        Java8.writeString(tmp.resolve("lyn.json"), lynJson);
        for (int i = 0; i + 1 < files.length; i += 2) {
            Path p = tmp.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return tmp;
    }

    private static LynRequest get(String path, String query, Map<String, String> headers, String ip) {
        return new LynRequest("GET", path, query, headers, null, ip);
    }

    // ---------------------------------------------------------------------------------------------

    /** H-01: Studio refuses cross-site requests (GET included). H-02: LYN_ENV=production wins over every constructor. */
    private static void studioCrossSiteAndProductionConfig() throws Exception {
        Path dir = project("{\"navigation\":\"mpa\"}", "ui/pages/index.lynj", "public LynNode Home() { return (<h1>Hi</h1>); }");
        LynApp app = LynApp.fromDir(dir);
        Map<String, String> local = Java8.mapOf("Host", "localhost:8084");
        eq(200, app.handle(get("/_lyn/studio/api/overview", "", local, "127.0.0.1")).status, "Studio serves a local same-site request");
        eq(403, app.handle(get("/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost:8084", "Sec-Fetch-Site", "cross-site"), "127.0.0.1")).status,
            "Studio refuses a cross-site GET (Fetch Metadata)");
        eq(403, app.handle(get("/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost:8084", "Origin", "https://evil.example"), "127.0.0.1")).status,
            "Studio refuses a foreign Origin");
        eq(403, app.handle(get("/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost:8084", "Origin", "null"), "127.0.0.1")).status,
            "Studio refuses an opaque Origin");
        eq(200, app.handle(get("/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost:8084", "Origin", "http://localhost:8084", "Sec-Fetch-Site", "same-origin"), "127.0.0.1")).status,
            "Studio's own page still works");

        withEnv("LYN_ENV=production\nLYN_APP_SECRET=0123456789abcdef0123456789abcdef\n", () -> {
            LynConfig explicit = new LynConfig(dir, null, null, null, "t", "mpa", "/_lyn/rpc", "/_lyn/live", true, true);
            ok(!explicit.dev && !explicit.studioEnabled(), "The explicit LynConfig constructor can't switch dev mode on in production");
        });
    }

    /** H-03 short secrets in production; H-17 token purposes; H-11 server-side revocation. */
    private static void secretsPurposesAndRevocation() throws Exception {
        withEnv("LYN_ENV=production\nLYN_APP_SECRET=too-short\n", () -> {
            try {
                LynAuth.encodeSession(Java8.linkedMap("id", 1), 60);
                ok(false, "A secret under 32 bytes must be refused in production");
            } catch (IllegalStateException expected) {
                ok(expected.getMessage().contains("32 bytes"), "The error names the minimum length");
            }
        });

        LynAuth.setSecret("0123456789abcdef0123456789abcdef");
        String session = LynAuth.encodeSession(Java8.linkedMap("id", 7), 600);
        Map<String, Object> decoded = LynAuth.decodeSession(session);
        ok(decoded != null && "session".equals(decoded.get("_aud")) && decoded.get("_jti") instanceof String, "Sessions carry a purpose and an id");

        String reset = LynAuth.signToken("password-reset", Java8.linkedMap("id", 7), 600);
        eq(null, LynAuth.decodeSession(reset), "A password-reset token never signs anyone in");
        ok(LynAuth.verifyToken("password-reset", reset) != null, "...but verifies for its own purpose");
        eq(null, LynAuth.verifyToken("password-reset", session), "A session token is not a reset token");
        eq(null, LynAuth.verifyToken(AdminPanel.TOKEN_PURPOSE, session), "An app session is not an admin sign-in");

        // A token from before purposes existed (no _aud) is refused
        String b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(
            ("{\"id\":1,\"_exp\":" + (System.currentTimeMillis() / 1000L + 600) + "}").getBytes(StandardCharsets.UTF_8));
        eq(null, LynAuth.decodeSession(b64 + "." + LynAuth.hmacHex(b64, LynAuth.secret())), "Purpose-less tokens are refused");

        ok(!session.equals(LynAuth.encodeSession(Java8.linkedMap("id", 7), 600)), "Every sign-in gets a new token (rotation)");
        ok(LynAuth.revokeToken(session), "revokeToken accepts a valid token");
        eq(null, LynAuth.decodeSession(session), "A revoked session stops verifying (logout is server-side)");
        // (another last character than the real one: a fixed one is right once in a while)
        ok(!LynAuth.revokeToken(session.substring(0, session.length() - 1) + (session.endsWith("0") ? "1" : "0")), "A forged token can't be used to fill the revocation store");
    }

    /** H-05 headers, H-06 JSON body limit, H-09 request targets on the JDK server. */
    private static void headersLimitsAndRequestTargets() throws Exception {
        Path dir = project("{\"navigation\":\"mpa\",\"dev\":false,\"studio\":false,\"hsts\":true,\"trusted_proxies\":[\"10.0.0.0/8\"]}",
            "ui/pages/index.lynj", "public LynNode Home() { return (<h1>Hi</h1>); }",
            "ui/pages/admin.lynj", "@Route(\"/admin\") public LynNode AdminPage() { return (<h1>Admin area</h1>); }",
            "ui/api/fns.lynj", "public Map<String, Object> echo(String s) { return mapOf(\"len\", s.length()); }",
            "public/robots.txt", "User-agent: *");
        LynApp app = LynApp.fromDir(dir);

        LynResponse home = app.handle(get("/", "", Java8.mapOf("Host", "app.example"), "203.0.113.9"));
        eq("same-origin", home.header("Cross-Origin-Opener-Policy"), "COOP by default");
        eq("nosniff", home.header("X-Content-Type-Options"), "nosniff by default");
        eq(null, home.header("Strict-Transport-Security"), "No HSTS on a plain-HTTP request");
        LynResponse spoofed = app.handle(get("/", "", Java8.mapOf("Host", "app.example", "X-Forwarded-Proto", "https"), "203.0.113.9"));
        eq(null, spoofed.header("Strict-Transport-Security"), "X-Forwarded-Proto from an untrusted peer doesn't make a request HTTPS");
        LynResponse viaProxy = app.handle(get("/", "", Java8.mapOf("Host", "app.example", "X-Forwarded-Proto", "https"), "10.1.2.3"));
        ok(String.valueOf(viaProxy.header("Strict-Transport-Security")).startsWith("max-age=31536000"), "HSTS on HTTPS via a trusted proxy when opted in");

        // H-06: RPC/JSON bodies over 1 MiB are 413; uploads keep the 10 MiB limit
        char[] big = new char[1_100_000];
        Arrays.fill(big, 'a');
        byte[] bigJson = ("{\"fn\":\"echo\",\"args\":[\"" + new String(big) + "\"]}").getBytes(StandardCharsets.UTF_8);
        Map<String, String> rpcH = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1");
        eq(413, app.handle(new LynRequest("POST", "/_lyn/rpc", "", rpcH, bigJson, "127.0.0.1")).status, "RPC body over max_json_bytes is 413");
        eq(1024L * 1024, app.config().bodyLimitFor("/_lyn/rpc", null), "RPC limit is 1 MiB");
        eq(10L * 1024 * 1024, app.config().bodyLimitFor("/upload", "multipart/form-data; boundary=x"), "Upload limit stays 10 MiB");

        DevServer server = new DevServer(app, "127.0.0.1", 0).start();
        try {
            int port = server.actualPort();
            // Content-Length alone decides: refused before the body is read
            String head = rawHttp(port, "POST /_lyn/rpc HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nX-Lyn-Rpc: 1\r\nContent-Length: 2000000\r\nConnection: close\r\n\r\n");
            ok(head.startsWith("HTTP/1.1 413"), "DevServer refuses an oversized JSON body up front: " + firstLine(head));
            // H-09: "//host/path" must not route as "/path"; absolute-form targets are refused
            String dbl = rawHttp(port, "GET //evil.example/admin HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n");
            // (JDK 17's HttpServer passes it on and Lyn answers 404; newer JDKs refuse it themselves with 400)
            ok((dbl.startsWith("HTTP/1.1 404") || dbl.startsWith("HTTP/1.1 400")) && !dbl.contains("Admin area"),
                "//host/admin is not served as /admin: " + firstLine(dbl));
            String abs = rawHttp(port, "GET http://evil.example/admin HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n");
            ok(abs.startsWith("HTTP/1.1 400"), "Absolute-form request targets are refused: " + firstLine(abs));
            String admin = rawHttp(port, "GET /admin HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n");
            ok(admin.startsWith("HTTP/1.1 200") && admin.contains("Admin area"), "Normal paths still route");
            // H-10 re-checked over the wire: encoded traversal and dotfiles
            String trav = rawHttp(port, "GET /%2e%2e/lyn.json HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n");
            ok(!trav.contains("navigation"), "Encoded traversal does not leave public/");
        } finally {
            server.stop();
        }
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\r');
        return i > 0 ? s.substring(0, i) : s;
    }

    private static String rawHttp(int port, String request) throws IOException {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(10_000);
            s.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            s.getOutputStream().flush();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            InputStream in = s.getInputStream();
            byte[] buf = new byte[8192];
            int n;
            try {
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } catch (java.net.SocketException | java.net.SocketTimeoutException ignored) {
                // the server may reset after answering an oversized request
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** H-09 Page.redirect; H-12 trusted proxies; H-13/H-14 @RateLimit on pages, keyed on the real client. */
    private static void redirectsAndPageRateLimit() throws Exception {
        Path dir = project("{\"navigation\":\"mpa\",\"trusted_proxies\":[\"10.0.0.1\"],\"redirect_hosts\":[\"accounts.example.com\"]}",
            "ui/pages/go.lynj", String.join("\n",
                "@Route(\"/go\")",
                "public LynNode Go() { Page.redirect(Page.query(\"next\")); return (<p>x</p>); }",
                "@Route(\"/out\")",
                "public LynNode Out() { Page.redirectExternal(Page.query(\"to\")); return (<p>x</p>); }",
                "@RateLimit(max = 2, per = 60)",
                "@Route(\"/limited\")",
                "public LynNode Limited() { return (<p>limited</p>); }"));
        LynApp app = LynApp.fromDir(dir);
        Map<String, String> h = Java8.mapOf("Host", "app.example.com");
        String[][] cases = {
            { "next=/dashboard", "/dashboard" },
            { "next=https://evil.example/phish", "/" },
            { "next=//evil.example/phish", "/" },
            { "next=/%5Cevil.example", "/" },
            { "next=%20//evil.example/phish", "/" },
            { "next=%20%20/%5Cevil.example", "/" },
            { "next=%20https://evil.example/", "/" },
            { "next=%09//evil.example", "/" },
            { "next=javascript:alert(1)", "/" },
            { "next=https://app.example.com/settings", "https://app.example.com/settings" },
            { "next=https://accounts.example.com/login", "https://accounts.example.com/login" },
            { "next=edit?id=2", "edit?id=2" },
            // What a browser reads as another site though it doesn't start like one: it drops tabs, line ends and the
            // spaces around an address, and takes a backslash for a slash
            { "next=/%09/other.example", "/" }, { "next=/%0A/other.example", "/" }, { "next=/%0D/other.example", "/" }, { "next=/%00/other.example", "/" },
            { "next=%09//other.example", "/" }, { "next=%20//other.example", "/" }, { "next=%20https://other.example/", "/" }, { "next=%20%20/x", "/" },
            { "next=%5C%5Cother.example", "/" }, { "next=%5C/other.example", "/" }, { "next=/%5C/other.example", "/" }, { "next=x%5C..%5C..//other.example", "/" },
            { "next=http:/other.example", "/" }, { "next=http:other.example", "/" }, { "next=https:///other.example", "/" }, { "next=HTTPS:%5C%5Cother.example", "/" },
            { "next=https://app.example.com@other.example/", "/" }, { "next=https://app.example.com.other.example/", "/" }, { "next=https://%09other.example/", "/" },
            { "next=java%09script:alert(1)", "/" }, { "next=data:text/html,x", "/" }, { "next=/a//other.example", "/a//other.example" },
        };
        for (String[] c : cases) {
            LynResponse r = app.handle(get("/go", c[0], h, "203.0.113.5"));
            eq(302, r.status, "Page.redirect answers 302 for " + c[0]);
            eq(c[1], r.header("Location"), "Page.redirect target for " + c[0]);
        }
        eq("https://partner.example/x", app.handle(get("/out", "to=https://partner.example/x", h, "203.0.113.5")).header("Location"),
            "Page.redirectExternal leaves the site on purpose");
        for (String c : new String[] { "/%09/other.example", "/%0A/other.example", "/%00/other.example", "/%5Cother.example", "//other.example", "%20//other.example", "http:/other.example", "" }) {
            String text = java.net.URLDecoder.decode(c, "UTF-8");
            eq("/", dev.lyn.http.LynResponse.redirectLocal(text).header("Location"), "LynResponse.redirectLocal for " + c);
            eq("/", app.handle(get("/out", "to=" + c, h, "203.0.113.5")).header("Location"), "Page.redirectExternal takes only whole addresses, not " + c);
        }
        eq("/", app.handle(get("/out", "to=javascript:alert(1)", h, "203.0.113.5")).header("Location"),
            "Page.redirectExternal still refuses non-web schemes");

        // H-12: the trusted proxy's X-Forwarded-For names the client; anyone else's is ignored
        LynRequest viaProxy = get("/", "", Java8.mapOf("X-Forwarded-For", "198.51.100.7, 10.0.0.1"), "10.0.0.1");
        LynApp.resolveClient(viaProxy, app.config().trustedProxies);
        eq("198.51.100.7", viaProxy.clientIp(), "Client address from a trusted proxy (right to left, skipping trusted hops)");
        LynRequest spoof = get("/", "", Java8.mapOf("X-Forwarded-For", "1.2.3.4"), "203.0.113.5");
        LynApp.resolveClient(spoof, app.config().trustedProxies);
        eq("203.0.113.5", spoof.clientIp(), "X-Forwarded-For from an untrusted peer is ignored");
        LynRequest junk = get("/", "", Java8.mapOf("X-Forwarded-For", "not-an-ip, 10.0.0.1"), "10.0.0.1");
        LynApp.resolveClient(junk, app.config().trustedProxies);
        eq("10.0.0.1", junk.clientIp(), "Garbage in X-Forwarded-For falls back to the proxy");
        ok(LynApp.isTrustedProxy("fd00::5", Arrays.asList("fd00::/8")) && !LynApp.isTrustedProxy("fe80::1", Arrays.asList("fd00::/8"))
            && LynApp.isTrustedProxy("172.16.4.2", Arrays.asList("172.16.0.0/12")) && !LynApp.isTrustedProxy("evil.example", Arrays.asList("0.0.0.0/0")),
            "CIDR matching (IPv4, IPv6, never a DNS name)");

        // H-13/H-14: @RateLimit on a page is enforced, per client behind the proxy
        for (int i = 0; i < 2; i++) {
            eq(200, app.handle(get("/limited", "", Java8.mapOf("X-Forwarded-For", "198.51.100.1"), "10.0.0.1")).status, "Page under its limit");
        }
        eq(429, app.handle(get("/limited", "", Java8.mapOf("X-Forwarded-For", "198.51.100.1"), "10.0.0.1")).status, "@RateLimit on a page answers 429");
        eq(200, app.handle(get("/limited", "", Java8.mapOf("X-Forwarded-For", "198.51.100.2"), "10.0.0.1")).status,
            "Another client behind the same proxy has its own bucket");
    }

    /** H-11 admin logout revokes; Secure cookie in production; H-15 dummy hash cost and rehash on login; H-17 admin purpose. */
    private static void adminSessionsAndPasswords() throws Exception {
        Path dir = project("{\"dev\":true,\"studio\":false}", "ui/pages/index.lynj", "public LynNode Home() { return (<h1>Hi</h1>); }");
        Path dbFile = dir.resolve("app.sqlite");
        LynDb.connect(dbFile.toAbsolutePath().toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, email TEXT UNIQUE, role TEXT, password TEXT)");
        LynDb.table("users").insert(Java8.linkedMap("name", "Alice", "email", "alice@acme.test", "role", "admin",
            "password", LynAuth.hashPassword("s3cret-pass", 10_000)));
        LynApp app = LynApp.fromDir(dir);
        LynAppTester t = new LynAppTester(app);
        Map<String, String> json = Java8.mapOf("X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "localhost:8084");

        LynAppTester.Result login = t.request("POST", "/_lyn/admin/api/login", json,
            "{\"email\":\"alice@acme.test\",\"password\":\"s3cret-pass\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
        String stored = String.valueOf(LynDb.table("users").where("email", "alice@acme.test").first().get("password"));
        ok(stored.startsWith("pbkdf2$" + LynAuth.DEFAULT_ITERATIONS + "$"), "An old-parameter hash is upgraded on sign-in: " + stored.substring(0, 16));
        ok(LynAuth.verifyPassword("s3cret-pass", stored), "The upgraded hash still verifies");

        String setCookie = login.header("Set-Cookie");
        String token = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
        ok(LynAuth.verifyToken(AdminPanel.TOKEN_PURPOSE, token) != null && LynAuth.decodeSession(token) == null,
            "The admin cookie is an admin-purpose token, not an app session");
        Map<String, String> authed = new LinkedHashMap<>(json);
        authed.put("Cookie", AdminPanel.SESSION_COOKIE + "=" + token);
        t.get("/_lyn/admin/api/schema", authed).assertOk();
        t.request("POST", "/_lyn/admin/api/logout", authed, new byte[0]).assertOk();
        t.get("/_lyn/admin/api/schema", authed).assertStatus(401);
        ok(true, "A copy of the admin cookie stops working after logout (server-side revocation)");

        // An app session token (same key, other purpose) placed in the admin cookie is not an admin sign-in
        String appSession = LynAuth.encodeSession(Java8.linkedMap("id", 1, "role", "admin"), 600);
        Map<String, String> forged = new LinkedHashMap<>(json);
        forged.put("Cookie", AdminPanel.SESSION_COOKIE + "=" + appSession);
        t.get("/_lyn/admin/api/schema", forged).assertStatus(401);
        ok(true, "App session tokens are refused by /_lyn/admin");

        Method dummy = AdminPanel.class.getDeclaredMethod("getDummyHash");
        dummy.setAccessible(true);
        ok(String.valueOf(dummy.invoke(null)).startsWith("pbkdf2$" + LynAuth.DEFAULT_ITERATIONS + "$"),
            "The unknown-account dummy hash costs as much as a real one (no timing oracle)");

        withEnv("LYN_ENV=production\nLYN_APP_SECRET=0123456789abcdef0123456789abcdef\nLYN_ADMIN_PASSWORD=prod-admin-pass\n", () -> {
            LynApp prodApp = LynApp.fromDir(dir).admin();
            LynAppTester pt = new LynAppTester(prodApp);
            LynAppTester.Result r = pt.request("POST", "/_lyn/admin/api/login", Java8.mapOf("X-Lyn-Admin", "1", "Content-Type", "application/json"),
                "{\"username\":\"admin\",\"password\":\"prod-admin-pass\"}".getBytes(StandardCharsets.UTF_8)).assertOk();
            ok(r.header("Set-Cookie").contains("; Secure"), "Admin cookie is Secure in production even without X-Forwarded-Proto");
        });
    }

    /** H-18: the V3 mesh signature covers the method and path as well as the timestamp and body. */
    private static void serviceSignatureCoversMethodAndPath() throws Exception {
        String body = "{\"fn\":\"bill\",\"args\":[]}";
        String ts = String.valueOf(System.currentTimeMillis() / 1000L);
        String v3 = LynService.signV3(ts, "POST", "/_lyn/rpc", body, "mesh-secret-0123456789abcdef0123");
        Map<String, String> h = Java8.mapOf("X-Lyn-Service-Ts", ts, "X-Lyn-Service-Sig-V3", v3);
        ok(!LynService.verifyRequest(new LynRequest("POST", "/other/_lyn/rpc", "", h, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2"),
            "mesh-secret-0123456789abcdef0123", 300), "A signature for one path is refused on another");
        ok(!LynService.verifyRequest(new LynRequest("PUT", "/_lyn/rpc", "", h, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2"),
            "mesh-secret-0123456789abcdef0123", 300), "A signature for one method is refused for another");
        ok(LynService.verifyRequest(new LynRequest("POST", "/_lyn/rpc", "", h, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2"),
            "mesh-secret-0123456789abcdef0123", 300), "The signed method + path verifies");
        Map<String, String> v2only = Java8.mapOf("X-Lyn-Service-Ts", ts, "X-Lyn-Service-Sig-V2", LynService.signV2(ts, body, "mesh-secret-0123456789abcdef0123"));
        ok(!LynService.verifyRequest(new LynRequest("POST", "/_lyn/rpc", "", v2only, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2"),
            "mesh-secret-0123456789abcdef0123", 300), "V2 alone (no method/path) is no longer accepted");

        // The client sends V3 for the receiver's RPC path
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final String[] seen = new String[3];
        srv.createContext("/", ex -> {
            seen[0] = ex.getRequestHeaders().getFirst("X-Lyn-Service-Ts");
            seen[1] = ex.getRequestHeaders().getFirst("X-Lyn-Service-Sig-V3");
            seen[2] = new String(Java8.readAllBytes(ex.getRequestBody()), StandardCharsets.UTF_8);
            byte[] resp = "{\"ok\":true,\"result\":1}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, resp.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(resp); }
        });
        srv.start();
        try {
            LynService.register("billing", "http://127.0.0.1:" + srv.getAddress().getPort() + "/billing", "mesh-secret-0123456789abcdef0123");
            LynService.call("billing", "bill", Collections.emptyList());
            eq(LynService.signV3(seen[0], "POST", "/_lyn/rpc", seen[2], "mesh-secret-0123456789abcdef0123"), seen[1],
                "LynService.call signs V3 over POST + the RPC path (a proxy prefix in the base URL doesn't count)");
        } finally {
            srv.stop(0);
        }
    }

    private static final class Probe extends dev.lyn.runtime.LynBase {
        static String attr(String name, Object val) { return _renderAttr(name, val); }
        static Map<String, Object> check(Map<String, Object> data, Map<String, String> rules) { return validate(data, rules); }
    }

    private static Object validationError(Map<String, Object> data, Map<String, String> rules) {
        try {
            Probe.check(data, rules);
            return null;
        } catch (LynErrors.ValidationError e) {
            return e.errors;
        }
    }

    /** H-23 numeric min/max and unknown rules; H-25 srcset on the server. */
    private static void validationAndAttributes() {
        eq(null, validationError(Java8.linkedMap("qty", 5), Java8.stringMap("qty", "required|integer|min:1|max:10")), "5 is within 1..10");
        ok(validationError(Java8.linkedMap("qty", "11"), Java8.stringMap("qty", "integer|max:10")) != null, "11 > max:10 (value, not length)");
        ok(validationError(Java8.linkedMap("qty", 0), Java8.stringMap("qty", "int|min:1")) != null, "0 < min:1 (value, not length)");
        eq(null, validationError(Java8.linkedMap("qty", "100"), Java8.stringMap("qty", "numeric|min:50")), "\"100\" >= 50 numerically");
        ok(validationError(Java8.linkedMap("qty", "abc"), Java8.stringMap("qty", "numeric")) != null, "numeric rejects text");
        eq(null, validationError(Java8.linkedMap("name", "Al"), Java8.stringMap("name", "required|min:2|max:120")), "Strings still use length");
        ok(validationError(Java8.linkedMap("name", "A"), Java8.stringMap("name", "min:2")) != null, "Short strings still fail min");
        try {
            Probe.check(Java8.linkedMap("x", "1"), Java8.stringMap("x", "required|uniqe:users"));
            ok(false, "An unknown rule must not silently pass");
        } catch (IllegalArgumentException expected) {
            ok(expected.getMessage().contains("uniqe:users"), "The unknown rule is named");
        }

        eq(" srcset=\"\"", Probe.attr("srcset", "/a.png 1x, javascript:alert(1) 2x"), "srcset with a script URL is emptied (SSR)");
        eq(" srcset=\"/a.png 1x, /b.png 2x\"", Probe.attr("srcset", "/a.png 1x, /b.png 2x"), "Ordinary srcset kept");
    }

    /** H-30 private files for cache and queue, S3 keys can't use dot segments; H-31 outbound requests don't follow redirects. */
    private static void storageFilesAndOutbound() throws Exception {
        Path base = Files.createTempDirectory("lynj-hard-files-");
        boolean posix = Files.getFileStore(base).supportsFileAttributeView(java.nio.file.attribute.PosixFileAttributeView.class);
        Path cacheDir = base.resolve("cache");
        LynCache.FileStore cache = new LynCache.FileStore(cacheDir);
        cache.put("token", "secret-value", 60);
        Path queueDir = base.resolve("queue");
        LynQueue.Manager mgr = new LynQueue.Manager(queueDir);
        mgr.define("mail", 1, (p, j) -> null);
        mgr.dispatch("mail", Java8.linkedMap("to", "a@b.c"), 0);
        if (posix) {
            eq("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(cacheDir)), "Cache directory is 0700");
            eq("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(queueDir)), "Queue directory is 0700");
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(cacheDir)) {
                for (Path p : ds) eq("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(p)), "Cache file is 0600");
            }
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(queueDir)) {
                for (Path p : ds) eq("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(p)), "Queue file is 0600");
            }
        }

        LynStorage.S3Disk s3 = new LynStorage.S3Disk("bucket", "us-east-1", "https://minio.local/bucket", "AK", "SK");
        for (String key : new String[] { "../other-bucket/secret", "a/./b", "a/../../x", "a\nb" }) {
            try {
                s3.signedUrl(key, "GET", 60);
                ok(false, "S3 key must be refused: " + key);
            } catch (IllegalArgumentException expected) { ok(true, "S3 key refused: " + key.replace("\n", "\\n")); }
        }
        ok(s3.signedUrl("avatars/u1 photo?.png", "GET", 60).contains("/bucket/avatars/u1%20photo%3F.png?"), "Ordinary keys are encoded, never a query");

        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final int[] followed = { 0 };
        srv.createContext("/start", ex -> {
            ex.getResponseHeaders().set("Location", "/elsewhere");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        srv.createContext("/elsewhere", ex -> {
            followed[0]++;
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        srv.start();
        try {
            Java8.HttpResult res = Java8.httpRequest("GET", "http://127.0.0.1:" + srv.getAddress().getPort() + "/start",
                Java8.mapOf("Authorization", "Bearer x"), null, 5000);
            eq(302, res.status, "Outbound requests return the redirect instead of following it");
            eq(0, followed[0], "The redirect target was never contacted");
        } finally {
            srv.stop(0);
        }
    }
}
