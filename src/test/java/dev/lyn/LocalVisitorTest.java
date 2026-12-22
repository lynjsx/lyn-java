package dev.lyn;

import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;
import dev.lyn.cli.LynCli;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Who counts as the developer at this computer. A tunnel (ngrok, cloudflared) or proxy here connects from 127.0.0.1 for
 * visitors anywhere: they must not get Studio, the Admin Console without a password, its quick sign-in, or HMR.
 */
public final class LocalVisitorTest {
    private static int assertions = 0;

    private LocalVisitorTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        reset();
        try {
            addressesAndHosts();
            visitorsOfATunnel();
            quickSignInIsOffWhenSomethingElseDecides();
            quickSessionsStayHere();
            theSignInPageIsHereToo();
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

    /** What a tunnel's visitors send: under its own name, or with the Host rewritten to localhost. */
    private static final String[][] TUNNELS = {
        { "Host", NAME, "X-Forwarded-For", "203.0.113.9", "Origin", "https://" + NAME }, { "Host", "localhost:8080", "X-Forwarded-For", "203.0.113.9" },
        { "Host", "localhost", "X-Forwarded-For", "127.0.0.1, 203.0.113.9" }, { "Host", "localhost", "X-Forwarded-For", "127.0.0.1" }, { "Host", "localhost", "X-Forwarded-For", "2001:db8::7" },
        { "Host", "localhost", "X-Real-IP", "203.0.113.9" }, { "Host", "127.0.0.1:8080", "CF-Connecting-IP", "203.0.113.9" }, { "Host", "localhost", "True-Client-IP", "203.0.113.9" },
        { "Host", "localhost", "X-Client-IP", "203.0.113.9" }, { "Host", "localhost", "X-Cluster-Client-IP", "203.0.113.9" }, { "Host", "localhost", "Fly-Client-IP", "203.0.113.9" },
        { "Host", "localhost", "Fastly-Client-IP", "203.0.113.9" }, { "Host", "localhost", "CF-Ray", "8f1" }, { "Host", "localhost", "Forwarded", "for=\"127.0.0.1:, for=\"203.0.113.9:4711\"" },
        { "Host", "localhost", "Forwarded", "for=127.0.0.1" }, { "Host", "localhost", "X-Forwarded-For", "unknown" }, { "Host", "localhost", "X-Forwarded-Host", NAME },
        { "Host", "localhost", "X-Forwarded-Proto", "https" }, { "Host", "localhost", "X_Forwarded_For", "203.0.113.9" }, { "Host", "localhost", "X.Forwarded.For", "127.0.0.1" },
        { "Host", "localhost", "x-forwarded_for", "127.0.0.1" }, { "Host", "localhost", "X_REAL_IP", "203.0.113.9" }, { "Host", "localhost", "X-AX-Forwarded-For", "127.0.0.1" } };

    private static final String[][] HERE = { { "Host", "localhost:8080", "Origin", "http://localhost:8080", "Sec-Fetch-Site", "same-origin" }, { "Host", "127.0.0.1:8080" }, { "Host", "[::1]:8080" }, { "Host", "app.localhost" } };

    private static LynApp app() throws IOException {
        Path dir = Files.createTempDirectory("lynj-visitor-");
        Files.createDirectories(dir.resolve("ui/pages"));
        Java8.writeString(dir.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<h1>Shop</h1>); }");
        return LynApp.fromDir(dir);
    }

    private static void accounts() {
        LynAuth.registerUsers(Java8.<Map<String, Object>>listOf(Java8.linkedMap("id", 1, "name", "Maya", "email", "maya@example.com", "role", "admin", "password", LynAuth.hashPassword("right", 1000))));
    }

    private static LynResponse send(LynApp app, String path, String body, String peer, String[] headers, String... more) {
        Map<String, String> h = new LinkedHashMap<>(Java8.stringMap("X-Lyn-Studio", "1", "X-Lyn-Admin", "1", "Content-Type", "application/json"));
        for (String[] set : new String[][] { headers, more }) for (int i = 0; i < set.length; i += 2) h.put(set[i], set[i + 1]);
        return app.handle(new LynRequest(body == null ? "GET" : "POST", path, "", h, body == null ? null : body.getBytes(StandardCharsets.UTF_8), peer));
    }

    private static void addressesAndHosts() {
        for (String ip : new String[] { "127.0.0.1", "127.8.9.10", "::1", "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1", " 127.0.0.1 ", "localhost" }) ok(LynApp.isLoopback(ip), ip + " is this computer");
        for (String ip : new String[] { null, "", "128.0.0.1", "10.0.0.1", "0.0.0.0", "::", "::2", "::ffff:10.0.0.1", "2001:db8::1", "127.0.0.1.evil.test", "127.1", "2130706433", "unknown" }) ok(!LynApp.isLoopback(ip), "'" + ip + "' isn't");
        for (String host : new String[] { "localhost", "LOCALHOST:8080", "a.localhost", "127.0.0.1:80", "[::1]", "[::1]:80", "::1" }) ok(LynApp.isLocalHostHeader(host, null), host + " names this computer");
        for (String host : new String[] { "evil.test", "localhost.evil.test", "evillocalhost", "localhost@evil.test", "192.168.1.5", "0.0.0.0", "[2001:db8::1]", "127.0.0.1.evil.test" }) ok(!LynApp.isLocalHostHeader(host, null), host + " doesn't");
    }

    private static void visitorsOfATunnel() throws Exception {
        LynApp app = app();
        String[] closed = { "/_lyn/studio/api/overview", "/_lyn/studio", "/_lyn/admin/api/schema", "/_lyn/admin" };
        for (String[] headers : HERE) for (String path : closed) eq(200, send(app, path, null, "127.0.0.1", headers).status, path + " for " + Arrays.toString(headers));
        // Also with the tunnel's name allowed, as the refusal of an unknown Host suggests
        for (int allowed = 0; allowed < 2; allowed++) {
            if (allowed == 1) {
                LynEnv.set("LYN_STUDIO_HOSTS", NAME + ",myapp.test");
                LynEnv.set("LYN_ADMIN_HOSTS", NAME + ",myapp.test");
            }
            for (String[] headers : TUNNELS) {
                for (String path : closed) eq(403, send(app, path, null, "127.0.0.1", headers).status, path + " for " + Arrays.toString(headers));
                eq(404, send(app, "/_lyn/hmr", null, "127.0.0.1", headers).status, "hot reloads for " + Arrays.toString(headers));
                eq(403, send(app, "/_lyn/studio/api/db/query", "{\"sql\":\"SELECT 1\"}", "127.0.0.1", headers).status, "SQL for " + Arrays.toString(headers));
            }
        }
        for (String path : closed) {
            eq(200, send(app, path, null, "127.0.0.1", new String[] { "Host", "myapp.test" }).status, path + ": a name of the developer's own still works");
            eq(403, send(app, path, null, "192.168.1.20", new String[] { "Host", "localhost", "X-Forwarded-For", "127.0.0.1" }).status, path + ": a header makes nobody local");
        }
        for (String path : new String[] { "/_lyn/studio/api/overview", "/_lyn/admin/api/schema" }) {
            String why = String.valueOf(LynJson.parseObject(send(app, path, null, "127.0.0.1", TUNNELS[1]).body()).get("error"));
            ok(why.contains("came through a proxy or tunnel (it has the header x-forwarded-for): open it at localhost"), "says why: " + why);
        }
        eq(200, send(app, "/", null, "127.0.0.1", TUNNELS[0]).status, "the app itself is open to them");
        app.project().close();
        // A guard decides on its own
        LynApp guarded = app();
        guarded.studio(req -> true, NAME);
        eq(200, send(guarded, "/_lyn/studio/api/overview", null, "127.0.0.1", TUNNELS[0]).status, "with a guard Studio may be open to others");
        guarded.project().close();
        reset();
    }

    private static boolean offered(LynApp app, String[] headers) { return send(app, "/_lyn/admin/login", null, "127.0.0.1", headers).body().contains("maya@example.com"); }

    private static LynResponse quick(LynApp app, String[] headers) { return send(app, "/_lyn/admin/api/dev-login", "{\"id\":\"1\"}", "127.0.0.1", headers); }

    private static void quickSignInIsOffWhenSomethingElseDecides() throws Exception {
        accounts();
        LynApp app = app();
        for (String[] headers : HERE) ok(offered(app, headers) && quick(app, headers).status == 200, "for the developer: " + Arrays.toString(headers));
        LynEnv.set("LYN_ADMIN_HOSTS", NAME + ",myapp.test");
        for (String[] headers : TUNNELS) ok(!offered(app, headers) && quick(app, headers).status == 403, "for nobody else: " + Arrays.toString(headers));
        for (String host : new String[] { "myapp.test", "192.168.1.5", "evil.test" }) ok(!offered(app, new String[] { "Host", host }) && quick(app, new String[] { "Host", host }).status == 403, "nor under another name: " + host);
        for (String[] password : new String[][] { { "LYN_ADMIN_PASSWORD", "supersecret" }, { "LYN_ADMIN_PASSWORD_HASH", LynAuth.hashPassword("supersecret", 1000) } }) {
            LynEnv.set(password[0], password[1]);
            for (String[][] all : new String[][][] { HERE, TUNNELS }) for (String[] headers : all) ok(!offered(app, headers) && quick(app, headers).status == 403, password[0] + " is asked for: " + Arrays.toString(headers));
            LynResponse in = send(app, "/_lyn/admin/api/login", "{\"email\":\"admin\",\"password\":\"supersecret\"}", "127.0.0.1", TUNNELS[0]);
            eq(200, in.status, "the password itself works through a tunnel: " + in.body());
            eq(200, send(app, "/_lyn/admin/api/schema", null, "127.0.0.1", TUNNELS[0], "Cookie", in.headers.get("Set-Cookie").split(";")[0]).status, "and so does the console then");
            LynEnv.unset(password[0]);
        }
        app.project().close();
        reset();
    }

    private static void quickSessionsStayHere() throws Exception {
        accounts();
        LynApp app = app();
        String cookie = quick(app, HERE[0]).headers.get("Set-Cookie").split(";")[0];
        eq(200, send(app, "/_lyn/admin/api/schema", null, "127.0.0.1", HERE[1], "Cookie", cookie).status, "at this computer");
        for (String[] headers : TUNNELS) ok(send(app, "/_lyn/admin/api/schema", null, "127.0.0.1", headers, "Cookie", cookie).status >= 401, "its cookie used elsewhere: " + Arrays.toString(headers));
        eq(403, send(app, "/_lyn/admin/api/schema", null, "192.168.1.20", HERE[0], "Cookie", cookie).status, "from the network");
        LynEnv.set("LYN_ADMIN_PASSWORD", "supersecret");
        eq(401, send(app, "/_lyn/admin/api/schema", null, "127.0.0.1", HERE[0], "Cookie", cookie).status, "a password was set since");
        LynEnv.unset("LYN_ADMIN_PASSWORD");
        // A session that doesn't say how it was made (from before they did) is over
        String name = cookie.substring(0, cookie.indexOf('='));
        String unmarked = LynAuth.signToken(AdminPanel.TOKEN_PURPOSE, Java8.linkedMap("id", 1, "name", "Maya", "email", "maya@example.com", "role", "admin"), 600);
        eq(401, send(app, "/_lyn/admin/api/schema", null, "127.0.0.1", HERE[0], "Cookie", name + "=" + unmarked).status, "without a mark");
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
    private static int raw(InetAddress to, int port, String path, String... headers) throws IOException {
        try (Socket s = new Socket(to, port)) {
            s.setSoTimeout(20_000);
            List<String> lines = new ArrayList<>(Arrays.asList("GET " + path + " HTTP/1.1", "Host: localhost:" + port, "X-Lyn-Studio: 1", "X-Lyn-Admin: 1", "Connection: close"));
            lines.addAll(Arrays.asList(headers));
            s.getOutputStream().write((String.join("\r\n", lines) + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            s.getOutputStream().flush();
            String answer = new String(Java8.readAllBytes(s.getInputStream()), StandardCharsets.UTF_8);
            return answer.startsWith("HTTP/1.1 ") ? Integer.parseInt(answer.substring(9, 12)) : 0;
        }
    }

    /** lynj serve, open to the network with --host=0.0.0.0. */
    private static void realRequests() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        Path dir = Files.createTempDirectory("lynj-visitor-serve-");
        Files.createDirectories(dir.resolve("ui/pages"));
        Java8.writeString(dir.resolve("ui/pages/index.lynj"), "public LynNode Home() { return (<h1>Shop</h1>); }");
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(said, true, "UTF-8");
        Thread server = new Thread(() -> LynCli.run(new String[] { "serve", dir.toString(), "--host=0.0.0.0", "--port=" + port, "--no-worker" }, out, out));
        server.setDaemon(true);
        server.start();
        for (int i = 0; i < 800 && !said.toString("UTF-8").contains("Health:"); i++) Thread.sleep(25);
        InetAddress here = InetAddress.getByName("127.0.0.1");
        try {
            for (String page : new String[] { "/_lyn/studio", "/_lyn/admin" }) ok(said.toString("UTF-8").contains("http://localhost:" + port + page), page + " is shown where it is open: " + said.toString("UTF-8"));
            for (String path : new String[] { "/_lyn/studio/api/overview", "/_lyn/admin/api/schema" }) {
                eq(200, raw(here, port, path), path + " for the developer: " + said.toString("UTF-8"));
                eq(403, raw(here, port, path, "X-Forwarded-For: 203.0.113.9"), path + " through a tunnel");
                for (String name : new String[] { "X_Forwarded_For", "X.Forwarded.For", "x-forwarded_for", "X-FORWARDED-FOR" }) {
                    eq(403, raw(here, port, path, "X-Forwarded-For: 203.0.113.9", name + ": 127.0.0.1"), path + ": " + name + " last");
                    eq(403, raw(here, port, path, name + ": 127.0.0.1", "X-Forwarded-For: 203.0.113.9"), path + ": " + name + " first");
                }
                ok(raw(here, port, path, "X-A: b", " c", "X-Forwarded-For: 203.0.113.9") != 200, path + ": after a folded line");
                ok(raw(here, port, path, "X-A", "X-Forwarded-For: 203.0.113.9") != 200, path + ": after a line without a colon");
                ok(raw(here, port, path, "X-Forwarded-For : 203.0.113.9") != 200, path + ": with a space before the colon");
                ok(raw(here, port, path, "X-Forwarded-For:", " 203.0.113.9") != 200, path + ": with the value on a line of its own");
                for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!nic.isUp() || nic.isLoopback() || nic.isPointToPoint()) continue;
                    for (InetAddress lan : Collections.list(nic.getInetAddresses())) {
                        if (!(lan instanceof Inet4Address)) continue;
                        int status;
                        try { status = raw(lan, port, path, "X-Forwarded-For: 127.0.0.1", "X_Forwarded_For: 127.0.0.1"); } catch (IOException notReachable) { continue; }
                        eq(403, status, path + " from the network, at " + lan.getHostAddress());
                        eq(403, raw(lan, port, path), path + " from the network without a header");
                    }
                }
            }
        } finally {
            server.interrupt();
            server.join(5000);
        }
    }
}
