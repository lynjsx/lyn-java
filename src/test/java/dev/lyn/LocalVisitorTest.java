package dev.lyn;

import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.cli.LynCli;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.integration.ServletAdapter;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Who counts as the developer at this computer. A tunnel (ngrok, cloudflared) or proxy here connects from 127.0.0.1 for
 * visitors anywhere: they must not get Studio, hot reload, the Admin Console without a sign-in, or its quick sign-in.
 */
public final class LocalVisitorTest {
    private static int assertions = 0;

    private LocalVisitorTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        reset();
        try {
            addressesAndHosts();
            headersUnderEveryName();
            studioHotReloadAndTheConsoleStayHere();
            aTrustedProxyMakesNoDeveloper();
            anUnknownAddressIsNotLocal();
            quickSignInIsOnlyForThisComputer();
            quickSignInIsOffWhenSomethingElseDecides();
            quickSessionsStayHere();
            quickSessionsFindAccountsByTheirIdColumn();
            aPasswordKeepsTheHostCheck();
            theSignInPageIsHereToo();
            aHostIsReadWhole();
            realRequests();
        } finally {
            reset();
        }
        return assertions;
    }

    private static void reset() {
        LynEnv.clear();
        LynAuth.reset();
        LynDb.reset();
        Permissions.reset();
        AdminPanel.clearRateLimits();
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private static final String NAME = "abc.example-tunnel.dev";
    private static final String STUDIO = "/_lyn/studio/api/overview", CONSOLE = "/_lyn/admin/api/schema", HMR = "/_lyn/hmr";

    /** What a tunnel's visitors send: under its own name, or with the Host rewritten to localhost, with each kind of header. */
    private static final String[][] TUNNELS = {
        { "Host", NAME, "X-Forwarded-For", "203.0.113.9", "Origin", "https://" + NAME },
        { "Host", "localhost:8080", "X-Forwarded-For", "203.0.113.9" },
        { "Host", "localhost", "X-Forwarded-For", "127.0.0.1, 203.0.113.9" },
        { "Host", "localhost", "X-Forwarded-For", "203.0.113.9:4000, 127.0.0.1" },
        { "Host", "localhost", "X-Forwarded-For", "2001:db8::7" },
        { "Host", "localhost", "X-Real-IP", "203.0.113.9" },
        { "Host", "127.0.0.1:8080", "CF-Connecting-IP", "203.0.113.9" },
        { "Host", "localhost", "True-Client-IP", "203.0.113.9" },
        { "Host", "localhost", "X-Client-IP", "203.0.113.9" },
        { "Host", "localhost", "X-Cluster-Client-IP", "203.0.113.9" },
        { "Host", "localhost", "Fly-Client-IP", "203.0.113.9" },
        { "Host", "localhost", "X-Forwarded-For", "127.0.0.1", "CF-Connecting-IP", "203.0.113.9" },
        { "Host", "localhost", "X-Original-Forwarded-For", "203.0.113.9", "X-Forwarded-For", "127.0.0.1" },
        { "Host", "localhost", "Fastly-Client-IP", "203.0.113.9" },
        { "Host", "localhost", "X_Forwarded_For", "203.0.113.9", "X-Forwarded-For", "127.0.0.1" },
        { "Host", "localhost", "X.Real.IP", "203.0.113.9" },
        { "Host", "localhost", "X-Forwarded-For ", "203.0.113.9" },
        { "Host", "localhost", "X-Forwarded-For", "unknown" },
        { "Host", "localhost", "X-Forwarded-For", "127.0.0.1:80 203.0.113.9" },
        { "Host", "localhost", "X-Forwarded-For", "127.evil.example" },
        { "Host", "localhost", "X-Forwarded-For", "127.1" },
        { "Host", "localhost", "X-Forwarded-For", "\"127.0.0.1" },
        { "Host", "localhost", "X-Forwarded-For", "[::1" },
        { "Host", "localhost", "Forwarded", "for=127.0.0.1, for=\"[2001:db8::7]:4711\";proto=https" },
        { "Host", "localhost", "Forwarded", "For=203.0.113.9;Proto=https" },
        { "Host", "localhost", "Forwarded", "for=_hidden" },
        { "Host", "localhost", "Forwarded", "for=\"127.0.0.1:, for=\"203.0.113.9:4711\";host=\"localhost:8080\"" },
        { "Host", "localhost", "Forwarded", "for=\"[::1], for=\"[2001:db8::7]:4711\"" },
        { "Host", "localhost", "Forwarded", "for=\"127.0.0.1:, for=203.0.113.9" },
        { "Host", "localhost", "Forwarded", "by=\"x, for=203.0.113.9" },
        { "Host", "localhost", "Forwarded", "for=127.0.0.1 for=203.0.113.9;proto=https" },
        { "Host", "localhost", "Forwarded", "for=\"127.0.0.1\"203.0.113.9" },
        { "Host", "localhost", "Forwarded", "proto=http;for=\"\" 203.0.113.9" },
        { "Host", "localhost", "Forwarded", "for=\",\"" },
        { "Host", "localhost", "X-Forwarded-Host", NAME },
        { "Host", "localhost", "X-Forwarded-Host", "localhost, " + NAME },
        { "Host", "localhost", "X-Forwarded-Host", "localhost:80@" + NAME },
        { "Host", "localhost", "X-Forwarded-Host", "[::1]." + NAME },
        { "Host", "localhost", "X-Forwarded-Host", "\"localhost" },
        // Forwarded, read from end to end
        { "Host", "localhost", "Forwarded", "for=127.0.0.1;host=" + NAME },
        { "Host", "localhost", "Forwarded", "proto=https;HOST=\"" + NAME + ":443\"" },
        { "Host", "localhost", "Forwarded", "for=127.0.0.1;host=\"localhost:80@" + NAME + "\"" },
        { "Host", "localhost", "Forwarded", "for=127.0.0.1 x" },
        { "Host", "localhost", "Forwarded", "for=127.0.0.1;proto" },
        { "Host", "localhost", "Forwarded", "proto=https for=203.0.113.9" },
        { "Host", "localhost", "Forwarded", "proto=https for=127.0.0.1" },
        { "Host", "localhost", "Forwarded", "by=\"a\\\", for=203.0.113.9" },
        { "Host", "localhost", "Forwarded", "for=\"\"" },
        { "Host", "localhost", "Forwarded", "for=" },
        { "Host", "localhost", "Forwarded", "nonsense" },
    };

    private static final String[][] HERE = {
        { "Host", "localhost:8080", "Origin", "http://localhost:8080", "Sec-Fetch-Site", "same-origin" },
        { "Host", "127.0.0.1:8080" },
        { "Host", "[::1]:8080" },
        { "Host", "app.localhost" },
        // Behind a proxy on this computer that says so
        { "Host", "localhost:8080", "X-Forwarded-For", "127.0.0.1", "X-Forwarded-Host", "localhost:8080", "X-Forwarded-Proto", "http" },
        { "Host", "localhost", "Forwarded", "for=\"[::1]:4711\";proto=http", "X-Real-IP", "::1", "Via", "1.1 Caddy" },
        { "Host", "localhost", "Forwarded", "for = \"127.0.0.1\" ; proto=http , For=127.0.0.1 ;by=\"203.0.113.1\"" },
        { "Host", "localhost", "X-Forwarded-For", "127.0.0.1, , ::1, ::ffff:127.0.0.1", "X-Forwarded-Host", " , localhost" },
        { "Host", "localhost", "X-Forwarded-For", "", "X-Real-IP", " " },
        { "Host", "localhost:8080", "Forwarded", "for=127.0.0.1;host=localhost:8080;proto=http" },
        { "Host", "localhost", "Forwarded", ";, for=\"\\127.0.0.1\";host=\"[::1]:80\";ext=\"a;b, c\" ;" },
        // Headers that tell nobody's address
        { "Host", "localhost", "Referer", "http://203.0.113.9/", "X-Requested-With", "203.0.113.9" },
    };

    private static LynApp app(String... lynJson) throws IOException { return LynApp.fromDir(project(lynJson)); }

    private static Path project(String... lynJson) throws IOException {
        Path dir = Files.createTempDirectory("lynj-visitor-");
        Files.createDirectories(dir.resolve("ui/pages"));
        Java8.writeString(dir.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<h1>Shop</h1>); }");
        if (lynJson.length > 0) Java8.writeString(dir.resolve("lyn.json"), lynJson[0]);
        return dir;
    }

    private static void accounts() {
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", 1, "name", "Maya", "email", "maya@example.com",
            "role", "admin", "password", LynAuth.hashPassword("right", 1000))));
    }

    private static LynRequest request(String path, String body, String peer, String[] headers, String... more) {
        Map<String, String> h = new LinkedHashMap<>(Java8.stringMap("X-Lyn-Studio", "1", "X-Lyn-Admin", "1", "Content-Type", "application/json"));
        for (String[] set : new String[][] { headers, more }) for (int i = 0; i < set.length; i += 2) h.put(set[i], set[i + 1]);
        return new LynRequest(body == null ? "GET" : "POST", path, "", h, body == null ? null : body.getBytes(StandardCharsets.UTF_8), peer);
    }

    private static LynResponse send(LynApp app, String path, String body, String peer, String[] headers, String... more) {
        return app.handle(request(path, body, peer, headers, more));
    }

    private static int status(LynApp app, String path, String[] headers, String... more) { return send(app, path, null, "127.0.0.1", headers, more).status; }

    private static void addressesAndHosts() {
        for (String ip : new String[] { "127.0.0.1", "127.8.9.10", "::1", "0:0:0:0:0:0:0:1", "[::1]", "::ffff:127.0.0.1", "::FFFF:7f00:1", " 127.0.0.1 ", "localhost" }) {
            ok(LynApp.isLoopback(ip), ip + " is this computer");
        }
        for (String ip : new String[] { null, "", "128.0.0.1", "10.0.0.1", "0.0.0.0", "::", "::2", "::ffff:10.0.0.1", "::127.0.0.1", "2001:db8::1",
            "127.0.0.1.evil.test", "127.evil.example", "::ffff:127.evil.example", "127.1", "2130706433", "0177.0.0.1", "127.0.0.01", "0x7f.0.0.1", "0x7f000001",
            "127.0.0.256", "127.0.0.1/8", "127.0.0.1%lo", "::1%lo0", "::ffff:127.0.0.01", "::ffff:127.1", ":", "1:2", "unknown" }) {
            ok(!LynApp.isLoopback(ip), "'" + ip + "' isn't");
        }
        for (String host : new String[] { "localhost", "LOCALHOST:8080", "localhost.", "a.localhost", "127.0.0.1:80", "[::1]", "[::1]:80", "::1" }) {
            ok(LocalVisitor.isLocalHost(host) && LynApp.isLocalHostHeader(host, null), host + " names this computer");
        }
        for (String host : new String[] { "", ":80", "[]", "[::1", "[::1]evil.test", "[::1].evil.test", "[localhost]", "localhost:80@evil.test", "localhost:80:80", "evil.test", "localhost.evil.test", "evillocalhost", "localhost@evil.test",
            "127.0.0.1:80@evil.test", "evil.test, a.localhost", "192.168.1.5", "0.0.0.0", "[2001:db8::1]", "127.0.0.1.evil.test", "127.evil.example", "127.1", "0177.0.0.1" }) {
            ok(!LocalVisitor.isLocalHost(host) && !LynApp.isLocalHostHeader(host, null), "'" + host + "' doesn't");
        }
        ok(!LocalVisitor.isLocalHost(null), "no Host names nothing");
        ok(LynApp.isLocalHostHeader("DevBox:8084", Collections.singletonList("devbox")), "a name in studio_hosts, with a port");
    }

    private static void headersUnderEveryName() {
        for (String[] headers : TUNNELS) ok(!LocalVisitor.isLocal(request("/", null, "127.0.0.1", headers)), Arrays.toString(headers));
        for (String[] headers : HERE) {
            ok(LocalVisitor.isLocal(request("/", null, "::1", headers)), Arrays.toString(headers));
            for (String peer : new String[] { "192.168.1.20", "2001:db8::1", null, "", "unknown" }) {
                ok(!LocalVisitor.isLocal(request("/", null, peer, headers)), "a header makes nobody local: " + peer + " " + Arrays.toString(headers));
            }
        }
        // The app's own name, passed on by a local proxy
        ok(LocalVisitor.isLocal(request("/", null, "127.0.0.1", new String[] { "Host", "myapp.test", "Forwarded", "for=127.0.0.1;host=myapp.test:443" })), "in Forwarded too");
        for (String host : new String[] { "myapp.test:443", "MYAPP.test", "localhost:8080" }) {
            ok(LocalVisitor.isLocal(request("/", null, "127.0.0.1", new String[] { "Host", "myapp.test", "X-Forwarded-Host", host })), host);
        }
        ok(!LocalVisitor.isLocal(request("/", null, "127.0.0.1", new String[] { "X-Forwarded-Host", NAME })), "a name without a Host to compare it with");
        // The refusal names the first header in a fixed order, not the order they came in
        String why = LocalVisitor.reason(request("/", null, "127.0.0.1", new String[] { "X-Original-Forwarded-For", "198.51.100.2", "X-Real-IP", "198.51.100.1", "X-Forwarded-For", "203.0.113.9" }));
        ok(why.contains("(x-forwarded-for: 203.0.113.9)"), why);
        eq("", LocalVisitor.reason(request("/", null, "127.0.0.1", HERE[4])), "nothing to say about a local proxy");
        StringBuilder nines = new StringBuilder();
        for (int i = 0; i < 5000; i++) nines.append('9');
        ok(LocalVisitor.reason(request("/", null, "127.0.0.1", new String[] { "X-Forwarded-For", nines.toString() })).length() < 400, "a long value is cut");
        Map<String, String> none = new HashMap<>();
        none.put("X-Forwarded-For", null);
        ok(LocalVisitor.isLocal(new LynRequest("GET", "/", "", none, null, "127.0.0.1")), "a header without a value");
    }

    private static void studioHotReloadAndTheConsoleStayHere() throws Exception {
        LynApp app = app();
        for (String[] headers : HERE) for (String path : new String[] { STUDIO, "/_lyn/studio", HMR, CONSOLE, "/_lyn/admin" }) eq(200, status(app, path, headers), path + " for " + Arrays.toString(headers));
        app.project().close();
        // Also with the tunnel's name allowed, as the refusal of an unknown Host suggests
        for (boolean allowed : new boolean[] { false, true }) {
            LynApp to = app(allowed ? "{\"studio_hosts\":[\"" + NAME + "\",\"myapp.test\"]}" : "{}");
            if (allowed) LynEnv.set("LYN_ADMIN_HOSTS", NAME + ",myapp.test");
            for (String[] headers : TUNNELS) {
                for (String path : new String[] { STUDIO, "/_lyn/studio", HMR }) eq(path.equals(HMR) ? 404 : 403, status(to, path, headers), path + " for " + Arrays.toString(headers));
                for (String path : new String[] { CONSOLE, "/_lyn/admin" }) eq(403, status(to, path, headers), path + " for " + Arrays.toString(headers));
                eq(403, send(to, "/_lyn/studio/api/env/reveal", "{\"key\":\"LYN_APP_SECRET\"}", "127.0.0.1", headers).status, "secrets for " + Arrays.toString(headers));
            }
            if (allowed) for (String path : new String[] { STUDIO, HMR, CONSOLE }) {
                eq(200, status(to, path, new String[] { "Host", "myapp.test" }), path + ": a name of the developer's own still works");
                eq(200, status(to, path, new String[] { "Host", "myapp.test", "X-Forwarded-For", "127.0.0.1", "X-Forwarded-Host", "myapp.test" }), path + ": also behind a local proxy");
            }
            eq(200, status(to, "/", TUNNELS[0]), "the app itself is open to them");
            String why = String.valueOf(LynJson.parseObject(send(to, CONSOLE, null, "127.0.0.1", TUNNELS[1]).body()).get("error"));
            ok(why.contains("came through a proxy or tunnel (x-forwarded-for: 203.0.113.9): open it at localhost"), "says why: " + why);
            to.project().close();
        }
        // The documented way to open Studio to others still does
        LynApp open = app("{\"studio_remote\":true}");
        eq(200, status(open, STUDIO, TUNNELS[0]), "studio_remote");
        eq(404, status(open, HMR, TUNNELS[0]), "which is about Studio only");
        open.project().close();
        reset();
    }

    /** trusted_proxies says whose X-Forwarded-For names the client. Who the developer is starts from the connection. */
    private static void aTrustedProxyMakesNoDeveloper() throws Exception {
        accounts();
        LynApp app = app("{\"trusted_proxies\":[\"192.168.0.0/16\",\"127.0.0.1\"]}");
        for (String claimed : new String[] { "127.0.0.1", "::1", "127.0.0.1, 127.0.0.1" }) {
            String[] headers = { "Host", "localhost", "X-Forwarded-For", claimed, "X-Real-IP", "127.0.0.1" };
            LynRequest req = request(STUDIO, null, "192.168.1.20", headers);
            eq(403, app.handle(req).status, "Studio for a trusted proxy that writes " + claimed);
            ok(LynApp.isLoopback(req.clientIp()) && req.remoteAddr.equals("192.168.1.20"), "(the client's address does come from the header)");
            eq(404, send(app, HMR, null, "192.168.1.20", headers).status, "hot reload");
            eq(403, send(app, "/_lyn/admin/api/dev-login", "{\"id\":\"1\"}", "192.168.1.20", headers).status, "quick sign-in");
        }
        app.project().close();
        reset();
    }

    /** A servlet container that knows no address (a Unix socket: something is in front of it) doesn't make a developer. */
    private static void anUnknownAddressIsNotLocal() throws Exception {
        LynApp app = app();
        eq("", request("/", null, null, HERE[0]).remoteAddr, "nobody's address");
        for (String peer : new String[] { null, "", "unknown" }) {
            eq(403, send(app, STUDIO, null, peer, HERE[0]).status, "Studio for '" + peer + "'");
            eq(404, send(app, HMR, null, peer, HERE[0]).status, "hot reload for '" + peer + "'");
            eq(403, send(app, CONSOLE, null, peer, HERE[0]).status, "the console for '" + peer + "'");
            eq(200, send(app, "/", null, peer, HERE[0]).status, "the app for '" + peer + "'");
        }
        for (String peer : new String[] { null, "127.0.0.1" }) {
            FakeResponse res = new FakeResponse();
            ServletAdapter.dispatch(app, new FakeRequest(peer), res, null);
            eq(peer == null ? 403 : 200, res.status, "through the servlet adapter, from " + peer);
        }
        app.project().close();
    }

    public static final class FakeRequest {
        private final String peer;
        FakeRequest(String peer) { this.peer = peer; }
        public String getMethod() { return "GET"; }
        public String getRequestURI() { return STUDIO; }
        public String getQueryString() { return null; }
        public String getRemoteAddr() { return peer; }
        public Enumeration<String> getHeaderNames() { return Collections.enumeration(Collections.singletonList("Host")); }
        public String getHeader(String name) { return "localhost"; }
        public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
    }

    public static final class FakeResponse {
        int status;
        public void setStatus(int s) { status = s; }
        public void setHeader(String name, String value) {}
        public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
    }

    private static final String OFFER = "\"devAccounts\":[{", ELSEWHERE = "\"openAtLocalhost\":true";

    private static String signInPage(LynApp app, String[] headers) { return send(app, "/_lyn/admin/login", null, "127.0.0.1", headers).body(); }

    private static boolean offered(LynApp app, String[] headers) {
        String page = signInPage(app, headers);
        return page.contains("maya@example.com") || page.contains(OFFER);
    }

    private static LynResponse quick(LynApp app, String[] headers) { return send(app, "/_lyn/admin/api/dev-login", "{\"id\":\"1\"}", "127.0.0.1", headers); }

    private static void refused(LynApp app, String[] headers, String why) {
        LynResponse res = quick(app, headers);
        ok(!offered(app, headers) && res.status == 403 && res.header("Set-Cookie") == null, why + ": " + Arrays.toString(headers) + " " + res.status);
    }

    private static void quickSignInIsOnlyForThisComputer() throws Exception {
        accounts();
        LynApp app = app();
        for (String[] headers : HERE) ok(offered(app, headers) && quick(app, headers).status == 200, "for the developer: " + Arrays.toString(headers));
        for (String[] headers : TUNNELS) refused(app, headers, "for nobody else");
        LynEnv.set("LYN_ADMIN_HOSTS", NAME + ",myapp.test");
        for (String[] headers : TUNNELS) refused(app, headers, "nor with the tunnel's name allowed");
        for (String host : new String[] { NAME, "myapp.test", "192.168.1.5", "evil.test", "127.evil.example" }) refused(app, new String[] { "Host", host }, "nor under another name");
        refused(app, new String[0], "nor without a Host");
        // The developer at a name of their own reads where it works; a tunnel's visitors don't
        ok(signInPage(app, new String[] { "Host", "myapp.test" }).contains(ELSEWHERE), "says where it works");
        ok(!signInPage(app, TUNNELS[0]).contains(ELSEWHERE) && !signInPage(app, HERE[0]).contains(ELSEWHERE), "only there");
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", 2, "name", "Ben", "email", "ben@example.com", "role", "member")));
        ok(!signInPage(app, new String[] { "Host", "myapp.test" }).contains(ELSEWHERE), "and only when there is an administrator to pick");
        app.project().close();
        reset();
    }

    private static void quickSignInIsOffWhenSomethingElseDecides() throws Exception {
        accounts();
        LynApp app = app();
        LynEnv.set("LYN_ADMIN_HOSTS", NAME);
        for (String[] password : new String[][] { { "LYN_ADMIN_PASSWORD", "supersecret" }, { "LYN_ADMIN_PASSWORD_HASH", LynAuth.hashPassword("supersecret", 1000) } }) {
            LynEnv.set(password[0], password[1]);
            for (String[][] all : new String[][][] { HERE, TUNNELS }) for (String[] headers : all) refused(app, headers, password[0] + " is asked for");
            // The password itself works through the tunnel
            LynResponse in = send(app, "/_lyn/admin/api/login", "{\"email\":\"admin\",\"password\":\"supersecret\"}", "127.0.0.1", TUNNELS[0]);
            eq(200, in.status, password[0] + " through a tunnel: " + in.body());
            eq(200, status(app, CONSOLE, TUNNELS[0], "Cookie", cookieOf(in)), "and so does the console then");
            LynEnv.unset(password[0]);
        }
        eq(200, quick(app, HERE[0]).status, "(and is back without one)");
        for (AdminPanel.Config rule : new AdminPanel.Config[] { AdminPanel.config().guard(r -> true), AdminPanel.config().ability("console"), AdminPanel.config().authenticate((id, pw, r) -> null) }) {
            app.admin(rule.allowLoopbackDev(true));
            refused(app, HERE[0], "next to a guard, an ability or an authenticator");
        }
        app.project().close();
        LynApp off = app("{\"dev\":false}");
        off.admin();
        refused(off, HERE[0], "with \"dev\": false");
        off.project().close();
        reset();
    }

    private static String cookieOf(LynResponse res) { return res.header("Set-Cookie").split(";")[0]; }

    private static void quickSessionsStayHere() throws Exception {
        accounts();
        LynApp app = app();
        String cookie = cookieOf(quick(app, HERE[0]));
        for (String[] headers : HERE) eq(200, status(app, CONSOLE, headers, "Cookie", cookie), "at this computer: " + Arrays.toString(headers));
        LynEnv.set("LYN_ADMIN_HOSTS", NAME);
        for (String[] headers : TUNNELS) {
            eq(403, status(app, CONSOLE, headers, "Cookie", cookie), "its cookie used elsewhere: " + Arrays.toString(headers));
            eq(null, app.adminPanel().resolveAdminSessionUser(request("/", null, "127.0.0.1", headers, "Cookie", cookie)), "nor is it anybody in the app: " + Arrays.toString(headers));
        }
        eq(403, send(app, CONSOLE, null, "192.168.1.20", HERE[0], "Cookie", cookie).status, "from the network");
        eq(401, status(app, CONSOLE, new String[] { "Host", NAME }, "Cookie", cookie), "under another name");
        LynEnv.set("LYN_ADMIN_PASSWORD", "supersecret");
        eq(401, status(app, CONSOLE, HERE[0], "Cookie", cookie), "a password was set since");
        LynEnv.unset("LYN_ADMIN_PASSWORD");
        eq(200, status(app, CONSOLE, HERE[0], "Cookie", cookie), "(and is no more)");
        // A session that doesn't say how it was made, or for which account, is over
        String name = cookie.substring(0, cookie.indexOf('='));
        for (String src : new String[] { null, "dev" }) {
            String old = LynAuth.signToken(AdminPanel.TOKEN_PURPOSE, Java8.linkedMap("id", 1, "name", "Maya", "email", "maya@example.com", "role", "admin", "_src", src), 600);
            eq(401, status(app, CONSOLE, HERE[0], "Cookie", name + "=" + old), "an older session, marked " + src);
        }
        // Signed in with the account's password, the same administrator may be anywhere
        String signedIn = cookieOf(send(app, "/_lyn/admin/api/login", "{\"email\":\"maya@example.com\",\"password\":\"right\"}", "127.0.0.1", HERE[0]));
        eq(403, status(app, CONSOLE, TUNNELS[0], "Cookie", signedIn), "the console of an app without a rule is this computer's, whatever the session");
        // The account is looked up again each time
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", 1, "name", "Maya", "email", "maya@example.com", "role", "member")));
        eq(401, status(app, CONSOLE, HERE[0], "Cookie", cookie), "no administrator any more");
        app.project().close();
        reset();
    }

    private static void quickSessionsFindAccountsByTheirIdColumn() throws Exception {
        LynAuth.setTableConfig("staff", "staff_no", "password");
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("staff_no", "S-7", "name", "Maya", "email", "maya@example.com", "role", "owner")));
        LynApp app = app();
        LynResponse in = send(app, "/_lyn/admin/api/dev-login", "{\"id\":\"S-7\"}", "127.0.0.1", HERE[0]);
        eq(200, in.status, in.body());
        eq(200, status(app, CONSOLE, HERE[0], "Cookie", cookieOf(in)), "an account whose id has another name");
        app.project().close();
        reset();
    }

    /** DNS rebinding: another site's page reaches 127.0.0.1 under its own name. A password doesn't open the dev server to it. */
    private static void aPasswordKeepsTheHostCheck() throws Exception {
        LynApp app = app();
        LynEnv.set("LYN_ADMIN_PASSWORD", "supersecret");
        LynResponse foreign = send(app, "/_lyn/admin/login", null, "127.0.0.1", new String[] { "Host", "evil.test" });
        eq(403, foreign.status, "in development");
        ok(foreign.body().contains("LYN_ADMIN_HOSTS=evil.test"), "says what to add: " + foreign.body());
        LynEnv.set("LYN_ADMIN_HOSTS", "myapp.test");
        for (String host : new String[] { "myapp.test", "localhost:8084", "127.0.0.1", "[::1]" }) eq(200, status(app, "/_lyn/admin/login", new String[] { "Host", host }), host);
        eq(403, status(app, "/_lyn/admin/login", new String[] { "Host", "evil.test" }), "with another name allowed");
        app.project().close();
        // As before: production without an allowed name, and a rule in the app's code
        LynEnv.unset("LYN_ADMIN_HOSTS");
        LynEnv.set("LYN_APP_SECRET", "0123456789abcdef0123456789abcdef");
        LynApp prod = app("{\"dev\":false}");
        prod.admin();
        eq(200, status(prod, "/_lyn/admin/login", new String[] { "Host", "shop.example" }), "with \"dev\": false");
        prod.project().close();
        LynApp ruled = app();
        ruled.admin(AdminPanel.config().ability("console"));
        eq(200, status(ruled, "/_lyn/admin/login", new String[] { "Host", "shop.example" }), "next to an ability");
        ruled.project().close();
        reset();
    }

    /** What is in front of an @, or in brackets, isn't the name a browser connects to: also not a name the app allows. */
    private static void aHostIsReadWhole() throws Exception {
        LynApp app = app("{\"studio_hosts\":[\"myapp.test\"]}");
        LynEnv.set("LYN_STUDIO_HOSTS", "other.test");
        LynEnv.set("LYN_ADMIN_HOSTS", "myapp.test,other.test");
        for (String host : new String[] { "myapp.test:80@evil.test", "[myapp.test].evil.test", "[myapp.test]", "[::1].evil.test", "localhost:80@evil.test", "evil.test, a.localhost", "evil.test:80:80", "[other.test]" }) {
            for (String path : new String[] { STUDIO, HMR, CONSOLE, "/_lyn/admin/login" }) eq(path.equals(HMR) ? 404 : 403, status(app, path, new String[] { "Host", host }), path + " at " + host);
        }
        for (String host : new String[] { "myapp.test", "MyApp.test:8080", "myapp.test." }) for (String path : new String[] { STUDIO, HMR, CONSOLE }) eq(200, status(app, path, new String[] { "Host", host }), path + " at " + host);
        for (String ip : new String[] { "192.168.1.5:8080", "[2001:db8::1]:80" }) eq(200, status(app, CONSOLE, new String[] { "Host", ip }), "an address of this computer's own, at " + ip);
        app.project().close();
        reset();
    }

    private static final String AT_LOCALHOST = "\"openAtLocalhost\":true";

    /** While nothing says who may come in, nobody elsewhere gets the sign-in page or tries passwords, whatever accounts there are. */
    private static void theSignInPageIsHereToo() throws Exception {
        LynApp app = app();
        LynEnv.set("LYN_ADMIN_HOSTS", NAME + ",myapp.test");
        String[] named = { "Host", "myapp.test" };
        ok(!send(app, "/_lyn/admin/login", null, "127.0.0.1", named).body().contains(AT_LOCALHOST), "without accounts there is no quick sign-in anywhere");
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", 2, "name", "Ben", "email", "ben@example.com", "role", "member", "password", LynAuth.hashPassword("right", 1000))));
        ok(!send(app, "/_lyn/admin/login", null, "127.0.0.1", named).body().contains(AT_LOCALHOST), "nor without an administrator");
        accounts();
        String right = "{\"email\":\"maya@example.com\",\"password\":\"right\"}";
        for (String[] headers : TUNNELS) {
            for (String path : new String[] { "/_lyn/admin", "/_lyn/admin/login", "/_lyn/admin/api/schema" }) eq(403, send(app, path, null, "127.0.0.1", headers).status, path + " for " + Arrays.toString(headers));
            LynResponse in = send(app, "/_lyn/admin/api/login", right, "127.0.0.1", headers);
            ok(in.status == 403 && in.headers.get("Set-Cookie") == null, "even the right password for " + Arrays.toString(headers) + ": " + in.body());
        }
        for (String[] headers : HERE) {
            String page = send(app, "/_lyn/admin/login", null, "127.0.0.1", headers).body();
            ok(page.contains("\"devAccounts\":[{\"id\":\"1\"") && !page.contains(AT_LOCALHOST), "the list itself at " + headers[1]);
        }
        String page = send(app, "/_lyn/admin/login", null, "127.0.0.1", named).body();
        ok(page.contains("{\"studioUrl\":\"/_lyn/studio\",\"devAccounts\":[]," + AT_LOCALHOST + "}") && !page.contains("maya@example.com"), "the developer at a name of their own reads where it works");
        eq(200, send(app, "/_lyn/admin/api/login", right, "127.0.0.1", named).status, "and signs in there with the password");
        LynEnv.set("LYN_ADMIN_PASSWORD", "supersecret");
        for (String[] headers : new String[][] { named, TUNNELS[0] }) {
            LynResponse asked = send(app, "/_lyn/admin/login", null, "127.0.0.1", headers);
            ok(asked.status == 200 && !asked.body().contains(AT_LOCALHOST) && asked.body().contains("\"devAccounts\":[]"), "a password decides now: " + Arrays.toString(headers));
        }
        app.project().close();
        reset();
    }

    // ---------------------------------------------------------------------------------------------

    /** Header lines as they are, over a socket: what the server makes of them is part of the answer. */
    private static String raw(InetAddress to, int port, String request, String body, String... headers) throws IOException {
        try (Socket s = new Socket(to, port)) {
            s.setSoTimeout(20_000);
            List<String> lines = new ArrayList<>(Arrays.asList(request + " HTTP/1.1", "Host: localhost:" + port, "X-Lyn-Studio: 1", "X-Lyn-Admin: 1", "Connection: close"));
            if (body != null) lines.addAll(Arrays.asList("Content-Type: application/json", "Content-Length: " + body.length()));
            lines.addAll(Arrays.asList(headers));
            s.getOutputStream().write((String.join("\r\n", lines) + "\r\n\r\n" + (body == null ? "" : body)).getBytes(StandardCharsets.ISO_8859_1));
            s.getOutputStream().flush();
            // (a hot reload stream has no end: its first line is enough)
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder head = new StringBuilder();
            for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) head.append(line).append('\n');
            return head.toString();
        }
    }

    private static int code(String head) { return head.startsWith("HTTP/1.1 ") ? Integer.parseInt(head.substring(9, 12)) : 0; }

    private static int get(InetAddress to, int port, String path, String... headers) throws IOException { return code(raw(to, port, "GET " + path, null, headers)); }

    /** lynj serve, open to the network with --host=0.0.0.0. */
    private static void realRequests() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        Path dir = project("{\"bootstrap\":\"dev.lyn.compiled.AppSetup\",\"trusted_proxies\":[\"0.0.0.0/0\"]}");
        Files.createDirectories(dir.resolve("src"));
        Java8.writeString(dir.resolve("src/AppSetup.java"), "package dev.lyn.compiled;\npublic class AppSetup {\n  public static void configure(dev.lyn.http.LynApp app) {\n"
            + "    dev.lyn.auth.LynAuth.registerUsers(java.util.Collections.<java.util.Map<String, Object>>singletonList(dev.lyn.util.Java8.linkedMap("
            + "\"id\", 1, \"name\", \"Maya\", \"email\", \"maya@example.com\", \"role\", \"admin\")));\n  }\n}\n");
        LynEnv.set("LYN_ADMIN_HOSTS", NAME);
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(said, true, "UTF-8");
        Thread server = new Thread(() -> LynCli.run(new String[] { "serve", dir.toString(), "--host=0.0.0.0", "--port=" + port, "--no-worker" }, out, out));
        server.setDaemon(true);
        server.start();
        for (int i = 0; i < 1600 && server.isAlive() && !said.toString("UTF-8").contains("Health:"); i++) Thread.sleep(25);
        InetAddress here = InetAddress.getByName("127.0.0.1");
        String stream = "Accept: text/event-stream", pick = "{\"id\":\"1\"}", devLogin = "POST /_lyn/admin/api/dev-login";
        try {
            eq(200, get(here, port, STUDIO), "Studio for the developer: " + said.toString("UTF-8"));
            for (String page : new String[] { "/_lyn/studio", "/_lyn/admin" }) ok(said.toString("UTF-8").contains("http://localhost:" + port + page), page + " is shown where it is open");
            eq(200, get(here, port, HMR), "hot reload, asked for its state");
            eq(200, get(here, port, HMR, stream), "hot reload, as a stream");
            eq(200, get(here, port, STUDIO, "X-Forwarded-For: 127.0.0.1", "X-Forwarded-Host: localhost:" + port), "behind a local proxy");
            for (String line : new String[] { "X-Forwarded-For: 203.0.113.9", "X-Real-IP: 203.0.113.9", "CF-Connecting-IP: 203.0.113.9", "True-Client-IP: 203.0.113.9",
                "X-Client-IP: 203.0.113.9", "Forwarded: for=203.0.113.9", "X-Forwarded-Host: " + NAME }) {
                eq(403, get(here, port, STUDIO, line), "Studio with " + line);
                eq(404, get(here, port, HMR, line), "hot reload with " + line);
                eq(404, get(here, port, HMR, stream, line), "the stream with " + line);
                String in = raw(here, port, devLogin, pick, line);
                ok(code(in) == 403 && !in.toLowerCase(Locale.ROOT).contains("set-cookie"), "quick sign-in with " + line + ": " + in);
            }
            for (String name : new String[] { "X_Forwarded_For", "X.Forwarded.For", "x-forwarded_for", "X-FORWARDED-FOR", "X-Forwarded-For" }) {
                eq(403, get(here, port, STUDIO, "X-Forwarded-For: 203.0.113.9", name + ": 127.0.0.1"), name + " last");
                eq(403, get(here, port, STUDIO, name + ": 127.0.0.1", "X-Forwarded-For: 203.0.113.9"), name + " first");
                eq(403, get(here, port, STUDIO, "X-Forwarded-For: 127.0.0.1", name + ": 203.0.113.9"), name + " tells");
            }
            ok(get(here, port, STUDIO, "X-A: b", " c", "X-Forwarded-For: 203.0.113.9") != 200, "after a folded line");
            ok(get(here, port, STUDIO, "X-A", "X-Forwarded-For: 203.0.113.9") != 200, "after a line without a colon");
            ok(get(here, port, STUDIO, "X-Forwarded-For : 203.0.113.9") != 200, "with a space before the colon");
            ok(get(here, port, STUDIO, "X-Forwarded-For:", " 203.0.113.9") != 200, "with the value on a line of its own");

            String in = raw(here, port, devLogin, pick);
            eq(200, code(in), "quick sign-in for the developer: " + in);
            String cookie = null;
            for (String line : in.split("\n")) if (line.toLowerCase(Locale.ROOT).startsWith("set-cookie:")) cookie = "Cookie:" + line.substring(11).split(";")[0];
            eq(200, get(here, port, CONSOLE, cookie), "the console then");
            eq(403, get(here, port, CONSOLE, cookie, "CF-Connecting-IP: 203.0.113.9"), "its cookie through a tunnel");

            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isPointToPoint()) continue;
                for (InetAddress lan : Collections.list(nic.getInetAddresses())) {
                    if (!(lan instanceof Inet4Address)) continue;
                    try { get(lan, port, "/"); } catch (IOException notReachable) { continue; }
                    for (String[] claim : new String[][] { {}, { "X-Forwarded-For: 127.0.0.1", "X-Real-IP: 127.0.0.1", "Forwarded: for=127.0.0.1" } }) {
                        String from = " from the network (" + claim.length + " headers)";
                        eq(403, get(lan, port, STUDIO, claim), "Studio" + from);
                        eq(404, get(lan, port, HMR, claim), "hot reload" + from);
                        eq(403, code(raw(lan, port, devLogin, pick, claim)), "quick sign-in" + from);
                    }
                }
            }
        } finally {
            server.interrupt();
            server.join(5000);
        }
    }
}
