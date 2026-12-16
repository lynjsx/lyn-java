import dev.lyn.LynConfig;
import dev.lyn.LynErrors;
import dev.lyn.auth.LynAuth;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;
import dev.lyn.service.LynService;
import dev.lyn.storage.LynStorage;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Feedback #2 probes. Each line prints [VULNERABLE] or [ok]. Run from the repo root after compiling the sources:
 *   javac -d /tmp/lj $(find src/main/java -name '*.java') && cp runtime/dist/* /tmp/lj/dev/lyn/runtime/dist/
 *   javac -cp /tmp/lj -d /tmp/lj feedback/probes/Probe2.java && java -cp /tmp/lj Probe2
 */
public final class Probe2 {
    static void report(String name, boolean vulnerable, String detail) {
        System.out.println((vulnerable ? "[VULNERABLE] " : "[ok] ") + name + (detail == null ? "" : " — " + detail));
    }

    static LynResponse send(LynApp app, String method, String path, String ip, Map<String, String> headers, byte[] body) {
        String p = path, q = "";
        int qi = path.indexOf('?');
        if (qi >= 0) { p = path.substring(0, qi); q = path.substring(qi + 1); }
        return app.handle(new LynRequest(method, p, q, headers, body, ip));
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("lynj-probe2-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"navigation\":\"mpa\"}");
        Java8.writeString(tmp.resolve("ui/api/fns.lynj"), String.join("\n",
            "public Map<String, Object> echoInt(int n) { return mapOf(\"n\", n); }",
            "@Route(value = \"/api/delete\", methods = {\"POST\"})",
            "public Map<String, Object> deleteEp() { return mapOf(\"deleted\", true); }"));

        // 1–2: Studio (dev mode is the default) behind DNS rebinding / a same-host reverse proxy
        LynApp dev = LynApp.fromDir(tmp);
        LynResponse r = send(dev, "GET", "/_lyn/studio/api/overview", "127.0.0.1",
            Java8.mapOf("Host", "attacker.example:8084", "Sec-Fetch-Site", "same-origin"), null);
        report("studio-dns-rebinding", r.status == 200, "Host: attacker.example from 127.0.0.1 -> " + r.status);
        r = send(dev, "GET", "/_lyn/studio/api/overview", "127.0.0.1",
            Java8.mapOf("Host", "app.example.com", "X-Forwarded-For", "203.0.113.9"), null);
        report("studio-behind-proxy", r.status == 200, "X-Forwarded-For from a local proxy -> " + r.status);

        // 3: fixed development secret whenever LYN_ENV isn't "production" (e.g. lynj serve --prod)
        LynAuth.setSecret(null);
        String b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(
            "{\"id\":1,\"role\":\"admin\",\"_exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        String forged = b64 + "." + LynAuth.hmacHex(b64, "lyn-dev-secret-change-in-production");
        Map<String, Object> sess = null;
        try { sess = LynAuth.decodeSession(forged); } catch (Exception ignored) {}
        report("forged-session-dev-secret", sess != null, sess == null ? "refused" : "decoded " + sess);

        // 4: mass assignment through Model.create (identifier characters are silently stripped)
        try {
            LynDb.reset();
            Path dbFile = Files.createTempDirectory("lynj-probe-db-").resolve("p.sqlite");
            LynDb.register("default", () -> new LynDb.Conn(dbFile.toString(), false, null));
            new LynDb.Migrator().run(Java8.stringMap("001", "CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, is_admin INTEGER DEFAULT 0);"));
            LynDb.Model users = new LynDb.Model("users", null);
            Map<String, Object> row = users.create(Java8.linkedMap("name", "eve", "is_admin;--", 1));
            report("mass-assignment", row != null && Integer.valueOf(1).equals(((Number) row.get("is_admin")).intValue()), "row=" + row);
        } catch (Exception e) {
            report("mass-assignment", false, "refused: " + e.getMessage());
        }

        // 5: queue progress (with results) readable by anyone over /_lyn/live
        LiveHub.resetGlobal();
        LynApp prod = LynApp.fromDir(tmp);
        prod.config().dev = false;
        LynQueue.reset();
        LynQueue.define("export", 1, (p, j) -> Java8.linkedMap("download", "https://files.example/private/report-42.csv"));
        LynQueue.dispatch("export", Java8.linkedMap("user", 42));
        LynQueue.workAll();
        String jobs = send(prod, "GET", "/_lyn/live?channels=jobs", "203.0.113.9", Collections.<String, String>emptyMap(), null).body();
        String leakedId = null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"id\":\"(job_[0-9a-f]+)\"").matcher(jobs);
        if (m.find()) leakedId = m.group(1);
        String job = leakedId == null ? "" : send(prod, "GET", "/_lyn/live?channels=job:" + leakedId, "203.0.113.9", Collections.<String, String>emptyMap(), null).body();
        report("queue-live-leak", job.contains("report-42.csv"), leakedId == null ? "jobs channel refused" : "anonymous read of " + leakedId + " result");

        // 6–7: lowercase on* / srcdoc attributes with expression values (a page that renders them, if it compiles)
        Path attrDir = Files.createTempDirectory("lynj-probe2-attr-");
        Files.createDirectories(attrDir.resolve("ui/pages"));
        Java8.writeString(attrDir.resolve("lyn.json"), "{\"dev\":false,\"navigation\":\"mpa\"}");
        Java8.writeString(attrDir.resolve("ui/pages/attr.lynj"),
            "public LynNode AttrPage() { String u = Page.query(\"u\"); return (<div><a onclick={u}>x</a><iframe srcdoc={u}></iframe></div>); }");
        try {
            LynApp attrApp = LynApp.fromDir(attrDir);
            LynResponse attr = send(attrApp, "GET", "/attr?u=alert(document.domain)", "203.0.113.9", Collections.<String, String>emptyMap(), null);
            report("onclick-expression-attr", attr.body().contains("onclick=\"alert(document.domain)\""), null);
            LynResponse attr2 = send(attrApp, "GET", "/attr?u=%3Cscript%3Ealert(1)%3C%2Fscript%3E", "203.0.113.9", Collections.<String, String>emptyMap(), null);
            report("srcdoc-expression-attr", attr2.body().contains("srcdoc=\"&lt;script&gt;"), null);
        } catch (LynErrors.CompileError ce) {
            report("onclick-expression-attr", false, "compile error: " + ce.rawMessage);
        }
        for (String[] c : new String[][] { { "onclick", "<a onclick={u}>x</a>" }, { "srcdoc", "<iframe srcdoc={u}></iframe>" } }) {
            try {
                FileCompiler.compileSource("public LynNode X() { String u = \"\"; return (" + c[1] + "); }", "x.lynj", "F_probe_" + c[0]);
                report(c[0] + "-compiles", true, "no compile error");
            } catch (LynErrors.CompileError ce) {
                report(c[0] + "-compiles", false, ce.rawMessage);
            }
        }

        // 8: JSON nesting depth
        StringBuilder deep = new StringBuilder("{\"fn\":\"echoInt\",\"args\":[");
        for (int i = 0; i < 200_000; i++) deep.append('[');
        Map<String, String> rpcH = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1");
        long t0 = System.nanoTime();
        LynResponse dj = send(prod, "POST", "/_lyn/rpc", "203.0.113.9", rpcH, deep.toString().getBytes(StandardCharsets.UTF_8));
        report("json-depth", dj.status == 500, "status " + dj.status + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        LynResponse trail = send(prod, "POST", "/_lyn/rpc", "203.0.113.9", rpcH, "{\"fn\":\"echoInt\",\"args\":[1]} trailing garbage".getBytes(StandardCharsets.UTF_8));
        report("json-trailing-garbage", trail.status == 200, "status " + trail.status);

        // 9: argument coercion
        LynResponse bad = send(prod, "POST", "/_lyn/rpc", "203.0.113.9", rpcH, "{\"fn\":\"echoInt\",\"args\":[\"abc\"]}".getBytes(StandardCharsets.UTF_8));
        report("rpc-bad-arg-500", bad.status == 500, "status " + bad.status);
        LynResponse wrap = send(prod, "POST", "/_lyn/rpc", "203.0.113.9", rpcH, "{\"fn\":\"echoInt\",\"args\":[4294967297]}".getBytes(StandardCharsets.UTF_8));
        report("rpc-int-overflow", wrap.body().contains("\"n\":1"), wrap.body());

        // 10: endpoint CSRF without Sec-Fetch-Site (Origin only)
        LynResponse csrf = send(prod, "POST", "/api/delete", "203.0.113.9",
            Java8.mapOf("Host", "app.example.com", "Origin", "https://evil.example", "Content-Type", "application/x-www-form-urlencoded"), "a=1".getBytes(StandardCharsets.UTF_8));
        report("endpoint-csrf-origin-only", csrf.status == 200, "status " + csrf.status);

        // 11: uploads — declared type trusted, .html kept
        UploadedFile up = new UploadedFile("avatar", "me.html", "image/png", "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        boolean hasDetect = false;
        try { UploadedFile.class.getMethod("detectedType"); hasDetect = true; } catch (NoSuchMethodException ignored) {}
        report("upload-type-trusted", !hasDetect && up.safeFilename().endsWith(".html"), "safeFilename=" + up.safeFilename() + ", contentType=" + up.contentType);

        // 12: Studio env redaction
        Path envFile = Files.createTempFile("lynj-env-", ".env");
        Java8.writeString(envFile, "SPRING_DATASOURCE_URL=postgres://app:hunter2@db/app\nLYN_DB_PASS=hunter3\n");
        LynEnv.load(envFile, true);
        String ov = send(dev, "GET", "/_lyn/studio/api/overview", "127.0.0.1", Java8.mapOf("Host", "localhost:8084"), null).body();
        report("studio-env-redaction", ov.contains("hunter2") || ov.contains("hunter3"), null);
        LynEnv.clear();

        // 13: service request replay inside the skew window
        String body = "{\"fn\":\"echoInt\",\"args\":[1]}";
        String ts = String.valueOf(System.currentTimeMillis() / 1000L);
        Map<String, String> sh = Java8.mapOf("X-Lyn-Service-Ts", ts, "X-Lyn-Service-Sig-V2", LynService.signV2(ts, body, "k"));
        LynRequest a1 = new LynRequest("POST", "/_lyn/rpc", "", sh, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2");
        LynRequest a2 = new LynRequest("POST", "/_lyn/rpc", "", sh, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2");
        boolean first = LynService.verifyRequest(a1, "k", 300), second = LynService.verifyRequest(a2, "k", 300);
        report("service-replay", first && second, "first=" + first + " replay=" + second);

        // 14: LocalDisk follows a symlink inside the root
        Path root = Files.createTempDirectory("lynj-disk-");
        Path outside = Files.createTempDirectory("lynj-outside-");
        boolean wrote = false;
        try {
            Files.createSymbolicLink(root.resolve("link"), outside);
            new LynStorage.LocalDisk(root, "/u").put("link/pwned.txt", "x");
            wrote = Files.exists(outside.resolve("pwned.txt"));
        } catch (Exception ignored) {}
        report("storage-symlink-escape", wrote, null);

        // 15: decodeSession accepts tokens without _exp (never expire)
        LynAuth.setSecret("0123456789abcdef0123456789abcdef");
        String b2 = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"id\":1}".getBytes(StandardCharsets.UTF_8));
        report("session-without-exp", LynAuth.decodeSession(b2 + "." + LynAuth.hmacHex(b2, LynAuth.secret())) != null, null);
        System.exit(0);
    }
}
