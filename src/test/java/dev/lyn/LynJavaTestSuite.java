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

    /** All of it, or only the classes named: {@code bin/test dev.lyn.studio.RemoteDemoTest}. */
    public static void main(String[] args) throws Exception {
        TestFolder.use();
        for (String name : args) System.out.println(name + " passed, " + Class.forName(name).getMethod("runAll").invoke(null) + " assertions");
        if (args.length > 0) return;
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
        test("Security hardening (feedback #1): Studio, RPC/CSRF, @Auth, limits, escaping, DB, mail, live", LynJavaTestSuite::testSecurityHardening);
        test("Security hardening (feedback #2): Studio hosts, secrets, mass assignment, live, attrs, mesh, coercion, uploads", LynJavaTestSuite::testSecurityHardening2);
        test("Source mapping: runtime stack traces and javac errors point at .lynj lines", LynJavaTestSuite::testSourceMapping);
        test("Build dirs: no lynj-build-* leaks (rebuild, failed build, close, exit, kill -9 sweep) & javac -g", LynJavaTestSuite::testBuildDirsAndDebugInfo);
        test("UI components: DataTable, VirtualList, CrudPanel, Pagination (ui:add/export/install, SSR, helper parity, Node E2E)", LynJavaTestSuite::testUiComponents);
        test("Beginner guards: unknown <Component> at build, new ArrayList/HashMap in handlers, validation messages & fieldErrors (Node E2E)", LynJavaTestSuite::testBeginnerGuards);
        test("Admin Console (/_lyn/admin): discovery, 9 renderers, CSV import, login/dev-login, CSRF/Host/prod fail-closed, Studio link, zero emojis", () -> {
            assertions += AdminPanelTest.runAll();
        });
        test("Granular RBAC & Permission Objects: wildcards, OR, in-memory + SQLite CRUD, SSR/JS 4 forms, Node runtime, discovery & /api/rbac* live SSR", () -> {
            assertions += PermissionsRbacTest.runAll();
        });
        test("Batteries deep coverage: RedisStore, LynService, JDBC LynDb, LynAuth, S3Disk, SmtpDriver TLS, Queue, Schedule, Env, Json, Java8", () -> {
            assertions += BatteriesCoverageTest.runAll();
        });
        test("Compiler deep coverage: JsxParser, JsxAst, Analyzer, JavaEmitter, JavaToJs, JsEmitter", () -> {
            assertions += CompilerCoverageTest.runAll();
        });
        test("Runtime, HTTP, Project & Adapters deep coverage: LynBase, ServerRegistry, LynApp, LynProject, DevServer, Servlet/Spring", () -> {
            assertions += RuntimeAndHttpCoverageTest.runAll();
        });
        test("CLI, LSP 3.17 stdio & UiKit deep coverage: all subcommands, serve/queue/schedule, JSON-RPC framing, UiKit bundles", () -> {
            assertions += CliLspUiCoverageTest.runAll();
        });
        test("AdminPanel, AdminRegistry, AdminGroups & Permissions deep coverage: discovery, invoke, auth backends, RBAC memory+DB+POJOs", () -> {
            assertions += AdminAndPermissionsCoverageTest.runAll();
        });
        test("First install: printed steps run as they are, starters, make:crud, unknown words, a folder without an app", () -> { assertions += FirstInstallTest.runAll(); });
        test("Live events: numbers never start over, none is skipped, through files, Redis and an app's store; emptying a cache; locks with a mark", () -> { assertions += LiveEventsTest.runAll(); });
        test("Scheduler: times and locks that fail, one mistake stops nobody else, folders of a dead server", () -> { assertions += ScheduleTest.runAll(); });
        test("Settings: .env is the weakest, where lyn.json is wrong, host, app/", () -> { assertions += SettingsTest.runAll(); });
        test("What an error tells: the developer's computer only, without passwords", () -> { assertions += ErrorDetailsTest.runAll(); });
        test("Passwords in what Studio shows and keeps", () -> { assertions += dev.lyn.studio.MaskTest.runAll(); });
        test("A database that can't be read, isn't there yet, or whose migration fails", () -> { assertions += DatabaseStateTest.runAll(); });
        test("What a request costs: no query it does not need, one look at the disk", () -> { assertions += RequestWorkTest.runAll(); });
        test("What an app of 0.7.3 kept: its database, queue and cache", () -> { assertions += UpgradeTest.runAll(); });
        test("Accounts: the configured id, the console while they can't be read, sign in as", () -> { assertions += AdminAccountsTest.runAll(); });
        test("Queue: a late worker changes nothing, a job that can't be written is an error", () -> { assertions += QueueTest.runAll(); });
        test("Fields: the option a select's value marks, a textarea's value, and what was typed before the scripts ran stays", () -> { assertions += FormFieldsTest.runAll(); });
        test("Extensions: .lynj and .ljava side by side, and lyn.json's \"extension\" for what is generated", () -> { assertions += SourceExtensionTest.runAll(); });
        test("Errors name the line of the source file: every statement of the examples, in markup, components, loops, behind links", () -> { assertions += LineNumbersTest.runAll(); });
        test("Headers on a real connection: addresses in ASCII, no character cut to another one", () -> { assertions += HeadersTest.runAll(); });
        test("Studio: who it answers, in which order, and what it hides", () -> { assertions += StudioChecksTest.runAll(); });
        test("Common hardening baseline (H-01..H-35): Studio cross-site, token purposes & revocation, COOP/HSTS, JSON limit, request targets, redirects, trusted proxies, page @RateLimit, admin sessions, mesh V3, validation, srcset, private files, outbound", () -> {
            assertions += CommonHardeningTest.runAll();
        });
        test("Hardening round 2 (H-36..H-53): identity per request, hostile input cost, rate limits, admin logins/sessions/RBAC, framing, slow clients, caching, logs, queue, CSV", () -> {
            assertions += HardeningRound2Test.runAll();
        });
        test("CI regressions from Lyn PHP: Live notifications wait for COMMIT (transaction(), SAVEPOINTs, JDBC), cron across DST, Permissions cache per database", () -> {
            assertions += CiRegressionTest.runAll();
        });
        test("Java/browser parity: map key order and types through mapOf, withKey, state, JSON in and out; equality, String.valueOf, number parsing, known differences", () -> {
            assertions += ParityTest.runAll();
        });
        test("Hot Module Replacement (HMR): meta/data-lyn-* tags, loopback/prod guards, fingerprint, hot recompile, error overlay recovery, SSE push & Node hmr.js E2E", () -> {
            assertions += HmrTest.runAll();
        });
        test("Doc challenge 2026-12-17 (DC-01..DC-31): handler statements vs javac, compile errors at their line, JSON 400s, query lists, request in pages and RPC, app setup, island isolation (Node E2E)", () -> {
            assertions += DocChallengeTest.runAll();
        });
        test("Runtime shared with Lyn PHP: call()'s errorData and code, server text kept for numbers (whole double, long past 2^53) and lyn.keepServerText, component update isolation, component scripts isolated after navigation and hot reload, no <script>/<base> from data, SPA navigation with each page's island state and the modules it needs (Node E2E)", () -> {
            assertions += RuntimeSyncTest.runAll();
        });
        test("Conditions: locals, returns and Page.title() an if chooses follow the state (Node E2E), the server decides conditions that read no state and sends nothing only the other branch reads, compile errors at their line for what the browser can't follow", () -> {
            assertions += ConditionsTest.runAll();
            assertions += RefusedValuesTest.runAll();
        });

        test("Studio .env view: the middle of secrets hidden by character, env/reveal behind Studio's guard and only for .env values", () -> {
            assertions += StudioEnvTest.runAll();
        });

        test("Studio contract: the shared page files, every action's guard and answer, app.studio(guard), sign in as, SQL, migrations, queue, cache, profiler, UI kit, CRUD, online components", () -> {
            assertions += StudioContractTest.runAll();
        });

        test("Database tab and SQL Runner over JDBC: MySQL, PostgreSQL, SQLite's driver; reads leave the connection as it was, SQL that databases read two ways", () -> {
            assertions += JdbcTest.runAll();
        });

        test("Online components: registry.json and the file tree, GitHub down, limited or answering junk, lock file, two installs at once", () -> {
            assertions += dev.lyn.ui.RemoteRegistryTest.runAll();
        });

        test("Demos of online components: run in a process of their own, without the app's secrets, for a minute and once at a time", () -> {
            assertions += dev.lyn.studio.RemoteDemoTest.runAll();
        });

        test("Admin contract: the shared pages, every action's guard and answer, items and parameters, invoke through @Middleware, the Docs tab and its samples, sign-in limits, Access Control", () -> {
            assertions += AdminContractTest.runAll();
        });

        test("SQL Runner: control characters, BLOBs, quotes and line breaks as the sqlite3 program of any version writes them", () -> {
            assertions += dev.lyn.db.SqliteOutputTest.runAll();
        });

        test("Edge cases of Studio and Admin: hostile bodies and names, nothing there, NULL, binary and big numbers, twice at once, odd paths, read-only folder, production, sessions", () -> {
            assertions += EdgeCasesTest.runAll();
        });

        test("Studio's and the Admin Console's pages with what Lyn Java answers: every view, for an app with everything and one with nothing; lyn-php's cases for the pages, in a small DOM and in jsdom", () -> {
            assertions += SharedPagesTest.runAll();
        });

        test("Studio's Activity tab and named connections: live channels and test events, scheduled tasks with Run now in a process of their own, sent mail, what a second connection may do, one masking function, whose column a bound value is", () -> {
            assertions += StudioActivityTest.runAll();
            assertions += dev.lyn.studio.ActivityTest.runAll();
            assertions += dev.lyn.studio.SqlPlaceholdersTest.runAll();
        });

        test("Only the developer at this computer: Studio, the console without a password, quick sign-in and HMR for visitors of tunnels and proxies, every header and spelling, real sockets", () -> {
            assertions += LocalVisitorTest.runAll();
        });

        test("Project layout: what lynj new writes, each lyn.json key, the older names, broken and Windows files, generators, serve's port, ui:crud and ui:add owner/repo:path", () -> {
            assertions += ProjectLayoutTest.runAll();
        });

        test("lynj clear: a cache folder that holds something of the app is refused, .lyn-cache goes whole, of any other folder only Lyn's files, links are never followed", () -> {
            assertions += ClearTest.runAll();
        });

        test("Studio component graph: props, what renders what, pages and layouts, context() and LynContext readers and writers, files that don't parse, /_lyn/studio/api/graph", () -> {
            assertions += ComponentGraphTest.runAll();
        });

        test("Feature alignment 2026-12-18: /_lyn/rpc serves only what browser code calls, sqlite3 CLI binds values and runs transactions, queue:work and serve run the app's jobs", () -> {
            assertions += AlignTest.runAll();
        });

        test("LSP javac checks: undeclared names, syntax and type errors at their .lynj line, nothing for pages that build, off the request path", () -> {
            assertions += LspHostCheckTest.runAll();
        });

        test("LSP javac check edge cases: no JDK compiler, timeout, loose files, CRLF, non-ASCII, a large page, close and newer edits", () -> {
            assertions += dev.lyn.lsp.LspHostCheckEdgeTest.runAll();
        });

        if (!FAILED.isEmpty()) {
            System.out.println(FAILED.size() + " TEST GROUP(S) FAILED, " + passed + " passed (" + assertions + " assertions):");
            for (String f : FAILED) System.out.println("  [FAIL] " + f);
            System.exit(1);
        }
        System.out.println("ALL " + passed + " TEST GROUPS PASSED (" + assertions + " assertions) on Java " + System.getProperty("java.version") + "!");
    }

    private interface TestCase { void run() throws Exception; }

    /** LYN_TEST_ONLY=word runs only the groups whose name contains it; LYN_TEST_KEEP_GOING=1 runs every group. */
    private static final String ONLY = System.getenv("LYN_TEST_ONLY");
    private static final boolean KEEP_GOING = "1".equals(System.getenv("LYN_TEST_KEEP_GOING"));
    private static final List<String> FAILED = new ArrayList<>();

    private static void test(String name, TestCase fn) throws Exception {
        if (ONLY != null && !ONLY.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(ONLY.toLowerCase(Locale.ROOT))) return;
        // Each group starts without the settings an earlier group's app loaded from its .env file
        LynEnv.clear();
        if (!KEEP_GOING) {
            fn.run();
        } else {
            try {
                fn.run();
            } catch (Throwable t) {
                FAILED.add(name + ": " + t);
                System.out.println("  [FAIL] " + name);
                t.printStackTrace(System.out);
                return;
            }
        }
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
        app.get("/_lyn/studio").assertOk().assertSee("Lyn Studio").assertSee("Queue");
        app.get("/_lyn/studio/api/overview").assertOk().assertJsonPath("framework.id", "lyn-java");
        app.get("/_lyn/studio/api/routes").assertOk().assertSee("TaskBoard");
        app.get("/_lyn/studio/api/graph").assertOk().assertSee("\"id\":\"TaskBoard\"").assertSee("\"problems\":[]");
        app.withHeader("X-Lyn-Studio", "1").get("/_lyn/studio/api/live").assertOk().assertSee("tasks");
        app.studioPost("/_lyn/studio/api/live/send", Java8.linkedMap("channel", "tasks", "payload", "{\"ping\":true}"))
           .assertOk().assertJsonPath("ok", true);
        app.get("/_lyn/studio/api/queue").assertOk().assertJsonPath("connected", true);
        app.get("/_lyn/studio/api/diagnostics").assertOk().assertJsonPath("problems", Collections.emptyList());
        app.get("/_lyn/studio/api/profiler").assertOk().assertSee("entries");
        app.studioPost("/_lyn/studio/api/profiler/clear", Collections.emptyMap()).assertOk().assertJsonPath("ok", true);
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
            "public Map<String, Object> limited() { return mapOf(\"ok\", true); }",
            // Only what browser code calls is reachable on /_lyn/rpc
            "public LynNode Callers() { return (<div><button onClick={() -> { secretData(); }}>a</button>"
                + "<button onClick={() -> { limited(); }}>b</button></div>); }"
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

        LynDb.Model items = new LynDb.Model("items", "items").fillable("name", "score");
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

    @SuppressWarnings("unchecked")
    private static void testSecurityHardening() throws Exception {
        Path tmp = Files.createTempDirectory("lynj-sec-");
        Files.createDirectories(tmp.resolve("ui/pages"));
        Files.createDirectories(tmp.resolve("ui/api"));
        Files.createDirectories(tmp.resolve("public/.well-known"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"dev\":false,\"navigation\":\"mpa\"}");
        Java8.writeString(tmp.resolve("ui/pages/admin.lynj"), String.join("\n",
            "@Auth(\"admin\")",
            "public LynNode AdminPage() { return (<h1>Admin area</h1>); }"));
        Java8.writeString(tmp.resolve("ui/pages/link.lynj"),
            "public LynNode LinkPage() { String u = Page.query(\"u\"); return (<a href={u} title={u}>go</a>); }");
        Java8.writeString(tmp.resolve("ui/api/fns.lynj"), String.join("\n",
            "private Map<String, Object> hidden() { return mapOf(\"x\", 1); }",
            "protected Map<String, Object> alsoHidden() { return mapOf(\"x\", 2); }",
            "public Map<String, Object> visible() { return mapOf(\"y\", hidden().get(\"x\")); }",
            "public Map<String, Object> boom() { throw new IllegalStateException(\"db password=hunter2\"); }",
            "public LynNode Callers845() { return (<div><button onClick={() -> { visible(); }}>0</button><button onClick={() -> { boom(); }}>1</button></div>); }",
            "@Auth(\"admin\")",
            "@Route(value = \"/api/admin\", methods = {\"POST\"})",
            "public Map<String, Object> adminEp() { return mapOf(\"ok\", true); }",
            "@RateLimit(max = 1, per = 60)",
            "@Route(\"/api/rl\")",
            "public Map<String, Object> rlEp() { return mapOf(\"ok\", true); }",
            "@Route(value = \"/api/hdr\", methods = {\"GET\"})",
            "public LynResponse hdrEp() { return new LynResponse(200, mapOf2(\"X-Evil\", \"a\\r\\nSet-Cookie: pwned=1\", \"Bad Name\", \"x\"), new byte[0]); }",
            "private static Map<String, String> mapOf2(String a, String b, String c, String d) { Map<String, String> m = new LinkedHashMap<>(); m.put(a, b); m.put(c, d); return m; }"));
        Java8.writeString(tmp.resolve("public/style.css"), "body{}");
        Java8.writeString(tmp.resolve("public/.env"), "SECRET=1");
        Java8.writeString(tmp.resolve("public/.well-known/security.txt"), "Contact: x");
        Path outside = Files.createTempFile("lynj-outside-", ".txt");
        Java8.writeString(outside, "outside-secret");
        boolean symlinked = false;
        try { Files.createSymbolicLink(tmp.resolve("public/leak.txt"), outside); symlinked = true; } catch (Exception ignored) {}

        LynApp app = LynApp.fromDir(tmp);
        app.project().serverRegistry().setAuthChecker((user, ability) -> {
            if (!(user instanceof Map)) return false;
            return ability == null || ability.equals(((Map<String, Object>) user).get("role"));
        });
        Map<String, Object> admin = Java8.linkedMap("id", 1, "role", "admin");
        Map<String, Object> viewer = Java8.linkedMap("id", 2, "role", "viewer");

        // SEC-02: private/protected helpers are not RPCs, public ones still work (and may call them)
        new LynAppTester(app).rpc("hidden").assertStatus(404);
        new LynAppTester(app).rpc("alsoHidden").assertStatus(404);
        new LynAppTester(app).rpc("visible").assertOk().assertJsonPath("result.y", 1);
        try {
            FileCompiler.compileSource(String.join("\n",
                "private Map<String, Object> secretOp() { return mapOf(); }",
                "public LynNode Btn() { int n = state(0); return (<button onClick={() -> { secretOp(); }}>{n}</button>); }"),
                "inline.lynj", "F_sec_private");
            ok(false, "Calling a private function from a browser handler must be a compile error");
        } catch (LynErrors.CompileError ce) {
            ok(ce.getMessage().contains("secretOp") && ce.getMessage().contains("private"), "Compile error names the private function");
        }

        // SEC-03: @Auth on pages
        new LynAppTester(app).get("/admin").assertStatus(401).assertDontSee("Admin area");
        new LynAppTester(app).actingAs(viewer).get("/admin").assertStatus(403).assertDontSee("Admin area");
        new LynAppTester(app).actingAs(admin).get("/admin").assertOk().assertSee("Admin area");
        app.config().loginPath = "/login";
        LynAppTester.Result login = new LynAppTester(app).get("/admin?tab=1").assertStatus(302);
        eq("/login?next=%2Fadmin%3Ftab%3D1", login.header("Location"), "Guest is sent to login_path with next=");
        app.config().loginPath = null;

        // SEC-04: endpoint ability + rate limit
        new LynAppTester(app).actingAs(viewer).request("POST", "/api/admin", Collections.<String, String>emptyMap(), new byte[0]).assertStatus(403);
        new LynAppTester(app).actingAs(admin).request("POST", "/api/admin", Collections.<String, String>emptyMap(), new byte[0]).assertOk();
        new LynAppTester(app).fromIp("10.9.9.9").get("/api/rl").assertOk();
        new LynAppTester(app).fromIp("10.9.9.9").get("/api/rl").assertStatus(429);

        // SEC-05: CSRF — RPC needs X-Lyn-Rpc; cross-site fetch metadata refused; text/plain form trick refused
        new LynAppTester(app).postJson("/_lyn/rpc", Java8.linkedMap("fn", "visible", "args", Collections.emptyList())).assertStatus(403);
        new LynAppTester(app).post("/_lyn/rpc", "{\"fn\":\"visible\",\"args\":[],\"x\":\"=\"}".getBytes(StandardCharsets.UTF_8), "text/plain").assertStatus(403);
        new LynAppTester(app).withHeader("Sec-Fetch-Site", "cross-site").rpc("visible").assertStatus(403);
        new LynAppTester(app).withHeader("Sec-Fetch-Site", "same-origin").rpc("visible").assertOk();
        new LynAppTester(app).actingAs(admin).withHeader("Sec-Fetch-Site", "cross-site")
            .request("POST", "/api/admin", Collections.<String, String>emptyMap(), new byte[0]).assertStatus(403);
        new LynAppTester(app).fromIp("10.9.9.9").withHeader("Sec-Fetch-Site", "cross-site").get("/api/rl?x=cross").assertStatus(429); // GET still allowed (then rate-limited)

        // SEC-07: body limit, batch cap
        app.config().maxBodyBytes = 1024;
        new LynAppTester(app).post("/_lyn/rpc", new byte[4096], "application/json").assertStatus(413);
        app.config().maxBodyBytes = 10L * 1024 * 1024;
        List<Map<String, Object>> big = new ArrayList<>();
        for (int i = 0; i < 51; i++) big.add(Java8.linkedMap("fn", "visible", "args", Collections.emptyList()));
        new LynAppTester(app).rpcBatch(big).assertStatus(413);

        // SEC-14: batch errors are masked in production; validation/HTTP errors still explained
        LynAppTester.Result batch = new LynAppTester(app).rpcBatch(Java8.listOf(
            Java8.linkedMap("fn", "boom", "args", Collections.emptyList()),
            Java8.linkedMap("fn", "nope", "args", Collections.emptyList()))).assertOk();
        ok(!batch.body().contains("hunter2"), "Batch RPC must not leak exception text in production");
        ok(batch.body().contains("Internal server error") && batch.body().contains("Unknown server function"), "Batch error policy");

        // SEC-13 + SEC-15: header sanitizing and default security headers
        LynAppTester.Result hdr = new LynAppTester(app).get("/api/hdr").assertOk();
        ok(hdr.header("X-Evil") != null && !hdr.header("X-Evil").contains("\n") && !hdr.header("X-Evil").contains("\r"), "CRLF stripped from header values");
        ok(hdr.header("Bad Name") == null, "Invalid header names dropped");
        hdr.assertHeader("X-Content-Type-Options", "nosniff").assertHeader("X-Frame-Options", "SAMEORIGIN").assertHeader("Referrer-Policy", "strict-origin");

        // SEC-10: dangerous URL schemes neutralized in SSR
        LynAppTester.Result js = new LynAppTester(app).get("/link?u=" + java.net.URLEncoder.encode(" Java\tScript:alert(1)", "UTF-8")).assertOk();
        ok(js.body().contains("href=\"about:invalid#lyn-blocked\""), "javascript: href blocked");
        ok(js.body().contains("title=\" Java\tScript:alert(1)\""), "Non-URL attributes keep their (escaped) value");
        new LynAppTester(app).get("/link?u=" + java.net.URLEncoder.encode("data:text/html,<script>", "UTF-8")).assertOk().assertSee("about:invalid#lyn-blocked");
        new LynAppTester(app).get("/link?u=%2Fdocs%3Fa%3D1").assertOk().assertSee("href=\"/docs?a=1\"");

        // SEC-11: script-context escaping
        String stateJson = dev.lyn.runtime.ComponentContext.jsonForScript(LynJson.stringify(Java8.linkedMap("s", "</script><!--<script> &")));
        ok(!stateJson.contains("<") && !stateJson.contains(">") && !stateJson.contains(" "), "State JSON has no raw < > U+2028");
        eq("</script><!--<script> &", ((Map<String, Object>) LynJson.parse(stateJson)).get("s"), "State JSON round-trips");
        String inline = BrowserRuntime.escapeInlineScript("var a='</ScRiPt><!--';");
        ok(!inline.toLowerCase(Locale.ROOT).contains("</script") && !inline.contains("<!--"), "Inline JS escapes any-case </script and <!--");

        // SEC-16: static files — dotfiles and symlinks out of public/ refused
        new LynAppTester(app).get("/style.css").assertOk();
        new LynAppTester(app).get("/.env").assertStatus(404).assertDontSee("SECRET");
        new LynAppTester(app).get("/.well-known/security.txt").assertOk().assertSee("Contact");
        if (symlinked) new LynAppTester(app).get("/leak.txt").assertStatus(404).assertDontSee("outside-secret");

        // SEC-17: production health hides versions
        LynAppTester.Result health = new LynAppTester(app).get("/_lyn/health").assertOk();
        ok(!health.body().contains("\"java\"") && !health.body().contains("\"version\""), "Prod health hides versions");

        // SEC-01: Studio — off in prod, loopback-only + header-guarded in dev
        new LynAppTester(app).get("/_lyn/studio").assertStatus(404);
        LynConfig devCfg = LynConfig.load(tmp);
        devCfg.dev = true;
        devCfg.studio = true;
        LynApp devApp = new LynApp(devCfg);
        new LynAppTester(devApp).get("/_lyn/studio/api/overview").assertOk();
        new LynAppTester(devApp).fromIp("192.168.1.20").get("/_lyn/studio/api/overview").assertStatus(403);
        new LynAppTester(devApp).postJson("/_lyn/studio/api/live/send", Java8.linkedMap("channel", "x")).assertStatus(403);
        // (common hardening H-01: a cross-site request never reaches Studio's API at all)
        new LynAppTester(devApp).withHeader("Sec-Fetch-Site", "cross-site")
            .studioPost("/_lyn/studio/api/live/send", Java8.linkedMap("channel", "x")).assertStatus(403);
        new LynAppTester(devApp).studioPost("/_lyn/studio/api/live/send", Java8.linkedMap("channel", "x")).assertOk();
        devCfg.studioRemote = true;
        new LynAppTester(devApp).fromIp("192.168.1.20").get("/_lyn/studio/api/overview").assertOk();

        // SEC-09: live hub — no channel list means no events; per-user authorizer; bad cursor/too many channels
        LiveHub hub = app.project().liveHub();
        hub.notify("user:2", Java8.linkedMap("private", "inbox"));
        new LynAppTester(app).get("/_lyn/live?cursor=0").assertOk().assertDontSee("inbox");
        hub.authorize((ch, user) -> !ch.startsWith("user:") || (user instanceof Map && ch.equals("user:" + ((Map<String, Object>) user).get("id"))));
        new LynAppTester(app).actingAs(admin).get("/_lyn/live?channels=user:2&cursor=0").assertStatus(403);
        new LynAppTester(app).actingAs(viewer).get("/_lyn/live?channels=user:2&cursor=0").assertOk().assertSee("inbox");
        hub.authorize(null);
        new LynAppTester(app).get("/_lyn/live?channels=tasks&cursor=abc").assertStatus(400);
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 51; i++) many.append(i == 0 ? "" : ",").append("c").append(i);
        new LynAppTester(app).get("/_lyn/live?channels=" + many).assertStatus(400);

        // SEC-06: no default secret in production
        Path envFile = Files.createTempFile("lynj-env-", ".env");
        Java8.writeString(envFile, "LYN_ENV=production\n");
        LynAuth.setSecret(null);
        String realSecretEnv = System.getenv("LYN_APP_SECRET");
        try {
            LynEnv.load(envFile, true);
            if (realSecretEnv == null || realSecretEnv.isEmpty()) {
                try {
                    LynAuth.secret();
                    ok(false, "LynAuth.secret() must refuse the dev secret in production");
                } catch (IllegalStateException expected) {
                    ok(expected.getMessage().contains("LYN_APP_SECRET"), "Production secret error names LYN_APP_SECRET");
                }
            }
            ok(!LynConfig.load(tmp).studio && !LynConfig.load(tmp).dev, "LYN_ENV=production forces dev=false, studio=false");
        } finally {
            LynEnv.clear();
            LynAuth.setSecret("unit-test-secret-that-is-at-least-32-bytes");
        }

        // SEC-21: password hashing parameters
        ok(LynAuth.needsRehash(LynAuth.hashPassword("pw", 10_000)), "Old iteration counts need a rehash");
        ok(!LynAuth.verifyPassword("pw", "pbkdf2$999999999$00$00"), "Absurd iteration counts are refused");
        ok(!LynAuth.verifyPassword("pw", "pbkdf2$1$00$00"), "Tiny iteration counts are refused");

        // SEC-08: SQLite CLI driver — control characters, odd Numbers, no values in errors
        Path dbFile = Files.createTempDirectory("lynj-sec-db-").resolve("sec.sqlite");
        LynDb.Conn conn = LynDb.connect(dbFile.toString(), "sec", false);
        conn.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT);");
        String evil = "line1\n'); DROP TABLE t; --\r\n.shell echo pwned end";
        conn.table("t").insert(Java8.linkedMap("v", evil));
        Number weird = new Number() {
            public int intValue() { return 1; }
            public long longValue() { return 1; }
            public float floatValue() { return 1; }
            public double doubleValue() { return 1; }
            @Override public String toString() { return "1); DROP TABLE t; --"; }
        };
        conn.table("t").insert(Java8.linkedMap("v", weird));
        conn.table("t").insert(Java8.linkedMap("v", Double.NaN));
        List<Map<String, Object>> rows = conn.query("SELECT v FROM t ORDER BY id;");
        eq(3, rows.size(), "All rows inserted, table intact");
        eq(evil, rows.get(0).get("v"), "Control characters round-trip through the CLI driver");
        eq("1); DROP TABLE t; --", rows.get(1).get("v"), "Unknown Number subclasses are quoted strings");
        ok(rows.get(2).get("v") == null, "NaN is stored as NULL");
        try {
            conn.query("SELECT * FROM missing_table WHERE v = ?;", Java8.<Object>listOf("hunter2-secret"));
            ok(false, "Query on a missing table must fail");
        } catch (RuntimeException e) {
            ok(!e.getMessage().contains("hunter2-secret") && e.getMessage().contains("WHERE v = ?"), "SQLite errors show the template, never bound values");
        }
        LynDb.reset();

        // SEC-12: SMTP — injection refused, dot-stuffing on the wire
        LynMail.reset();
        for (String[] bad : new String[][] {
            {"a@x.com>\r\nRCPT TO:<victim@y.com", "Hi"}, {"a@x.com", "Hi\r\nBcc: victim@y.com"}, {"not-an-address", "Hi"}}) {
            try {
                LynMail.deliver(bad[0], bad[1], null, "body");
                ok(false, "Mail injection must be refused: " + bad[0] + " / " + bad[1]);
            } catch (IllegalArgumentException expected) { /* ok */ }
        }
        LynMail.deliver("Ada <ada@example.com>", "App <noreply@example.com>", "Hi", null, "ok");
        java.net.ServerSocket smtp = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        StringBuilder wire = new StringBuilder();
        Thread smtpThread = new Thread(() -> {
            try (java.net.Socket c = smtp.accept()) {
                BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = c.getOutputStream();
                out.write("220 test\r\n".getBytes(StandardCharsets.UTF_8));
                String line;
                boolean data = false;
                while ((line = in.readLine()) != null) {
                    wire.append(line).append('\n');
                    if (data) {
                        if (line.equals(".")) { data = false; out.write("250 queued\r\n".getBytes(StandardCharsets.UTF_8)); }
                        continue;
                    }
                    if (line.startsWith("DATA")) { data = true; out.write("354 go\r\n".getBytes(StandardCharsets.UTF_8)); }
                    else if (line.startsWith("QUIT")) { out.write("221 bye\r\n".getBytes(StandardCharsets.UTF_8)); break; }
                    else out.write("250 ok\r\n".getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException ignored) {}
        });
        smtpThread.start();
        LynMail.use(new LynMail.SmtpDriver("127.0.0.1", smtp.getLocalPort(), "test"));
        LynMail.deliver("App <ada@example.com>", "noreply@example.com", "Héllo", null, "line\n.\nMAIL FROM:<x@y>\n.end");
        smtpThread.join(5000);
        smtp.close();
        LynMail.reset();
        String w = wire.toString();
        ok(w.contains("RCPT TO:<ada@example.com>"), "Envelope uses the bare address");
        ok(w.contains("\n..\n") && w.contains("\n..end\n"), "Body dot-stuffed (no early end of DATA)");
        ok(w.split("MAIL FROM:", -1).length == 3 && w.contains("=?UTF-8?B?"), "Smuggled MAIL FROM stays inside the body; subject RFC 2047-encoded");

        // SEC-18: upload filenames
        eq("passwd", new UploadedFile("f", "../../etc/passwd", null, new byte[0]).safeFilename(), "Unix traversal stripped");
        eq("x.txt", new UploadedFile("f", "..\\..\\x.txt", null, new byte[0]).safeFilename(), "Windows traversal stripped");
        eq("htaccess", new UploadedFile("f", ".htaccess", null, new byte[0]).safeFilename(), "Leading dots stripped");
        eq("upload.bin", new UploadedFile("f", "..", null, new byte[0]).safeFilename(), "Empty names get a default");
        char[] dots = new char[2_000_000];
        Arrays.fill(dots, '.');
        long started = System.nanoTime();
        eq("a", new UploadedFile("f", new String(dots) + "a", null, new byte[0]).safeFilename(), "Two million leading dots stripped");
        ok(System.nanoTime() - started < 10_000_000_000L, "and it costs no time: it took minutes when they went one at a time");
        Path updir = Files.createTempDirectory("lynj-up-");
        Path saved = new UploadedFile("f", "../evil.txt", null, "x".getBytes(StandardCharsets.UTF_8)).saveInto(updir);
        ok(saved.getParent().equals(updir.toAbsolutePath().normalize()), "saveInto stays inside the directory");

        // SEC-20: timestamped service signatures
        String body = "{\"fn\":\"bill\"}";
        String ts = String.valueOf(System.currentTimeMillis() / 1000L);
        // (common hardening H-18: V3 also signs the method and path; V2 is no longer accepted on its own)
        Map<String, String> sh = Java8.mapOf("X-Lyn-Service-Ts", ts, "X-Lyn-Service-Sig-V3", LynService.signV3(ts, "POST", "/_lyn/rpc", body, "svc"));
        ok(LynService.verifyRequest(new LynRequest("POST", "/_lyn/rpc", "", sh, body.getBytes(StandardCharsets.UTF_8), "10.0.0.1"), "svc", 300), "V3 signature verifies");
        ok(!LynService.verifyRequest(new LynRequest("POST", "/_lyn/rpc", "", sh, "{\"fn\":\"x\"}".getBytes(StandardCharsets.UTF_8), "10.0.0.1"), "svc", 300), "V3 rejects a changed body");
        String oldTs = String.valueOf(System.currentTimeMillis() / 1000L - 3600);
        Map<String, String> oldH = Java8.mapOf("X-Lyn-Service-Ts", oldTs, "X-Lyn-Service-Sig-V3", LynService.signV3(oldTs, "POST", "/_lyn/rpc", body, "svc"));
        ok(!LynService.verifyRequest(new LynRequest("POST", "/_lyn/rpc", "", oldH, body.getBytes(StandardCharsets.UTF_8), "10.0.0.1"), "svc", 300), "V3 rejects replays outside the window");

        // SEC-22 / SEC-24: escaping helpers and local redirects
        dev.lyn.runtime.Page.reset("t", "/", null, null);
        dev.lyn.runtime.Page.meta("description", "\"><script>x</script>");
        ok(!dev.lyn.runtime.Page.snapshot().head.get(0).contains("<script>"), "Page.meta escapes content");
        ok(dev.lyn.runtime.Page.isLocalPath("/ok?x=1") && !dev.lyn.runtime.Page.isLocalPath("//evil.com")
            && !dev.lyn.runtime.Page.isLocalPath("/\\evil.com") && !dev.lyn.runtime.Page.isLocalPath("https://evil.com"), "Local redirect check");
        eq("/", dev.lyn.runtime.Page.redirectLocal("//evil.com"), "redirectLocal falls back to /");

        // SEC-07 (live TCP) + SEC-23: oversized bodies refused on the wire; stop() ends the worker threads
        LynConfig small = LynConfig.load(tmp);
        small.maxBodyBytes = 1024;
        DevServer srv = new DevServer(new LynApp(small), "127.0.0.1", 0, true).start();
        try {
            Java8.HttpResult r = Java8.httpRequest("POST", srv.baseUrl() + "/_lyn/rpc",
                Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1"), new byte[8192], 5000);
            eq(413, r.status, "Live TCP oversized body -> 413");
        } finally {
            srv.stop();
        }
        boolean alive = true;
        for (int i = 0; i < 50 && alive; i++) {
            alive = false;
            for (Thread th : Thread.getAllStackTraces().keySet()) {
                if (th.getName().startsWith("lyn-http-") && th.isAlive()) alive = true;
            }
            if (alive) Thread.sleep(100);
        }
        ok(!alive, "DevServer.stop() shuts its worker threads down");
    }

    /** Exposes the protected SSR attribute renderer to the tests. */
    private static final class AttrProbe extends dev.lyn.runtime.LynBase {
        static String render(String name, Object val) { return _renderAttr(name, val); }
    }

    private static void withEnv(String content, ThrowingRunnable body) throws Exception {
        Path envFile = Files.createTempFile("lynj-env2-", ".env");
        Java8.writeString(envFile, content);
        LynEnv.load(envFile, true);
        try { body.run(); } finally { LynEnv.clear(); }
    }

    @FunctionalInterface
    private interface ThrowingRunnable { void run() throws Exception; }

    @SuppressWarnings("unchecked")
    private static void testSecurityHardening2() throws Exception {
        Path tmp = Files.createTempDirectory("lynj-sec2-");
        Files.createDirectories(tmp.resolve("ui/api"));
        Files.createDirectories(tmp.resolve("public"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"navigation\":\"mpa\",\"studio_hosts\":[\"devbox.internal\"]}");
        Java8.writeString(tmp.resolve("ui/api/fns.lynj"), String.join("\n",
            "public Map<String, Object> echoInt(int n) { return mapOf(\"n\", n); }",
            "public Map<String, Object> types(float f, short s, char c, boolean b, long l) { return mapOf(\"f\", f, \"s\", s, \"c\", String.valueOf(c), \"b\", b, \"l\", l); }",
            "public Map<String, Object> boom() { throw new IllegalStateException(\"internal detail\"); }",
            "public LynNode Callers8222() { return (<div><button onClick={() -> { echoInt(1); }}>0</button><button onClick={() -> { types(1.5f, (short) 1, 'c', true, 1L); }}>1</button><button onClick={() -> { boom(); }}>2</button></div>); }",
            "@Route(value = \"/api/delete\", methods = {\"POST\"})",
            "public Map<String, Object> deleteEp() { return mapOf(\"deleted\", true); }"));
        Java8.writeString(tmp.resolve("public/logo.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>");
        LynApp app = LynApp.fromDir(tmp); // dev mode (the default)
        Map<String, String> none = Collections.<String, String>emptyMap();

        // R2-01: Studio needs a local Host and no proxy headers (DNS rebinding, same-host reverse proxy)
        eq(403, app.handle(new LynRequest("GET", "/_lyn/studio/api/overview", "", Java8.mapOf("Host", "attacker.example:8084"), null, "127.0.0.1")).status, "Studio refuses a foreign Host");
        eq(403, app.handle(new LynRequest("GET", "/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost:8084", "X-Forwarded-For", "203.0.113.9"), null, "127.0.0.1")).status, "Studio refuses proxied requests");
        eq(200, app.handle(new LynRequest("GET", "/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost:8084"), null, "127.0.0.1")).status, "Studio serves localhost");
        eq(200, app.handle(new LynRequest("GET", "/_lyn/studio/api/overview", "", Java8.mapOf("Host", "devbox.internal:8084"), null, "127.0.0.1")).status, "studio_hosts entries are allowed");
        ok(LynApp.isLocalHostHeader("127.0.0.1:8084", null) && LynApp.isLocalHostHeader("[::1]:8084", null)
            && LynApp.isLocalHostHeader("app.localhost", null) && !LynApp.isLocalHostHeader("127.0.0.1.evil.example", null)
            && !LynApp.isLocalHostHeader("localhost.evil.example:80", null), "Local Host header detection");

        // R2-12: env redaction covers URL credentials and PASS/PWD names
        withEnv("SPRING_DATASOURCE_URL=postgres://app:hunter2@db/app\nLYN_DB_PASS=hunter3\nLYN_REGION=eu\n", () -> {
            String ov = app.handle(new LynRequest("GET", "/_lyn/studio/api/overview", "", Java8.mapOf("Host", "localhost"), null, "127.0.0.1")).body();
            ok(ov.contains("SPRING_DATASOURCE_URL") && !ov.contains("hunter2") && !ov.contains("hunter3") && ov.contains("\"eu\""), "Studio env redaction");
        });

        // R2-02: no built-in development secret; production refuses to run without one
        LynAuth.setSecret(null);
        String devKey = LynAuth.secret();
        ok(devKey.length() == 64 && !devKey.contains("lyn-dev"), "Unconfigured dev secret is random");
        String b64 = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"id\":1,\"role\":\"admin\",\"_exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        ok(LynAuth.decodeSession(b64 + "." + LynAuth.hmacHex(b64, "lyn-dev-secret-change-in-production")) == null, "Old published dev secret no longer signs sessions");
        withEnv("APP_ENV=prod\n", () -> {
            ok(LynConfig.isProductionEnv(), "APP_ENV=prod counts as production");
            try { LynAuth.secret(); ok(false, "Production without LYN_APP_SECRET must throw"); } catch (IllegalStateException expected) { /* ok */ }
        });

        // R2-13: sessions need _exp; cookie helper flags
        LynAuth.setSecret("0123456789abcdef0123456789abcdef");
        String noExp = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"id\":1}".getBytes(StandardCharsets.UTF_8));
        ok(LynAuth.decodeSession(noExp + "." + LynAuth.hmacHex(noExp, LynAuth.secret())) == null, "Token without _exp refused");
        ok(LynAuth.decodeSession(LynAuth.encodeSession(Java8.linkedMap("id", 1), 60)) != null, "Normal sessions still decode");
        eq("lyn_session=abc.def; Path=/; Max-Age=60; HttpOnly; SameSite=Lax; Secure", LynAuth.sessionCookie("lyn_session", "abc.def", 60, true), "Session cookie flags");
        ok(LynAuth.clearSessionCookie("lyn_session", false).contains("Max-Age=0"), "Clear cookie expires it");
        try { LynAuth.sessionCookie("x", "a;b", 1, true); ok(false, "Cookie value injection must be refused"); } catch (IllegalArgumentException expected) { /* ok */ }
        LynAuth.setSecret(null);

        // R2-03: mass assignment
        LynDb.reset();
        Path dbFile = Files.createTempDirectory("lynj-sec2-db-").resolve("m.sqlite");
        LynDb.register("default", () -> new LynDb.Conn(dbFile.toString(), false, null));
        new LynDb.Migrator().run(Java8.stringMap("001", "CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, is_admin INTEGER DEFAULT 0);"));
        try { new LynDb.Model("users", null).create(Java8.linkedMap("name", "x")); ok(false, "Model without fillable must refuse writes"); }
        catch (IllegalStateException expected) { /* ok */ }
        LynDb.Model users = new LynDb.Model("users", null).fillable("name");
        for (String key : new String[] { "is_admin", "IS_ADMIN", "is_admin;--", " is_admin" }) {
            try { users.create(Java8.linkedMap("name", "eve", key, 1)); ok(false, "Mass assignment of " + key + " must be refused"); }
            catch (LynErrors.HttpError e) { eq(400, e.status, "Mass assignment is a 400"); }
        }
        eq(0, LynDb.table("users").count(), "Refused writes store nothing");
        Map<String, Object> eve = users.create(Java8.linkedMap("name", "eve"));
        eq(0, ((Number) eve.get("is_admin")).intValue(), "Fillable columns are written");
        LynDb.Model guarded = new LynDb.Model("users", null).guarded("is_admin");
        try { guarded.updateById(eve.get("id"), Java8.linkedMap("Is_Admin", 1)); ok(false, "Guarded column (any case) must be refused"); }
        catch (LynErrors.HttpError expected) { /* ok */ }
        new LynDb.Model("users", null).guarded().updateById(eve.get("id"), Java8.linkedMap("is_admin", 1));
        eq(1, ((Number) users.find(eve.get("id")).get("is_admin")).intValue(), "guarded() opts out explicitly");
        try { LynDb.table("users").where("is_admin;--", 1).count(); ok(false, "Identifiers are never rewritten"); }
        catch (IllegalArgumentException expected) { /* ok */ }

        // R2-04: queue progress isn't listed on a public channel; ids are 128-bit
        LiveHub.resetGlobal();
        LynApp liveApp = LynApp.fromDir(tmp);
        LynQueue.reset();
        LynQueue.define("export", 1, (p, j) -> Java8.linkedMap("download", "private-report.csv"));
        String jid = LynQueue.dispatch("export", Collections.<String, Object>emptyMap());
        LynQueue.workAll();
        ok(jid.matches("job_[0-9a-f]{32}"), "Job ids are 128-bit");
        eq(403, liveApp.handle(new LynRequest("GET", "/_lyn/live", "channels=jobs", none, null, "203.0.113.9")).status, "The jobs channel is reserved");
        ok(liveApp.handle(new LynRequest("GET", "/_lyn/live", "channels=job:" + jid, none, null, "203.0.113.9")).body().contains("private-report"), "job:<id> still works for whoever has the id");
        LiveHub hub = new LiveHub();
        ok(!hub.isAllowed("jobs") && hub.isAllowed("tasks"), "Reserved channels stay closed while others are open");
        ok(hub.allow("jobs").isAllowed("jobs"), "allow(\"jobs\") opens it explicitly");
        LynQueue.reset();
        LiveHub.resetGlobal();

        // R2-05: on* / srcdoc with expression values
        for (String jsx : new String[] { "<a onclick={u}>x</a>", "<div OnMouseOver={u}>x</div>", "<iframe srcdoc={u}></iframe>" }) {
            try {
                FileCompiler.compileSource("public LynNode X() { String u = \"\"; return (" + jsx + "); }", "x.lynj", "F_sec2_attr");
                ok(false, "Must be a compile error: " + jsx);
            } catch (LynErrors.CompileError expected) { /* ok */ }
        }
        FileCompiler.compileSource("public LynNode Y() { return (<iframe srcdoc=\"<p>static</p>\"></iframe>); }", "y.lynj", "F_sec2_lit");
        eq("", AttrProbe.render("onclick", "alert(1)"), "SSR drops computed on* attributes");
        eq("", AttrProbe.render("srcdoc", "<script>"), "SSR drops computed srcdoc");
        eq(" title=\"x\"", AttrProbe.render("title", "x"), "Other attributes render");

        // R2-06 (+ R2-05 on the client): Node runtime checks against the shipped dist build
        ProcessBuilder pb = new ProcessBuilder("node", Paths.get("test/node_security_test.mjs").toAbsolutePath().toString(),
            Paths.get("runtime/dist/lyn.js").toAbsolutePath().toString());
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        String nodeOut = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
        ok(proc.waitFor() == 0 && nodeOut.contains("NODE RUNTIME SECURITY CHECKS PASSED"), "Node runtime security checks:\n" + nodeOut);

        // R2-07: service mesh verification and replay protection
        LynService.reset();
        String body = "{\"fn\":\"echoInt\",\"args\":[7]}";
        String ts = String.valueOf(System.currentTimeMillis() / 1000L);
        Map<String, String> signed = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1",
            "X-Lyn-Service-Ts", ts, "X-Lyn-Service-Sig-V3", LynService.signV3(ts, "POST", "/_lyn/rpc", body, "mesh-secret"));
        withEnv("LYN_SERVICE_SECRET=mesh-secret\n", () -> {
            app.config().serviceOnly = true;
            Map<String, String> rpcH = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1");
            eq(401, app.handle(new LynRequest("POST", "/_lyn/rpc", "", rpcH, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2")).status, "Service node refuses unsigned RPC");
            eq(200, app.handle(new LynRequest("POST", "/_lyn/rpc", "", signed, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2")).status, "Signed RPC accepted");
            eq(401, app.handle(new LynRequest("POST", "/_lyn/rpc", "", signed, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2")).status, "Replayed signed RPC refused");
            app.config().serviceOnly = false;
            Map<String, String> badSig = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1", "X-Lyn-Service-Sig", "00");
            eq(401, app.handle(new LynRequest("POST", "/_lyn/rpc", "", badSig, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2")).status, "A bad legacy signature is refused");
            Map<String, String> legacy = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1", "X-Lyn-Service-Sig", LynService.sign(body, "mesh-secret"));
            eq(200, app.handle(new LynRequest("POST", "/_lyn/rpc", "", legacy, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2")).status, "A valid legacy signature (other ports) passes");
            eq(200, app.handle(new LynRequest("POST", "/_lyn/rpc", "", rpcH, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2")).status, "Browser RPC unaffected on a non-service node");
            eq("mesh-secret", LynService.serviceSecret(), "Service secret read through LynEnv (.env)");
        });
        LynService.reset();

        // R2-08: Origin fallback when Fetch Metadata is missing
        Map<String, String> form = Java8.mapOf("Host", "app.example.com", "Content-Type", "application/x-www-form-urlencoded", "Origin", "https://evil.example");
        eq(403, app.handle(new LynRequest("POST", "/api/delete", "", form, "a=1".getBytes(StandardCharsets.UTF_8), "203.0.113.9")).status, "Cross-site Origin refused");
        eq(403, app.handle(new LynRequest("POST", "/api/delete", "", Java8.mapOf("Host", "app.example.com", "Origin", "null"), new byte[0], "203.0.113.9")).status, "Opaque Origin refused");
        eq(200, app.handle(new LynRequest("POST", "/api/delete", "", Java8.mapOf("Host", "app.example.com", "Origin", "https://app.example.com"), new byte[0], "203.0.113.9")).status, "Same-origin POST allowed");
        eq(200, app.handle(new LynRequest("POST", "/api/delete", "", Java8.mapOf("Host", "app.example.com"), new byte[0], "203.0.113.9")).status, "Non-browser POST allowed");

        // R2-09: strict coercion
        LynAppTester t = new LynAppTester(app);
        t.rpc("echoInt", "abc").assertStatus(400);
        t.rpc("echoInt", 4294967297L).assertStatus(400);
        t.rpc("echoInt", 2.5).assertStatus(400);
        t.rpc("echoInt", 1, 2).assertStatus(400);
        t.rpc("echoInt", Java8.linkedMap("x", 1)).assertStatus(400);
        t.rpc("echoInt", "42").assertOk().assertJsonPath("result.n", 42);
        t.rpc("types", 1.5, 7, "z", "yes", "9007199254740993").assertOk().assertJsonPath("result.c", "z").assertJsonPath("result.b", true);
        t.rpc("types", 1.5, 70000, "z", true, 1).assertStatus(400);
        t.rpc("types", 1.5, 7, "zz", true, 1).assertStatus(400);
        t.rpc("types", 1.5, 7, "z", "maybe", 1).assertStatus(400);

        // R2-10: JSON depth and trailing data
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 300; i++) deep.append('[');
        try { LynJson.parse(deep.toString()); ok(false, "Deep JSON must be refused"); } catch (IllegalArgumentException expected) { /* ok */ }
        StringBuilder okDepth = new StringBuilder();
        for (int i = 0; i < 100; i++) okDepth.append('[');
        for (int i = 0; i < 100; i++) okDepth.append(']');
        ok(LynJson.parse(okDepth.toString()) instanceof List, "Reasonable nesting still parses");
        for (String bad : new String[] { "{\"a\":1} x", "\"\\u12\"", "-", "[1,]x" }) {
            try { LynJson.parse(bad); ok(false, "Malformed JSON must be refused: " + bad); } catch (RuntimeException expected) { /* ok */ }
        }

        // R2-16: unexpected errors are masked but carry a reference that is logged
        app.config().dev = false;
        LynAppTester.Result boom = new LynAppTester(app).rpc("boom").assertStatus(500);
        ok(!boom.body().contains("internal detail") && String.valueOf(boom.jsonMap().get("ref")).matches("[0-9a-f]{1,12}"), "500 carries a log reference, not the message");

        // R2-11: uploads and static SVG
        byte[] png = new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 0, 0 };
        UploadedFile realPng = new UploadedFile("avatar", "me.png", "image/png", png);
        eq("image/png", realPng.detectedType(), "PNG sniffed");
        ok(realPng.safeName().matches("[0-9a-f]{32}\\.png"), "safeName is random with the detected extension");
        realPng.validate(1000, "image/png", "image/jpeg");
        UploadedFile fake = new UploadedFile("avatar", "me.png", "image/png", "<html><script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        eq("text/html", fake.detectedType(), "HTML sniffed");
        ok(fake.safeName().endsWith(".html"), "safeName follows the bytes, not the claim");
        try { fake.validate(1000, "image/*"); ok(false, "HTML posing as PNG must be refused"); } catch (LynErrors.ValidationError e) { eq(422, e.status, "Upload validation is a 422"); }
        UploadedFile svg = new UploadedFile("logo", "x.svg", "image/svg+xml", "<svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8));
        try { svg.validate(1000, "image/*"); ok(false, "SVG needs an exact allow"); } catch (LynErrors.ValidationError expected) { /* ok */ }
        svg.validate(1000, "image/svg+xml");
        try { realPng.validate(5, "image/png"); ok(false, "Size limit"); } catch (LynErrors.ValidationError expected) { /* ok */ }
        new LynAppTester(app).get("/logo.svg").assertOk().assertHeader("Content-Security-Policy", "sandbox");

        // R2-14: storage symlinks
        Path root = Files.createTempDirectory("lynj-sec2-disk-");
        Path outside = Files.createTempDirectory("lynj-sec2-out-");
        boolean linked = false;
        try { Files.createSymbolicLink(root.resolve("link"), outside); linked = true; } catch (Exception ignored) {}
        LynStorage.LocalDisk disk = new LynStorage.LocalDisk(root, "/u");
        if (linked) {
            try { disk.put("link/pwned.txt", "x"); ok(false, "Writes through a symlink must be refused"); } catch (IllegalArgumentException expected) { /* ok */ }
            ok(!Files.exists(outside.resolve("pwned.txt")), "Nothing written outside the root");
        }
        disk.put("a/b.txt", "ok");
        eq("ok", new String(disk.get("a/b.txt"), StandardCharsets.UTF_8), "Normal nested keys still work");

        // R2-15: STARTTLS required when asked; AUTH PLAIN to a loopback relay
        java.net.ServerSocket smtp = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        StringBuilder wire = new StringBuilder();
        Thread th = new Thread(() -> {
            for (int conn = 0; conn < 2; conn++) {
                try (java.net.Socket c = smtp.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
                    OutputStream out = c.getOutputStream();
                    out.write("220 test\r\n".getBytes(StandardCharsets.UTF_8));
                    String line;
                    boolean data = false;
                    while ((line = in.readLine()) != null) {
                        wire.append(line).append('\n');
                        if (data) { if (line.equals(".")) { data = false; out.write("250 queued\r\n".getBytes(StandardCharsets.UTF_8)); } continue; }
                        if (line.startsWith("EHLO")) out.write("250-test\r\n250 AUTH PLAIN\r\n".getBytes(StandardCharsets.UTF_8));
                        else if (line.startsWith("AUTH")) out.write("235 ok\r\n".getBytes(StandardCharsets.UTF_8));
                        else if (line.startsWith("DATA")) { data = true; out.write("354 go\r\n".getBytes(StandardCharsets.UTF_8)); }
                        else if (line.startsWith("QUIT")) { out.write("221 bye\r\n".getBytes(StandardCharsets.UTF_8)); break; }
                        else out.write("250 ok\r\n".getBytes(StandardCharsets.UTF_8));
                    }
                } catch (IOException ignored) {}
            }
        });
        th.start();
        try {
            new LynMail.SmtpDriver("127.0.0.1", smtp.getLocalPort(), "test").startTls().auth("u", "p")
                .deliver(new LynMail.Message("a@example.com", "b@example.com", "Hi", null, "x"));
            ok(false, "startTls() must fail when the server doesn't offer STARTTLS");
        } catch (RuntimeException e) {
            ok(e.getMessage().contains("STARTTLS"), "No plaintext fallback: " + e.getMessage());
        }
        new LynMail.SmtpDriver("127.0.0.1", smtp.getLocalPort(), "test").auth("u", "p")
            .deliver(new LynMail.Message("a@example.com", "b@example.com", "Hi", null, "x"));
        th.join(5000);
        smtp.close();
        String w = wire.toString();
        ok(!w.substring(0, w.indexOf("EHLO", 1) > 0 ? w.indexOf("EHLO", 1) : w.length()).contains("AUTH"), "No credentials sent when STARTTLS is missing");
        ok(w.contains("AUTH PLAIN " + Base64.getEncoder().encodeToString("\0u\0p".getBytes(StandardCharsets.UTF_8))), "AUTH PLAIN to a loopback relay");
    }

    private static String captureStderr(ThrowingRunnable body) throws Exception {
        PrintStream old = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        System.setErr(new PrintStream(buf, true, "UTF-8"));
        try { body.run(); } finally { System.setErr(old); }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void testBuildDirsAndDebugInfo() throws Exception {
        Path tmp = Files.createTempDirectory("lynj-bd-");
        Files.createDirectories(tmp.resolve("ui/api"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"navigation\":\"mpa\"}");
        Path fns = tmp.resolve("ui/api/fns.lynj");
        String good = String.join("\n",
            "public Map<String, Object> nul(int n) {",
            "    String label = n > 100 ? \"big\" : null;",
            "    return mapOf(\"len\", label.length());",
            "}",
            "public LynNode NulCaller() { return (<button onClick={() -> { nul(1); }}>x</button>); }");
        Java8.writeString(fns, good);
        LynApp app = LynApp.fromDir(tmp);
        LynProject proj = app.project();

        Path first = proj.buildDir();
        ok(first != null && Files.isDirectory(first), "Build directory exists while the build is live");
        ok(first.getFileName().toString().startsWith(BuildDirs.PREFIX), "Build directory keeps the lynj-build- prefix");
        ok(Files.isRegularFile(first.resolve(BuildDirs.LOCK_FILE)) && BuildDirs.isLive(first), "Build directory is locked and tracked");

        // Debug info: javac -g writes the LocalVariableTable, so names survive into debuggers and NPE messages
        Path cls;
        try (java.util.stream.Stream<Path> s = Files.walk(first)) {
            cls = s.filter(p -> p.toString().endsWith(".class")).findFirst().orElse(null);
        }
        ok(cls != null && new String(Files.readAllBytes(cls), StandardCharsets.ISO_8859_1).contains("LocalVariableTable"),
            "Generated classes carry the LocalVariableTable");
        String log = captureStderr(() -> new LynAppTester(app).rpc("nul", 1).assertStatus(500));
        int major = javaMajor();
        if (major >= 14) {
            ok(log.contains("\"label\" is null") && !log.contains("<local"), "NPE message names the .lynj variable:\n" + log);
        } else {
            ok(log.contains("NullPointerException"), "NPE logged");
        }

        // Rebuild: the replaced build's directory is deleted, the new one is live
        proj.rebuild();
        Path second = proj.buildDir();
        ok(second != null && !second.equals(first) && Files.isDirectory(second), "Rebuild makes a new build directory");
        ok(!Files.exists(first) && !BuildDirs.isLive(first), "Rebuild deletes the replaced build directory");

        // Failed build: its directory is deleted at once; the previous build's directory stays
        int liveBefore = BuildDirs.liveCount();
        Java8.writeString(fns, good.replace("String label = n > 100 ? \"big\" : null;", "int label = \"oops\";"));
        boolean threw = false;
        try { proj.rebuild(); } catch (CompileError e) { threw = true; }
        ok(threw, "Broken .lynj fails the build");
        eq(liveBefore, BuildDirs.liveCount(), "Failed build deletes its own directory at once");
        ok(second.equals(proj.buildDir()) && Files.isDirectory(second), "Previous build directory survives a failed build");

        // close(): the live build's directory goes too
        Java8.writeString(fns, good);
        proj.rebuild();
        Path third = proj.buildDir();
        ok(!Files.exists(second), "Recovering build deletes the old directory");
        proj.close();
        ok(!Files.exists(third) && proj.buildDir() == null, "close() deletes the live build directory");

        // Sweep (unit): only lock-file directories whose lock is free and that are older than a minute
        Path root = Files.createTempDirectory("lynj-sweep-");
        Path dead = makeBuildDir(root, "dead", true, true);
        Path legacy = makeBuildDir(root, "legacy", false, true);
        Path fresh = makeBuildDir(root, "fresh", true, false);
        Path held = makeBuildDir(root, "held", true, true);
        try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(held.resolve(BuildDirs.LOCK_FILE),
                StandardOpenOption.WRITE); java.nio.channels.FileLock l = ch.lock()) {
            eq(1, BuildDirs.sweepAbandoned(root), "Sweep deletes exactly the abandoned directory");
        }
        ok(!Files.exists(dead), "Abandoned directory (free lock) is deleted");
        ok(Files.isDirectory(legacy), "Directory without a lock file (older lyn-java) is left alone");
        ok(Files.isDirectory(fresh), "Directory younger than a minute is left alone");
        ok(Files.isDirectory(held), "Directory whose lock is held is left alone");

        // Real processes: a JVM that exits deletes its build directory; one killed with -9 leaves a directory the
        // next sweep removes, but only after the process is gone
        String javaBin = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("java.class.path");
        Path childTmp = Files.createTempDirectory("lynj-child-tmp-");
        Process check = new ProcessBuilder(javaBin, "-Djava.io.tmpdir=" + childTmp, "-cp", cp, "dev.lyn.cli.LynCli", "check", tmp.toString())
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(childTmp.resolve("check.log").toFile())).start();
        ok(check.waitFor(120, java.util.concurrent.TimeUnit.SECONDS) && check.exitValue() == 0,
            "lynj check runs in a child JVM: " + new String(Files.readAllBytes(childTmp.resolve("check.log")), StandardCharsets.UTF_8));
        eq(0, buildDirNames(childTmp).size(), "A JVM that exits normally leaves no lynj-build-* directory");

        int port;
        try (java.net.ServerSocket ss = new java.net.ServerSocket(0)) { port = ss.getLocalPort(); }
        Process serve = new ProcessBuilder(javaBin, "-Djava.io.tmpdir=" + childTmp, "-cp", cp, "dev.lyn.cli.LynCli", "serve", tmp.toString(),
                "--port", String.valueOf(port), "--host", "127.0.0.1")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(childTmp.resolve("serve.log").toFile())).start();
        try {
            Path childDir = null;
            long until = System.currentTimeMillis() + 120_000;
            while (childDir == null && System.currentTimeMillis() < until && serve.isAlive()) {
                for (String n : buildDirNames(childTmp)) {
                    Path d = childTmp.resolve(n);
                    if (Files.isRegularFile(d.resolve(BuildDirs.LOCK_FILE)) && Files.isDirectory(d.resolve("dev/lyn/compiled"))) childDir = d;
                }
                if (childDir == null) Thread.sleep(100);
            }
            ok(childDir != null, "Serving child JVM has a build directory: "
                + new String(Files.readAllBytes(childTmp.resolve("serve.log")), StandardCharsets.UTF_8));
            Files.setLastModifiedTime(childDir, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 3_600_000));
            eq(0, BuildDirs.sweepAbandoned(childTmp), "Sweep never deletes a running process's build directory");
            ok(Files.isDirectory(childDir), "Running process keeps its build directory");
            serve.destroyForcibly();
            ok(serve.waitFor(30, java.util.concurrent.TimeUnit.SECONDS), "Child JVM killed");
            ok(Files.isDirectory(childDir), "kill -9 runs no shutdown hook: the directory is left behind");
            eq(1, BuildDirs.sweepAbandoned(childTmp), "Next sweep deletes the killed process's directory");
            ok(!Files.exists(childDir), "Killed process's build directory is gone");
        } finally {
            serve.destroyForcibly();
        }
    }

    private static int javaMajor() {
        String v = System.getProperty("java.specification.version", "8");
        return v.startsWith("1.") ? Integer.parseInt(v.substring(2)) : Integer.parseInt(v.replaceAll("[^0-9].*$", ""));
    }

    private static Set<String> buildDirNames(Path root) throws IOException {
        Set<String> names = new TreeSet<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root, BuildDirs.PREFIX + "*")) {
            for (Path d : ds) names.add(d.getFileName().toString());
        }
        return names;
    }

    private static Path makeBuildDir(Path root, String tag, boolean withLock, boolean old) throws IOException {
        Path d = Files.createDirectories(root.resolve(BuildDirs.PREFIX + "1-" + tag));
        Files.createDirectories(d.resolve("dev/lyn/compiled"));
        if (withLock) Files.createFile(d.resolve(BuildDirs.LOCK_FILE));
        if (old) Files.setLastModifiedTime(d, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 3_600_000));
        return d;
    }

    /** Calls the browser-parity helpers from Java; the same calls run against runtime/java.js in Node. */
    static final class HelperProbe extends LynBase {
        static Map<String, Object> results() {
            List<Map<String, Object>> rows = listOf(
                mapOf("id", 3, "name", "bob", "age", "10"),
                mapOf("id", 1, "name", "Al", "age", 9),
                mapOf("id", 2, "name", "carl", "age", "100"),
                mapOf("id", 4, "name", "al", "age", 9.5));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("sortByAge", map(sortBy(rows, "age", false), x -> get(x, "id")));
            r.put("sortByAgeDesc", map(sortBy(rows, "age", true), x -> get(x, "id")));
            r.put("sortByName", map(sortBy(rows, "name", false), x -> get(x, "id")));
            r.put("sortByNameDesc", map(sortBy(rows, "name", true), x -> get(x, "id")));
            List<Object> xs = listOf(10, 20, 30, 40);
            r.put("slice13", slice(xs, 1, 3));
            r.put("sliceNeg", slice(xs, -5, 2));
            r.put("sliceOver", slice(xs, 2, 99));
            r.put("sliceBackwards", slice(xs, 3, 1));
            r.put("range", range(3, 6));
            r.put("rangeEmpty", range(5, 4));
            r.put("ceilDiv", listOf(ceilDiv(31, 15), ceilDiv(30, 15), ceilDiv(0, 15), ceilDiv(5, 0), ceilDiv("7", "2")));
            r.put("toInt", listOf(toInt("42.9"), toInt(-3.7), toInt("x"), toInt(null)));
            r.put("withKey", withKey(mapOf("a", 1), "b", 2));
            r.put("withKeyReplace", withKey(mapOf("a", 1, "b", 1), "a", 5));
            r.put("without", without(listOf(1, 2, 1, 3), 1));
            r.put("split", split("a,b,,c", ","));
            r.put("splitEmptySep", split("abc", ""));
            r.put("startsEnds", listOf(startsWith("lyn-java", "lyn"), endsWith("lyn-java", "java"), startsWith("x", "y")));
            r.put("minMaxSum", listOf(min(3, 1, 2), max(listOf(4, 9, 2)), sum(listOf(1, 2, 3.5)), min()));
            r.put("reverse", reverse(listOf(1, 2, 3)));
            r.put("keysValues", listOf(keys(mapOf("a", 1, "b", 2)), values(mapOf("a", 1, "b", 2))));
            return r;
        }
    }

    private static final String JS_PROBE = String.join("\n",
        "const jv = eval(require('fs').readFileSync(process.argv[2], 'utf8'))({ php: {}, global: {} });",
        "const rows = [{id:3,name:'bob',age:'10'},{id:1,name:'Al',age:9},{id:2,name:'carl',age:'100'},{id:4,name:'al',age:9.5}];",
        "const ids = (l) => l.map((x) => x.id);",
        "const xs = [10, 20, 30, 40];",
        "console.log(JSON.stringify({",
        "  sortByAge: ids(jv.sortBy(rows, 'age', false)), sortByAgeDesc: ids(jv.sortBy(rows, 'age', true)),",
        "  sortByName: ids(jv.sortBy(rows, 'name', false)), sortByNameDesc: ids(jv.sortBy(rows, 'name', true)),",
        "  slice13: jv.slice(xs, 1, 3), sliceNeg: jv.slice(xs, -5, 2), sliceOver: jv.slice(xs, 2, 99), sliceBackwards: jv.slice(xs, 3, 1),",
        "  range: jv.range(3, 6), rangeEmpty: jv.range(5, 4),",
        "  ceilDiv: [jv.ceilDiv(31, 15), jv.ceilDiv(30, 15), jv.ceilDiv(0, 15), jv.ceilDiv(5, 0), jv.ceilDiv('7', '2')],",
        "  toInt: [jv.toInt('42.9'), jv.toInt(-3.7), jv.toInt('x'), jv.toInt(null)],",
        "  withKey: jv.withKey({a: 1}, 'b', 2), withKeyReplace: jv.withKey({a: 1, b: 1}, 'a', 5),",
        "  without: jv.without([1, 2, 1, 3], 1), split: jv.split('a,b,,c', ','), splitEmptySep: jv.split('abc', ''),",
        "  startsEnds: [jv.startsWith('lyn-java', 'lyn'), jv.endsWith('lyn-java', 'java'), jv.startsWith('x', 'y')],",
        "  minMaxSum: [jv.min(3, 1, 2), jv.max([4, 9, 2]), jv.sum([1, 2, 3.5]), jv.min()],",
        "  reverse: jv.reverse([1, 2, 3]), keysValues: [jv.keys({a: 1, b: 2}), jv.values({a: 1, b: 2})],",
        "}));");

    /** Numbers compared as doubles: Java's 1 and 1.0 and JavaScript's 1 are the same value. */
    private static Object numbersAsDoubles(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof Map<?, ?>) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) m.put(String.valueOf(e.getKey()), numbersAsDoubles(e.getValue()));
            return m;
        }
        if (v instanceof Collection<?>) {
            List<Object> l = new ArrayList<>();
            for (Object o : (Collection<?>) v) l.add(numbersAsDoubles(o));
            return l;
        }
        return v;
    }

    private static void testBeginnerGuards() throws Exception {
        // 1. A <Component> no .lynj file defines is a build error at its tag, not a 500 on the first request
        Path proj = Files.createTempDirectory("lynj-guards-");
        Files.createDirectories(proj.resolve("ui/pages"));
        Files.createDirectories(proj.resolve("ui/components"));
        Java8.writeString(proj.resolve("lyn.json"), "{\"navigation\":\"mpa\"}");
        String page = "public LynNode Home() {\n"
            + "    boolean show = true;\n"
            + "    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();\n"
            + "    return (\n"
            + "        <main>\n"
            + "            <DataTable rows={rows} columns={listOf()} />\n"
            + "            {show ? <Widget /> : null}\n"
            + "            <Statusbadge label=\"x\" />\n"
            + "        </main>\n"
            + "    );\n"
            + "}\n";
        Java8.writeString(proj.resolve("ui/pages/index.lynj"), page);
        Java8.writeString(proj.resolve("ui/components/StatusBadge.lynj"),
            "public LynNode StatusBadge(String label) { return (<span>{label}</span>); }\n");
        String[] pageLines = page.split("\n");

        LynProject.CheckResult res = new LynProject(LynConfig.load(proj)).checkAll();
        ok(!res.ok(), "A missing component fails the check");
        List<Map<String, Object>> diags = res.diagnostics();
        eq(3, diags.size(), "One diagnostic per unknown tag (generics like List<Map<...>> are not tags): " + diags);
        eq(6, diags.get(0).get("line"), "<DataTable> line");
        eq(pageLines[5].indexOf("<DataTable") + 1, diags.get(0).get("col"), "<DataTable> column");
        ok(String.valueOf(diags.get(0).get("message")).contains("Unknown component <DataTable>")
            && String.valueOf(diags.get(0).get("message")).contains("lynj ui:add DataTable"), "Built-in component: says how to add it");
        eq(7, diags.get(1).get("line"), "JSX nested in an expression is checked too");
        eq(pageLines[6].indexOf("<Widget") + 1, diags.get(1).get("col"), "<Widget> column");
        ok(String.valueOf(diags.get(1).get("message")).contains("public LynNode Widget(...)"), "Unknown component: says how to define it");
        eq(8, diags.get(2).get("line"), "<Statusbadge> line");
        ok(String.valueOf(diags.get(2).get("message")).contains("Did you mean <StatusBadge>?"), "Case typo: suggests the defined name");

        ByteArrayOutputStream outB = new ByteArrayOutputStream(), errB = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outB, true, "UTF-8"), err = new PrintStream(errB, true, "UTF-8");
        eq(1, LynCli.run(new String[] { "check", proj.toString() }, out, err), "lynj check exits 1");
        ok(errB.toString("UTF-8").contains("index.lynj:6:" + (pageLines[5].indexOf("<DataTable") + 1) + ": Unknown component <DataTable>"),
            "lynj check prints file:line:col: " + errB);
        boolean failed = false;
        try { new LynAppTester(LynApp.fromDir(proj)).get("/"); } catch (CompileError ce) { failed = ce.getMessage().contains("Unknown component <DataTable>"); }
        ok(failed, "Serving the project reports the same build error");

        eq(0, LynCli.run(new String[] { "ui:add", "DataTable", proj.toString() }, out, err), "ui:add DataTable");
        Java8.writeString(proj.resolve("ui/pages/index.lynj"), page.replace("<Statusbadge", "<StatusBadge"));
        Java8.writeString(proj.resolve("ui/components/Widget.lynj"), "public LynNode Widget() { return (<b>w</b>); }\n");
        outB.reset(); errB.reset();
        eq(0, LynCli.run(new String[] { "check", proj.toString() }, out, err), "Fixed project passes: " + errB);
        new LynAppTester(LynApp.fromDir(proj)).get("/").assertOk().assertSee("<b>w</b>");

        // 2. `new` in browser code: collections become arrays/objects, exceptions Error, the rest a located build error
        dev.lyn.compiler.JavaToJs j2j = new dev.lyn.compiler.JavaToJs(Collections.<dev.lyn.compiler.JsxAst.JsxNode>emptyList(),
            Collections.<String>emptySet(), Collections.<String, String>emptyMap(), Collections.<String>emptySet(),
            Collections.<String, Integer>emptyMap(), Collections.<String>emptySet());
        eq("[]", j2j.emitExpr("new ArrayList<Object>()"), "new ArrayList<Object>()");
        eq("[]", j2j.emitExpr("new java.util.ArrayList<>()"), "Qualified type");
        eq("({})", j2j.emitExpr("new HashMap<String, List<Map<String, Object>>>()"), "Nested generics");
        eq("Array.from((xs) || [])", j2j.emitExpr("new ArrayList<>(xs)"), "List copy");
        eq("__pe.jv.copyMap(m)", j2j.emitExpr("new LinkedHashMap<>(m)"), "Map copy (in m's key order)");
        eq("__pe.jv.sortedMap(m)", j2j.emitExpr("new TreeMap<>(m)"), "TreeMap copy (keys sorted)");
        // mapOf: a plain object literal when JS keeps its keys in the order written, else one built in that order
        eq("({\"1\": 1, \"2\": 2, \"a\": 3})", j2j.emitExpr("mapOf(1, 1, \"2\", 2, \"a\", 3)"), "Keys already in JS's order: a literal");
        eq("__pe.php.object([[\"b\", 1], [\"10\", 2]])", j2j.emitExpr("mapOf(\"b\", 1, \"10\", 2)"), "An integer key after a string one: built in order");
        eq("__pe.php.object([[\"a\", 1], [__pe.jv.key(k), 2]])", j2j.emitExpr("mapOf(\"a\", 1, k, 2)"), "A computed key: its String.valueOf");
        eq("({\"1.5\": 1, \"2.0\": 2, \"null\": 3})", j2j.emitExpr("mapOf(1.5, 1, 2.0, 2, null, 3)"), "Literal keys as String.valueOf writes them");
        eq("__pe.php.object([[\"__proto__\", 1]])", j2j.emitExpr("mapOf(\"__proto__\", 1)"), "__proto__ can't be a literal's key");
        eq("[5, 1.5, 2, 1000, 0x1F, 0o10, 1e3]", j2j.emitExpr("listOf(5L, 1.5d, 2f, 1_000, 0x1FL, 010, 1e3)"), "Number literals: suffixes and underscores go, octal is 0o");
        eq("Array.from(new Set(Array.from((xs) || [])))", j2j.emitExpr("new HashSet<>(xs)"), "Set copy de-duplicates");
        eq("__pe.jv.exc(\"IllegalArgumentException\", \"bad\")", j2j.emitExpr("new IllegalArgumentException(\"bad\")"), "Exception -> an Error that knows its Java type");
        eq("new Date()", j2j.emitExpr("new Date()"), "Browser constructors stay");
        String probe = "globalThis.__pe = { jv: eval(require('fs').readFileSync(" + LynJson.quote(Paths.get("runtime/java.js").toAbsolutePath().toString())
            + ", 'utf8'))({ php: {}, global: {} }) }; const xs=[1,2,2], m={a:1}; console.log(JSON.stringify([" + j2j.emitExpr("new ArrayList<>(xs)") + ", "
            + j2j.emitExpr("new ArrayList<>(16)") + ", " + j2j.emitExpr("new HashSet<>(xs)") + ", " + j2j.emitExpr("new HashMap<>(m)")
            + ", " + j2j.emitExpr("new HashMap<>(16)") + "]));";
        eq("[[1,2,2],[],[1,2],{\"a\":1},{}]", runProcess(Java8.listOf("node", "-e", probe)).trim(), "Translations behave like the Java (capacity args are ignored)");
        failed = false;
        try { j2j.emitExpr("new BigDecimal(\"1\")"); } catch (dev.lyn.compiler.JavaToJs.UnsupportedCode u) { failed = u.getMessage().contains("cannot run in the browser"); }
        ok(failed, "Unknown types are refused");
        String calc = "public LynNode Calc() {\n"
            + "    int total = state(0);\n"
            + "    return (\n"
            + "        <button onClick={() -> { total = new java.math.BigDecimal(\"1\").intValue(); }}>{total}</button>\n"
            + "    );\n"
            + "}\n";
        CompileError located = null;
        try { FileCompiler.compileSource(calc, "Calc.lynj", "T_NewCalc"); } catch (CompileError ce) { located = ce; }
        ok(located != null, "`new BigDecimal` in a handler is a compile error");
        eq(4, located.line, "...at the handler's line");
        eq(calc.split("\n")[3].indexOf("new java.math.BigDecimal") + 1, located.col, "...and column");
        ok(located.rawMessage.contains("`new java.math.BigDecimal(...)` cannot run in the browser"), "Message names the expression");

        // 3. Validation: the message is the field problem, the fields travel in data.errors, fieldErrors() reads them
        eq("The given data was invalid.", LynErrors.ValidationError.summary(new LinkedHashMap<String, Object>()), "Empty summary");
        eq("a is bad", LynErrors.ValidationError.summary(Java8.<String, Object>linkedMap("a", "a is bad")), "One error");
        eq("a is bad (and 1 more error)", LynErrors.ValidationError.summary(Java8.<String, Object>linkedMap("a", "a is bad", "b", "b is bad")), "Two");
        eq("a is bad (and 2 more errors)", LynErrors.ValidationError.summary(Java8.<String, Object>linkedMap(
            "a", Java8.listOf("a is bad", "a again"), "b", "x", "c", "y")), "Lists use their first message");

        java.lang.reflect.Method fe = LynBase.class.getDeclaredMethod("fieldErrors", Object.class);
        fe.setAccessible(true);
        eq(Java8.<String, Object>linkedMap("email", "email must be a valid email", "name", "first"),
            fe.invoke(null, new LynErrors.ValidationError(Java8.<String, Object>linkedMap("email", "email must be a valid email", "name", Java8.listOf("first", "second")))),
            "fieldErrors(ValidationError) on the server");
        eq(new LinkedHashMap<String, Object>(), fe.invoke(null, new IllegalStateException("x")), "fieldErrors(other) is empty");

        Path jvProbe = Files.createTempFile("lynj-fe-", ".js");
        Java8.writeString(jvProbe, "const jv = eval(require('fs').readFileSync(process.argv[2], 'utf8'))({ php: {}, global: {} });\n"
            + "console.log(JSON.stringify([jv.fieldErrors({ data: { errors: { email: 'bad', name: ['first', 'second'] } } }),"
            + " jv.fieldErrors(new Error('x')), jv.fieldErrors(null)]));\n");
        eq("[{\"email\":\"bad\",\"name\":\"first\"},{},{}]",
            runProcess(Java8.listOf("node", jvProbe.toString(), Paths.get("runtime/java.js").toAbsolutePath().toString())).trim(),
            "fieldErrors in the browser = on the server");
        Files.deleteIfExists(jvProbe);

        LynApp app = LynApp.fromDir(Paths.get("test/fixtures/handler-errors").toAbsolutePath());
        LynAppTester t = new LynAppTester(app);
        t.rpc("saveContact", Java8.mapOf("name", "Ada", "email", "nope"))
            .assertStatus(422)
            .assertJsonPath("error", "email must be a valid email")
            .assertJsonPath("errors.email", "email must be a valid email")
            .assertJsonPath("data.errors.email", "email must be a valid email");
        t.rpc("saveContact", Java8.mapOf("name", "", "email", "nope"))
            .assertStatus(422)
            .assertJsonPath("error", "name is required (and 1 more error)");
        t.rpc("saveContact", Java8.mapOf("name", "Ada", "email", "ada@example.com")).assertOk().assertJsonPath("result.saved", "Ada");

        // A real browser runtime: fieldErrors(err), err.getMessage(), new ArrayList/HashMap and throw in handlers
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            String output = runProcess(Java8.listOf("node", Paths.get("test/node_handler_errors_test.mjs").toAbsolutePath().toString(), srv.baseUrl()));
            ok(output.contains("NODE HANDLER ERRORS E2E PASSED!"), "Node handler errors E2E:\n" + output);
        } finally {
            srv.stop();
        }
    }

    private static String runProcess(List<String> cmd) throws Exception {
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
        int code = proc.waitFor();
        if (code != 0) throw new AssertionError(String.join(" ", cmd) + " exited " + code + ":\n" + output);
        return output;
    }

    private static void testUiComponents() throws Exception {
        // Catalog: every built-in ships and compiles to the component it is named after
        eq(Java8.listOf("DataTable", "Pagination", "VirtualList", "CrudPanel"), new ArrayList<>(dev.lyn.ui.UiKit.catalog().keySet()), "Catalog order");
        for (dev.lyn.ui.UiKit.Entry e : dev.lyn.ui.UiKit.catalog().values()) {
            eq(Java8.listOf(e.name), dev.lyn.ui.UiKit.componentNames(e.source(), e.name + ".lynj"), e.name + " compiles");
        }
        eq("DataTable", dev.lyn.ui.UiKit.find("datatable").name, "Lookup ignores case");

        // ui:list / ui:add --all into a project made from the demo fixture
        Path proj = Files.createTempDirectory("lynj-ui-");
        Path fixture = Paths.get("test/fixtures/ui-components").toAbsolutePath();
        try (java.util.stream.Stream<Path> s = Files.walk(fixture)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path dst = proj.resolve(fixture.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(dst); else Files.copy(p, dst);
            }
        }
        ByteArrayOutputStream outB = new ByteArrayOutputStream(), errB = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outB, true, "UTF-8"), err = new PrintStream(errB, true, "UTF-8");
        eq(0, LynCli.run(new String[] { "ui:list" }, out, err), "ui:list");
        String listing = outB.toString("UTF-8");
        ok(listing.contains("DataTable") && listing.contains("VirtualList") && listing.contains("CrudPanel") && listing.contains("Pagination"), "ui:list names all four");
        eq(0, LynCli.run(new String[] { "ui:add", "--all", proj.toString() }, out, err), "ui:add --all: " + errB);
        for (String n : Java8.listOf("DataTable", "Pagination", "VirtualList", "CrudPanel")) {
            Path f = proj.resolve("ui/components/" + n + ".lynj");
            eq(dev.lyn.ui.UiKit.find(n).source(), Java8.readString(f), "ui:add copied " + n);
        }
        errB.reset();
        eq(1, LynCli.run(new String[] { "ui:add", "DataTable", proj.toString() }, out, err), "ui:add refuses to overwrite");
        ok(errB.toString("UTF-8").contains("--force"), "Overwrite error names --force");
        eq(0, LynCli.run(new String[] { "ui:add", "datatable", proj.toString(), "--force" }, out, err), "ui:add --force");
        eq(1, LynCli.run(new String[] { "ui:add", "Nope", proj.toString() }, out, err), "Unknown component is refused");

        // ui:export -> ui:install round trip; foreign and broken bundles are refused
        Path bundleFile = proj.resolve("dist/ui/Pager.lyn-ui.json");
        eq(0, LynCli.run(new String[] { "ui:export", proj.resolve("ui/components/Pagination.lynj").toString(),
            "--name=Pager", "--out=" + bundleFile, "--version=2.1.0", "--tags=nav,ssr" }, out, err), "ui:export");
        Map<String, Object> bundle = LynJson.parseObject(Java8.readString(bundleFile));
        eq("lyn-ui/v1", bundle.get("schema"), "Bundle schema");
        eq("lynj", bundle.get("language"), "Bundle language");
        eq("2.1.0", bundle.get("version"), "Bundle version");
        eq(Java8.listOf("Pagination"), bundle.get("components"), "Bundle lists its components");
        eq(Java8.listOf("nav", "ssr"), bundle.get("tags"), "Bundle tags");
        Path other = Files.createTempDirectory("lynj-ui-other-");
        Java8.writeString(other.resolve("lyn.json"), "{}");
        eq(0, LynCli.run(new String[] { "ui:install", bundleFile.toString(), other.toString() }, out, err), "ui:install: " + errB);
        eq(dev.lyn.ui.UiKit.find("Pagination").source(), Java8.readString(other.resolve("ui/components/Pager.lynj")), "Installed source");
        boolean refused = false;
        try { dev.lyn.ui.UiKit.install("{\"schema\":\"lyn-ui/v1\",\"name\":\"X\",\"source\":\"<?php function X() {}\"}", other, false); }
        catch (IllegalArgumentException e) { refused = e.getMessage().contains("PHP"); }
        ok(refused, "A Lyn for PHP bundle is refused");
        refused = false;
        try { dev.lyn.ui.UiKit.install("{\"schema\":\"lyn-ui/v1\",\"language\":\"lynj\",\"name\":\"../evil\",\"source\":\"x\"}", other, false); }
        catch (IllegalArgumentException e) { refused = e.getMessage().contains("Invalid component name"); }
        ok(refused, "Bundle names cannot escape the components directory");
        refused = false;
        try { dev.lyn.ui.UiKit.install("{\"schema\":\"other/v9\"}", other, false); }
        catch (IllegalArgumentException e) { refused = e.getMessage().contains("schema"); }
        ok(refused, "Unknown schema is refused");

        // Server rendering of the demo page
        LynApp app = LynApp.fromDir(proj);
        String html = new LynAppTester(app).get("/").assertStatus(200).body();
        String plain = html.replaceAll("<!--[^>]*-->", "").replaceAll("<[^>]+>", "");
        ok(plain.contains("Showing 1–15 of 40"), "DataTable SSR range");
        ok(plain.contains("Window 1–17 of 10000"), "VirtualList SSR window");
        ok(plain.contains("3 total") && plain.contains("Grace 1"), "CrudPanel SSR rows");
        ok(html.contains("<a href=\"/people?page=5\" aria-current=\"page\""), "Pagination marks the current page");
        ok(!html.contains(" key=\""), "key props never reach the HTML");
        ok(html.contains("<!--pe:t:1-->3<!--/pe:t:1--> total"), "A text binding ends before the static text after it");
        ok(html.contains("data-pe-comp=\"DataTable\"") && html.contains("data-pe-comp=\"VirtualList\"")
            && html.contains("data-pe-comp=\"CrudPanel\"") && !html.contains("data-pe-comp=\"Pagination\""), "Pagination is static, the others are islands");

        // Translator: an assigned ternary stays one assignment; derived values are computed once per update
        String js = FileCompiler.compileSource(String.join("\n",
            "public LynNode Flip() {",
            "    String dir = state(\"ASC\");",
            "    int n = state(1);",
            "    int twice = n * 2;",
            "    return (<button onClick={() -> { dir = eq(dir, \"ASC\") ? \"DESC\" : \"ASC\"; n += twice; }}>{dir} {twice}</button>);",
            "}"), "Flip.lynj", "F_flip").jsComponents().get("Flip");
        ok(js.contains("s.dir = (__pe.jv.truthy(__pe.jv.eq(s.dir, \"ASC\")) ? (\"DESC\") : (\"ASC\"))"), "Ternary assignment:\n" + js);
        ok(js.contains("s.n += __pe.d(s, \"twice\", () => (s.n * 2))"), "Compound assignment reads a memoized derived value:\n" + js);

        // Java and browser helpers agree
        Path probe = Files.createTempFile("lynj-jv-probe", ".cjs");
        Java8.writeString(probe, JS_PROBE);
        String nodeOut = runProcess(Java8.listOf("node", probe.toString(), Paths.get("runtime/java.js").toAbsolutePath().toString()));
        Object fromJs = numbersAsDoubles(LynJson.parse(nodeOut.trim()));
        Object fromJava = numbersAsDoubles(LynJson.parse(LynJson.stringify(HelperProbe.results())));
        @SuppressWarnings("unchecked") Map<String, Object> jsMap = (Map<String, Object>) fromJs;
        @SuppressWarnings("unchecked") Map<String, Object> javaMap = (Map<String, Object>) fromJava;
        for (String k : javaMap.keySet()) eq(jsMap.get(k), javaMap.get(k), "Helper parity (Java = browser): " + k);
        eq(Java8.listOf(1.0, 4.0, 3.0, 2.0), javaMap.get("sortByAge"), "sortBy compares numeric strings as numbers");
        eq(Java8.listOf(1.0, 4.0, 3.0, 2.0), javaMap.get("sortByName"), "sortBy is case-insensitive and stable");

        // A real browser runtime drives every component
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            String output = runProcess(Java8.listOf("node", Paths.get("test/node_ui_components_test.mjs").toAbsolutePath().toString(), srv.baseUrl()));
            ok(output.contains("NODE UI COMPONENTS E2E PASSED!"), "Node UI components E2E:\n" + output);
        } finally {
            srv.stop();
            app.project().close();
        }
    }

    private static void testSourceMapping() throws Exception {
        // Unit: a multi-line JSX block must not shift the lines of code after it
        String src = String.join("\n",
            "public LynNode Card(String title) {",                       // 1
            "    return (",                                              // 2
            "        <div class=\"card\">",                              // 3
            "            <h2>{title}</h2>",                              // 4
            "        </div>",                                            // 5
            "    );",                                                    // 6
            "}",                                                         // 7
            "public Map<String, Object> boom(int n) {",                  // 8
            "    int x = 10 / n;",                                       // 9
            "    return mapOf(\"x\", x);",                               // 10
            "}");
        FileCompiler.CompiledFile cf = FileCompiler.compileSource(src, "ui/api/map.lynj", "F_map_unit");
        String[] gen = cf.javaCode().split("\n", -1);
        int divLine = -1;
        for (int i = 0; i < gen.length; i++) if (gen[i].contains("10 / n")) divLine = i + 1;
        eq(9, cf.sourceLine(divLine), "Function body line maps through a preceding multi-line JSX block");
        int retLine = -1;
        for (int i = 0; i < gen.length; i++) if (gen[i].contains("class=\\\"card\\\"")) retLine = i + 1;
        eq(3, cf.sourceLine(retLine), "Markup maps to its own line");
        eq(0, cf.sourceLine(1), "Generated package line is framework code");

        Path tmp = Files.createTempDirectory("lynj-map-");
        Files.createDirectories(tmp.resolve("ui/api"));
        Files.createDirectories(tmp.resolve("ui/pages"));
        Java8.writeString(tmp.resolve("lyn.json"), "{\"navigation\":\"mpa\"}");
        Java8.writeString(tmp.resolve("ui/api/fns.lynj"), String.join("\n",
            "// helpers",                                                         // 1
            "public Map<String, Object> boom(int n) {",                           // 2
            "    int x = 10 / n;",                                                // 3
            "    return mapOf(\"x\", x);",                                        // 4
            "}",                                                                  // 5
            "public Map<String, Object> inLambda() {",                            // 6
            "    List<Object> xs = Java8.listOf(1, 0);",                          // 7
            "    List<Object> out = new ArrayList<>();",                          // 8
            "    xs.forEach(v -> {",                                              // 9
            "        out.add(10 / ((Number) v).intValue());",                     // 10
            "    });",                                                            // 11
            "    return mapOf(\"out\", out);",                                    // 12
            "}",
            "public LynNode FnCallers() { return (<div><button onClick={() -> { boom(1); }}>a</button>"
                + "<button onClick={() -> { inLambda(); }}>b</button></div>); }"));
        Java8.writeString(tmp.resolve("ui/pages/broken.lynj"), String.join("\n",
            "public LynNode BrokenPage() {",                                      // 1
            "    String q = Page.query(\"q\");",                                  // 2
            "    String upper =",                                                 // 3
            "        q.toUpperCase();",                                           // 4
            "    return (<p>{upper}</p>);",                                       // 5
            "}"));
        LynApp app = LynApp.fromDir(tmp); // dev mode

        // Runtime: RPC stack trace (log) names the .lynj file and line, lambdas included
        String log = captureStderr(() -> new LynAppTester(app).rpc("boom", 0).assertStatus(500));
        ok(log.contains("(ui/api/fns.lynj:3)") && log.contains(" at ui/api/fns.lynj:3 in boom()"), "RPC frame mapped:\n" + log);
        ok(!log.matches("(?s).*F_[0-9a-z_]+\\.java:\\d+\\).*\\bboom\\b.*"), "No generated-file frame for boom");
        String lam = captureStderr(() -> new LynAppTester(app).rpc("inLambda").assertStatus(500));
        ok(lam.contains("(ui/api/fns.lynj:10)") && lam.contains("at ui/api/fns.lynj:10 in inLambda()"), "Lambda frame mapped:\n" + lam);

        // Runtime: page render error, multi-line statement; the dev error page shows the location
        String[] page = new String[1];
        String plog = captureStderr(() -> page[0] = new LynAppTester(app).get("/broken").assertStatus(500).body());
        ok(plog.contains("(ui/pages/broken.lynj:4)"), "Page frame mapped to the exact line of a multi-line statement:\n" + plog);
        ok(page[0].contains("ui/pages/broken.lynj:4 in BrokenPage()"), "Dev error page shows the .lynj location");

        // Production: location only in the server log, never in the response
        app.config().dev = false;
        String[] prodBody = new String[1];
        String prodLog = captureStderr(() -> prodBody[0] = new LynAppTester(app).rpc("boom", 0).assertStatus(500).body());
        ok(prodLog.contains("ui/api/fns.lynj:3") && !prodBody[0].contains("lynj"), "Production keeps locations in the log only");
        app.config().dev = true;

        // Hot reload replaces the mapping (old generated classes are dropped)
        String oldFqcn = app.project().compiledFiles().values().iterator().next().fqcn();
        ok(LynSourceMap.sourceFile(oldFqcn) != null, "Compiled classes are registered");
        app.project().rebuild();
        ok(LynSourceMap.sourceFile(oldFqcn) == null, "Rebuild unregisters the previous build's classes");

        // javac errors: every error at its .lynj line, through lynj check as well
        Java8.writeString(tmp.resolve("ui/api/fns.lynj"), String.join("\n",
            "public Map<String, Object> a() {",                                   // 1
            "    String s = 5;",                                                  // 2
            "    return mapOf();",                                                // 3
            "}",                                                                  // 4
            "public Map<String, Object> b() {",                                   // 5
            "    int n = \"x\";",                                                 // 6
            "    return mapOf();",                                                // 7
            "}"));
        try {
            app.project().rebuild();
            ok(false, "Type errors must fail the build");
        } catch (LynErrors.CompileError ce) {
            ok(ce.file.endsWith("fns.lynj") && ce.line == 2, "First javac error at fns.lynj:2 (got " + ce.file + ":" + ce.line + ")");
            ok(ce instanceof LynErrors.CompileErrors && ((LynErrors.CompileErrors) ce).errors.size() == 2
                && ((LynErrors.CompileErrors) ce).errors.get(1).line == 6, "Both javac errors mapped");
            ok(!ce.getMessage().contains("lynj-build-") && !ce.getMessage().contains(".java:"), "No generated paths in the message: " + ce.getMessage());
        }
        LynProject.CheckResult chk = new LynProject(LynConfig.load(tmp)).checkAll();
        ok(!chk.ok() && chk.diagnostics().size() == 2 && Integer.valueOf(6).equals(chk.diagnostics().get(1).get("line"))
            && String.valueOf(chk.diagnostics().get(0).get("file")).endsWith("fns.lynj"), "lynj check reports each javac error at its .lynj line: " + chk.diagnostics());

        // Analyzer errors after a multi-line JSX block report the right line too
        try {
            FileCompiler.compileSource(String.join("\n",
                "public LynNode A() {",          // 1
                "    return (",                  // 2
                "        <div>",                 // 3
                "            hi",                // 4
                "        </div>",                // 5
                "    );",                        // 6
                "}",                             // 7
                "public LynNode B() {",          // 8
                "    String u = \"\";",          // 9
                "    return (<a onclick={u}>x</a>);",
                "}"), "ui/pages/two.lynj", "F_map_two");
            ok(false, "onclick={u} must not compile");
        } catch (LynErrors.CompileError ce) {
            eq(10, ce.line, "Analyzer error at the attribute's own line, after a multi-line JSX block");
        }
    }

}
