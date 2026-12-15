package dev.lyn;

import dev.lyn.LynErrors.CompileError;
import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.cli.LynCli;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.events.LynEvents;
import dev.lyn.http.*;
import dev.lyn.integration.*;
import dev.lyn.json.LynJson;
import dev.lyn.lsp.LspServer;
import dev.lyn.mail.LynMail;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.*;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.service.LynService;
import dev.lyn.storage.LynStorage;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Comprehensive zero-dependency Java 8+ test suite covering the .lynj compiler, TaskBoard app,
 * Spring Boot & Servlet reflection adapters, all 10 full-stack batteries, CLI, LSP 3.17,
 * live JDK HttpServer, and real Node.js browser hydration + HTML5 Drag-and-Drop E2E.
 */
public final class LynJavaTestSuite {
    private static int passed = 0;
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("Running Lyn Java test suite on Java " + System.getProperty("java.version") + "...");
        test("Compiler: static 0-JS, entities, interactive, var-on-Java8, tree-shaking, error lines", LynJavaTestSuite::testCompiler);
        test("TaskBoard App: SSR, 0-JS prod MPA, RPCs, validate 422, LiveHub ETag/SSE, multipart, Studio", LynJavaTestSuite::testTaskBoardApp);
        test("Custom App: @Auth 401/200, @RateLimit 429, [id].lynj, not_found.lynj, middleware & session", LynJavaTestSuite::testCustomRoutesAndGuards);
        test("Spring Boot ViewHelper & Jakarta/Javax Servlet reflection adapters", LynJavaTestSuite::testSpringAndServletAdapters);
        test("Battery: LynEnv (.env parser + typed getters)", LynJavaTestSuite::testEnv);
        test("Battery: LynDb (lazy register, SQLite3 Migrator, Query, Model + LiveHub)", LynJavaTestSuite::testDatabase);
        test("Battery: LynCache (MemoryStore + FileStore)", LynJavaTestSuite::testCache);
        test("Battery: LynQueue (durable disk reload, live progress, retries & dead-letter)", LynJavaTestSuite::testQueue);
        test("Battery: LynSchedule (5-field cron matching & runDue)", LynJavaTestSuite::testSchedule);
        test("Battery: LynStorage (LocalDisk + traversal block + S3Disk SigV4)", LynJavaTestSuite::testStorage);
        test("Battery: LynMail (ArrayDriver + LogDriver)", LynJavaTestSuite::testMail);
        test("Battery: LynAuth (PBKDF2, HMAC sessions, tamper check, CSRF, OAuth2 PKCE)", LynJavaTestSuite::testAuth);
        test("Battery: LynEvents & LynService (HMAC signing)", LynJavaTestSuite::testEventsAndService);
        test("CLI (new, check, list, cache, clear) & LSP 3.17 (diagnostics, symbols, hover, completion)", LynJavaTestSuite::testCliAndLsp);
        test("Live JDK HttpServer + Real Node.js Hydration & HTML5 Drag-and-Drop E2E", LynJavaTestSuite::testLiveServerAndNodeDnD);

        System.out.println("ALL " + passed + " TEST GROUPS PASSED (" + assertions + " assertions) on Java " + System.getProperty("java.version") + "!");
    }

    private interface TestCase { void run() throws Exception; }

    private static void test(String name, TestCase fn) throws Exception {
        fn.run();
        passed++;
        System.out.println("  [PASS] " + name);
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void testCompiler() {
        String staticSrc = "public LynNode Banner() { return (<p>Fast &amp; Clean &rarr; A & B</p>); }";
        CompiledFile sf = FileCompiler.compileSource(staticSrc, "Banner.lynj", "T_Static");
        eq(0, sf.meta().get("Banner").jsBytes(), "Static component must emit 0 B JS");
        eq("", sf.jsComponents().get("Banner"), "Static component JS string must be empty");
        ok(sf.javaCode().contains("&amp;") && sf.javaCode().contains("&rarr;"), "Preserve HTML entities");

        // Interactive component using Java 8 `var` shorthand desugaring + state + live + call + Page.title
        String intSrc = String.join("\n",
            "public String ping(String x) { return \"pong:\" + x; }",
            "public LynNode Widget() {",
            "    var n = state(1);",
            "    var label = state(\"ok\");",
            "    var up = call(\"/up\", mapOf(\"method\", \"POST\", \"lazy\", true));",
            "    Page.title(\"W:\" + n);",
            "    return (<button onClick={() -> { n = n + 1; ping(\"hi\"); }}>{upper(label)} {n}</button>);",
            "}"
        );
        CompiledFile cf = FileCompiler.compileSource(intSrc, "Widget.lynj", "T_Widget");
        ok(cf.meta().get("Widget").interactive(), "Widget must be interactive");
        ok(cf.meta().get("Widget").modules().contains("server"), "Widget must include server module");
        ok(cf.meta().get("Widget").modules().contains("call"), "Widget must include call module");
        ok(cf.meta().get("Widget").jvHelpers().contains("upper"), "Widget must record jv helper upper");
        ok(cf.javaCode().contains("int n = (1);"), "JavaEmitter must desugar `var n = state(1)` to Java 8 `int`");
        ok(cf.javaCode().contains("LynCall up = new LynCall();"), "call() emits LynCall");

        // Tree-shaking verification
        String jvBundle = BrowserRuntime.emitJavaHelpers(Java8.listOf("upper", "zIndexNext"));
        ok(jvBundle.contains("upper:") && jvBundle.contains("zIndexNext("), "Tree-shaken bundle includes requested helpers");
        ok(!jvBundle.contains("reverse:"), "Tree-shaken bundle omits unused helpers");

        // Mismatched tag error line
        boolean threw = false;
        try {
            FileCompiler.compileSource("public LynNode Bad() {\n  return (<div><span>hi</div>);\n}", "Bad.lynj", "T_Bad");
        } catch (CompileError ce) {
            threw = true;
            ok(ce.rawMessage.contains("Mismatched closing tag"), "Should report mismatched closing tag");
            eq(2, ce.line, "CompileError should point to line 2");
        }
        ok(threw, "Mismatched JSX must throw CompileError");
    }

    private static void testTaskBoardApp() {
        LiveHub.resetGlobal();
        Path tbDir = Paths.get("examples/taskboard").toAbsolutePath().normalize();
        LynAppTester app = LynAppTester.fromDir(tbDir);

        // SSR home page
        app.get("/")
           .assertOk()
           .assertSee("TaskBoard")
           .assertSee("data-pe-comp=\"TaskBoard\"")
           .assertSee("Test HTML5 Drag and Drop")
           .assertSee("/_lyn/assets/lyn.js")
           .assertSee("/_lyn/assets/blocks.js")
           .assertSee("/_lyn/assets/live.js")
           .assertSee("/_lyn/assets/call.js");

        // Production MPA static /about page must ship 0 B JS!
        LynConfig prodMpa = new LynConfig(tbDir);
        prodMpa.dev = false;
        prodMpa.navigation = "mpa";
        LynAppTester prodApp = LynAppTester.of(prodMpa);
        prodApp.get("/about")
               .assertOk()
               .assertSee("About TaskBoard")
               .assertDontSee("<script");

        // RPC validation error (422)
        app.rpc("createTask", "A", "high")
           .assertStatus(422)
           .assertJsonPath("ok", false);

        // RPC createTask + moveTask + deleteTask + batch
        LynAppTester.Result created = app.rpc("createTask", "Verify Java 8 Bytecode", "high")
            .assertOk()
            .assertJsonPath("ok", true)
            .assertJsonPath("result.title", "Verify Java 8 Bytecode");
        @SuppressWarnings("unchecked")
        String newId = String.valueOf(((Map<String, Object>) created.jsonMap().get("result")).get("id"));

        app.rpc("moveTask", newId, "done")
           .assertOk()
           .assertJsonPath("result.col", "done");

        app.rpcBatch(Java8.listOf(
            Java8.linkedMap("fn", "deleteTask", "args", Java8.listOf(newId)),
            Java8.linkedMap("fn", "listTasks", "args", Collections.emptyList())
        )).assertOk().assertJsonPath("ok", true);

        // LiveHub ETag 304 + SSE
        LynAppTester.Result live1 = app.get("/_lyn/live?channels=tasks&cursor=0").assertOk();
        String etag = live1.header("ETag");
        ok(etag != null && !etag.isEmpty(), "LiveHub must return ETag");
        long cur = ((Number) live1.jsonMap().get("cursor")).longValue();
        app.get("/_lyn/live?channels=tasks&cursor=" + cur, Java8.mapOf("If-None-Match", etag))
           .assertStatus(304);
        app.get("/_lyn/live?channels=tasks&cursor=0&stream=1")
           .assertOk()
           .assertHeader("Content-Type", "text/event-stream")
           .assertSee("event: batch");

        // Multipart upload & /api/stats
        app.postMultipart("/api/upload", null, "file", "notes.txt", "text/plain",
                "hello java 8".getBytes(StandardCharsets.UTF_8))
           .assertOk()
           .assertJsonPath("ok", true)
           .assertJsonPath("filename", "notes.txt")
           .assertJsonPath("size", 12);

        app.get("/api/stats")
           .assertOk()
           .assertJsonPath("total", 4)
           .assertJsonPath("uploads", 1);

        // Health, runtime assets, Studio HTML & all Studio API endpoints
        app.get("/_lyn/health").assertOk().assertJsonPath("framework", "lyn-java");
        app.get("/_lyn/assets/lyn.js").assertOk().assertHeader("Content-Type", "application/javascript");
        app.get("/_lyn/studio").assertOk().assertSee("Lyn Studio").assertSee("Jobs &amp; Queue");
        app.get("/_lyn/studio/api/overview").assertOk().assertJsonPath("framework", "lyn-java");
        app.get("/_lyn/studio/api/routes").assertOk().assertSee("TaskBoard");
        app.get("/_lyn/studio/api/live").assertOk().assertSee("tasks");
        app.postJson("/_lyn/studio/api/live/notify", Java8.linkedMap("channel", "tasks", "payload", Java8.linkedMap("ping", true)))
           .assertOk().assertJsonPath("ok", true);
        app.get("/_lyn/studio/api/queue").assertOk().assertSee("queued");
        app.get("/_lyn/studio/api/diagnostics").assertOk().assertJsonPath("ok", true);
        app.get("/_lyn/studio/api/profiler").assertOk().assertSee("entries");
        app.postJson("/_lyn/studio/api/profiler/clear", Collections.emptyMap()).assertOk().assertJsonPath("ok", true);
    }

    private static void testCustomRoutesAndGuards() throws IOException {
        Path tmp = Files.createTempDirectory("lynj-custom-");
        Files.createDirectories(tmp.resolve("ui/pages/users"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":false,\"navigation\":\"mpa\",\"studio\":false}");
        Java8.writeString(tmp.resolve("ui/pages/users/[id].lynj"),
            "public LynNode UserPage(String id) { return (<h1>User #{id}</h1>); }");
        Java8.writeString(tmp.resolve("ui/pages/not_found.lynj"),
            "public LynNode NotFound(String path) { return (<p>Custom404:{path}</p>); }");
        Java8.writeString(tmp.resolve("ui/api/guarded.lynj"), String.join("\n",
            "@Auth",
            "public Map<String, Object> secretData() { return mapOf(\"secret\", 42); }",
            "@RateLimit(max = 2, per = 60)",
            "public Map<String, Object> limited() { return mapOf(\"ok\", true); }"
        ));

        LynApp app = LynApp.fromDir(tmp);
        LynAuth.setSecret("unit-test-secret");
        app.use(LynApp.sessionMiddleware("lyn_session"));
        app.use((req, next) -> {
            LynResponse r = next.apply(req);
            r.headers.put("X-Custom-Mw", "applied");
            return r;
        });

        LynAppTester t = new LynAppTester(app);
        t.get("/users/99").assertOk().assertSee("User #99").assertHeader("X-Custom-Mw", "applied");
        t.get("/missing/page").assertStatus(404).assertSee("Custom404:/missing/page");

        // @Auth: 401 as guest, 200 with signed session cookie
        t.rpc("secretData").assertStatus(401);
        String tok = LynAuth.encodeSession(Java8.linkedMap("id", 7, "role", "admin"), 3600);
        t.withHeader("Cookie", "lyn_session=" + tok)
         .rpc("secretData")
         .assertOk()
         .assertJsonPath("result.secret", 42);

        // @RateLimit(max = 2, per = 60) -> 3rd call hits 429
        t.rpc("limited").assertOk();
        t.rpc("limited").assertOk();
        t.rpc("limited").assertStatus(429);
    }

    public static final class FakeServletRequest {
        private final String method, uri, qs;
        private final byte[] body;
        public FakeServletRequest(String method, String uri, String qs, byte[] body) {
            this.method = method; this.uri = uri; this.qs = qs; this.body = body;
        }
        public String getMethod() { return method; }
        public String getRequestURI() { return uri; }
        public String getQueryString() { return qs; }
        public String getRemoteAddr() { return "127.0.0.1"; }
        public Enumeration<String> getHeaderNames() { return Collections.enumeration(Java8.listOf("Accept")); }
        public String getHeader(String name) { return "application/json"; }
        public InputStream getInputStream() { return new ByteArrayInputStream(body); }
    }

    public static final class FakeServletResponse {
        public int status;
        public final Map<String, String> headers = new LinkedHashMap<>();
        public final ByteArrayOutputStream out = new ByteArrayOutputStream();
        public void setStatus(int s) { this.status = s; }
        public void setHeader(String k, String v) { headers.put(k, v); }
        public OutputStream getOutputStream() { return out; }
    }

    private static void testSpringAndServletAdapters() throws Exception {
        Path tbDir = Paths.get("examples/taskboard").toAbsolutePath().normalize();
        LynConfig cfg = LynConfig.load(tbDir);
        cfg.dev = false;
        cfg.navigation = "mpa";
        SpringBootAdapter spring = new SpringBootAdapter(new LynApp(cfg));

        // Static island -> 0 B scripts
        SpringBootAdapter.ViewHelper staticHelper = spring.newViewHelper();
        String aboutHtml = staticHelper.render("About");
        ok(aboutHtml.contains("About TaskBoard"), "Spring ViewHelper renders About");
        eq("", staticHelper.scripts(), "Spring ViewHelper emits 0 B scripts for static About");

        // Interactive island -> emits runtime + TaskBoard registration
        SpringBootAdapter.ViewHelper intHelper = spring.newViewHelper();
        String frag = intHelper.renderWithScripts("TaskBoard", Collections.<String, Object>emptyMap());
        ok(frag.contains("data-pe-comp=\"TaskBoard\"") && frag.contains("__lyn.register(\"TaskBoard\""),
           "Spring ViewHelper emits interactive fragment + scripts");

        // Reflection ServletAdapter: handles /_lyn/health, ignores /orders
        FakeServletResponse res1 = new FakeServletResponse();
        ok(spring.tryHandleServlet(new FakeServletRequest("GET", "/_lyn/health", null, new byte[0]), res1, null),
           "ServletAdapter must handle /_lyn/health");
        eq(200, res1.status, "ServletAdapter /_lyn/health status 200");
        ok(res1.out.toString("UTF-8").contains("lyn-java"), "ServletAdapter writes JSON body");

        FakeServletResponse res2 = new FakeServletResponse();
        ok(!spring.tryHandleServlet(new FakeServletRequest("GET", "/orders", null, new byte[0]), res2, null),
           "ServletAdapter must pass through non-/_lyn/ paths");
    }

    private static void testEnv() throws IOException {
        LynEnv.clear();
        Path envFile = Files.createTempFile("lynj-env-", ".env");
        Java8.writeString(envFile, "APP_NAME=\"Lyn Java\"\nexport PORT=9090\nDEBUG=true # inline\n");
        LynEnv.load(envFile, true);
        eq("Lyn Java", LynEnv.get("APP_NAME"), "Quoted .env value");
        eq(9090, LynEnv.getInt("PORT", 0), "Exported int .env value");
        eq(true, LynEnv.getBool("DEBUG", false), "Bool .env value");
    }

    private static void testDatabase() throws IOException {
        LynDb.reset();
        LiveHub.resetGlobal();
        Path dbFile = Files.createTempDirectory("lynj-db-").resolve("test.sqlite");
        final AtomicInteger factoryCalls = new AtomicInteger(0);
        LynDb.register("default", () -> {
            factoryCalls.incrementAndGet();
            return new LynDb.Conn(dbFile.toString(), false, null);
        });
        eq(0, factoryCalls.get(), "LynDb.register must be lazy before first query");

        Map<String, String> migs = new LinkedHashMap<>();
        migs.put("001_items", "CREATE TABLE items (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, score INTEGER NOT NULL);");
        List<String> firstRun = new LynDb.Migrator().run(migs);
        eq(1, factoryCalls.get(), "Lazy factory invoked once");
        eq(1, firstRun.size(), "First migration runs 001_items");
        eq(0, new LynDb.Migrator().run(migs).size(), "Second migration is idempotent");

        LynDb.Model items = new LynDb.Model("items", "items");
        long beforeCursor = LiveHub.global().cursor();
        Map<String, Object> a = items.create(Java8.linkedMap("name", "Alpha", "score", 10));
        items.create(Java8.linkedMap("name", "Beta", "score", 20));
        ok(LiveHub.global().cursor() > beforeCursor, "Model.create must notify LiveHub");
        eq(2, LynDb.table("items").count(), "Query count == 2");
        eq("Beta", LynDb.table("items").where("score", ">=", 15).first().get("name"), "Query where >= operator");
        items.updateById(a.get("id"), Java8.linkedMap("score", 99));
        eq(99, ((Number) items.find(a.get("id")).get("score")).intValue(), "Model.updateById updates row");
        items.destroy(a.get("id"));
        eq(1, LynDb.table("items").count(), "Model.destroy removes row");
    }

    private static void testCache() throws IOException {
        LynCache.reset();
        LynCache.put("k1", "v1", 60);
        eq("v1", LynCache.get("k1"), "MemoryStore put/get");
        eq(5L, LynCache.increment("cnt", 5, 60), "MemoryStore increment");
        eq("computed", LynCache.remember("rem", 60, () -> "computed"), "MemoryStore remember");
        LynCache.forget("k1");
        eq(null, LynCache.get("k1"), "MemoryStore forget");

        Path cdir = Files.createTempDirectory("lynj-cache-");
        LynCache.FileStore fs = new LynCache.FileStore(cdir);
        fs.put("diskKey", Java8.linkedMap("n", 7), 60);
        @SuppressWarnings("unchecked")
        Map<String, Object> read = (Map<String, Object>) fs.get("diskKey");
        eq(7, ((Number) read.get("n")).intValue(), "FileStore JSON persistence");
        fs.flush();
        eq(null, fs.get("diskKey"), "FileStore flush removes cached files");
    }

    private static void testQueue() throws IOException {
        LiveHub.resetGlobal();
        Path qdir = Files.createTempDirectory("lynj-queue-");
        LynQueue.useDirectory(qdir);
        LynQueue.define("export", 2, (payload, job) -> {
            job.progress(50, "Halfway");
            return Java8.linkedMap("rows", 100);
        });
        String jid = LynQueue.dispatch("export", Java8.linkedMap("org", 1));

        // Reload from disk into a fresh Manager to verify durability!
        LynQueue.Manager reloaded = new LynQueue.Manager(qdir);
        eq("queued", reloaded.progress(jid).get("status"), "Persisted job reloaded from disk");

        LynQueue.workAll();
        Map<String, Object> done = LynQueue.progress(jid);
        eq("completed", done.get("status"), "Job completed");
        eq(100, ((Number) done.get("percent")).intValue(), "Job progress 100%");

        // Failing job moves to dead-letter after maxAttempts
        LynQueue.define("boom", 1, (p, j) -> { throw new RuntimeException("kapow"); });
        LynQueue.dispatch("boom", Collections.<String, Object>emptyMap());
        LynQueue.workAll();
        eq(1, LynQueue.failedJobs().size(), "Exhausted job recorded in failedJobs()");
    }

    private static void testSchedule() {
        LynSchedule.reset();
        AtomicInteger hits = new AtomicInteger(0);
        LynSchedule.everyFiveMinutes("five", hits::incrementAndGet);
        LynSchedule.dailyAt("nightly", "02:30", hits::incrementAndGet);
        ZonedDateTime t = ZonedDateTime.of(2026, 12, 16, 2, 30, 0, 0, ZoneOffset.UTC);
        List<String> ran = LynSchedule.runDue(t);
        eq(2, ran.size(), "Both */5 and 02:30 match 02:30");
        eq(2, hits.get(), "Both callbacks ran");
        ZonedDateTime t2 = ZonedDateTime.of(2026, 12, 16, 2, 31, 0, 0, ZoneOffset.UTC);
        eq(0, LynSchedule.runDue(t2).size(), "Neither matches 02:31");
    }

    private static void testStorage() throws IOException {
        LynStorage.reset();
        Path root = Files.createTempDirectory("lynj-store-");
        LynStorage.LocalDisk disk = new LynStorage.LocalDisk(root, "/files");
        LynStorage.register("local", disk);
        disk.put("docs/hi.txt", "hello");
        ok(disk.exists("docs/hi.txt"), "LocalDisk exists");
        eq("hello", new String(disk.get("docs/hi.txt"), StandardCharsets.UTF_8), "LocalDisk get");
        eq("/files/docs/hi.txt", disk.url("docs/hi.txt"), "LocalDisk url");

        boolean blocked = false;
        try { disk.put("../escape.txt", "bad"); } catch (IllegalArgumentException e) { blocked = true; }
        ok(blocked, "LocalDisk blocks path traversal");

        LynStorage.S3Disk s3 = new LynStorage.S3Disk("my-bucket", "us-east-1", null, "AKIAEXAMPLE", "secret-key");
        String url = s3.signedUrl("reports/q4.pdf", "GET", 600, Instant.parse("2026-12-16T00:00:00Z"));
        ok(url.contains("X-Amz-Algorithm=AWS4-HMAC-SHA256") && url.contains("X-Amz-Signature="),
           "S3Disk emits valid AWS SigV4 presigned URL");
    }

    private static void testMail() {
        LynMail.reset();
        LynMail.ArrayDriver arr = new LynMail.ArrayDriver();
        LynMail.use(arr);
        LynMail.defaultFrom("team@lynjsx.com");
        LynMail.deliver("ada@example.com", "Hello", "<b>Hi</b>", "Hi");
        eq(1, arr.sent().size(), "ArrayDriver captured email");
        eq("team@lynjsx.com", arr.sent().get(0).from(), "Default from applied");

        ByteArrayOutputStream logBuf = new ByteArrayOutputStream();
        LynMail.use(new LynMail.LogDriver(new PrintStream(logBuf)));
        LynMail.deliver("bob@example.com", "LogTest", null, "Plain");
        ok(logBuf.toString().contains("LogTest"), "LogDriver logs email");
    }

    private static void testAuth() {
        LynAuth.setSecret("auth-test-secret");
        String h = LynAuth.hashPassword("correct-horse-battery", 10_000);
        ok(LynAuth.verifyPassword("correct-horse-battery", h), "PBKDF2 verifies valid password");
        ok(!LynAuth.verifyPassword("wrong", h), "PBKDF2 rejects invalid password");

        String tok = LynAuth.encodeSession(Java8.linkedMap("uid", 99), 3600);
        eq(99, ((Number) LynAuth.decodeSession(tok).get("uid")).intValue(), "Session round-trip");
        eq(null, LynAuth.decodeSession(tok + "x"), "Tampered session rejected");

        String csrf = LynAuth.generateCsrfToken();
        ok(LynAuth.verifyCsrf(csrf, csrf), "CSRF matches");
        ok(!LynAuth.verifyCsrf(csrf, "bad"), "CSRF rejects mismatch");

        LynAuth.PkcePair pkce = LynAuth.pkcePair();
        eq("S256", pkce.method(), "PKCE uses S256");
        String authUrl = LynAuth.oauthAuthorizeUrl("https://idp.test/auth", "cid", "https://app/cb", "openid", "st1", pkce.challenge());
        ok(authUrl.contains("code_challenge=" + pkce.challenge()), "OAuth authorize URL embeds PKCE challenge");
    }

    private static void testEventsAndService() {
        LynEvents.reset();
        AtomicInteger n = new AtomicInteger(0);
        LynEvents.on("ping", p -> n.incrementAndGet());
        LynEvents.once("ping", p -> n.addAndGet(10));
        LynEvents.emit("ping", Collections.<String, Object>emptyMap());
        LynEvents.emit("ping", Collections.<String, Object>emptyMap());
        eq(12, n.get(), "on fires twice (2) + once fires once (10) = 12");

        String sig = LynService.sign("{\"fn\":\"bill\"}", "svc-secret");
        ok(LynService.verifySignature("{\"fn\":\"bill\"}", sig, "svc-secret"), "HMAC service signature verifies");
        ok(!LynService.verifySignature("{\"fn\":\"tamper\"}", sig, "svc-secret"), "Tampered service body rejected");
    }

    private static void testCliAndLsp() throws IOException {
        Path tmpRoot = Files.createTempDirectory("lynj-cli-");
        Path newApp = tmpRoot.resolve("demo");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();

        eq(0, LynCli.run(new String[] { "new", newApp.toString() }, new PrintStream(out), new PrintStream(err)), "lynj new exits 0");
        out.reset();
        eq(0, LynCli.run(new String[] { "check", newApp.toString(), "--format", "json" }, new PrintStream(out), new PrintStream(err)), "lynj check exits 0");
        ok(out.toString().contains("\"ok\":true"), "lynj check --format json reports ok:true");

        out.reset();
        eq(0, LynCli.run(new String[] { "list", newApp.toString(), "--json" }, new PrintStream(out), new PrintStream(err)), "lynj list exits 0");
        ok(out.toString().contains("\"Home\""), "lynj list --json lists Home component");

        eq(0, LynCli.run(new String[] { "cache", newApp.toString() }, new PrintStream(out), new PrintStream(err)), "lynj cache exits 0");
        ok(Files.isDirectory(newApp.resolve(".lyn-cache")), "lynj cache creates .lyn-cache");
        eq(0, LynCli.run(new String[] { "clear", newApp.toString() }, new PrintStream(out), new PrintStream(err)), "lynj clear exits 0");

        // LSP 3.17
        LspServer lsp = new LspServer();
        Map<String, Object> init = lsp.handleMessage(Java8.linkedMap("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Collections.emptyMap()));
        ok(init.get("result").toString().contains("lyn-java-lsp"), "LSP initialize returns serverInfo");

        String uri = "file:///tmp/Test.lynj";
        lsp.handleMessage(Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/didOpen",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri, "text",
                "public LynNode App() {\n    int c = state(0);\n    return (<p>{c}</p>);\n}"))));
        List<Map<String, Object>> n1 = lsp.drainNotifications();
        eq(1, n1.size(), "didOpen publishes diagnostics notification");
        @SuppressWarnings("unchecked")
        List<?> d1 = (List<?>) ((Map<String, Object>) n1.get(0).get("params")).get("diagnostics");
        eq(0, d1.size(), "Valid .lynj has 0 diagnostics");

        Map<String, Object> syms = lsp.handleMessage(Java8.linkedMap("jsonrpc", "2.0", "id", 2, "method", "textDocument/documentSymbol",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri))));
        ok(syms.get("result").toString().contains("App"), "documentSymbol lists App");

        Map<String, Object> hov = lsp.handleMessage(Java8.linkedMap("jsonrpc", "2.0", "id", 3, "method", "textDocument/hover",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri), "position", Java8.linkedMap("line", 1, "character", 13))));
        ok(hov.get("result").toString().contains("state(initial)"), "hover returns state() docs");

        Map<String, Object> comps = lsp.handleMessage(Java8.linkedMap("jsonrpc", "2.0", "id", 4, "method", "textDocument/completion", "params", Collections.emptyMap()));
        ok(((List<?>) comps.get("result")).size() >= 10, "completion returns built-in helpers");

        lsp.handleMessage(Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/didChange",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri),
                "contentChanges", Java8.listOf(Java8.linkedMap("text", "public LynNode Bad() { return (<div></span>); }")))));
        @SuppressWarnings("unchecked")
        List<?> d2 = (List<?>) ((Map<String, Object>) lsp.drainNotifications().get(0).get("params")).get("diagnostics");
        eq(1, d2.size(), "Broken JSX emits 1 diagnostic");
    }

    private static void testLiveServerAndNodeDnD() throws Exception {
        Path tbDir = Paths.get("examples/taskboard").toAbsolutePath().normalize();
        LynApp app = LynApp.fromDir(tbDir);
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            String base = srv.baseUrl();
            Java8.HttpResult health = Java8.httpRequest("GET", base + "/_lyn/health", Collections.<String, String>emptyMap(), null, 5000);
            eq(200, health.status, "Live TCP /_lyn/health returns 200");
            ok(health.bodyString().contains("lyn-java"), "Live TCP health contains lyn-java");

            // Run real Node.js browser hydration + HTML5 Drag-and-Drop E2E test against live JDK server!
            ProcessBuilder pb = new ProcessBuilder("node", Paths.get("test/node_dnd_test.mjs").toAbsolutePath().toString(), base);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            int code = proc.waitFor();
            ok(code == 0, "Node hydration + DnD E2E failed (exit=" + code + "):\n" + output);
            ok(output.contains("NODE HYDRATION + HTML5 DRAG-AND-DROP + FILTER E2E PASSED!"), "Node E2E success banner");
        } finally {
            srv.stop();
        }
    }
}
