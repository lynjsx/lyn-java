package dev.lyn;

import dev.lyn.cli.LynCli;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.service.LynService;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Feature alignment with the other Lyn ports (2026-12-18): what /_lyn/rpc exposes, values bound (never spliced) on the
 * sqlite3 CLI driver and its transactions, and workers that load the app (lynj queue:work, lynj serve).
 */
public final class AlignTest {
    private static int assertions = 0;
    /** The ports this suite may listen on (4720-4739). */

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("AlignTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        runIsolated(AlignTest::rpcServesOnlyWhatBrowserCodeCalls);
        runIsolated(AlignTest::oneNamePerServerFunctionAndComponent);
        runIsolated(AlignTest::commentsInMarkup);
        runIsolated(AlignTest::packageInEveryFile);
        runIsolated(AlignTest::browserHelpersBringWhatTheyUse);
        runIsolated(AlignTest::sqliteCliBindsValues);
        runIsolated(AlignTest::sqliteCliTransactions);
        runIsolated(AlignTest::queueWorkLoadsTheApp);
        runIsolated(AlignTest::serveRunsAQueueWorker);
        runIsolated(AlignTest::queueUniqueKeysAndLeases);
        runIsolated(AlignTest::mailApisAndQueuedMail);
        runIsolated(AlignTest::scheduleLocksAndCommands);
        runIsolated(AlignTest::signInTokensAndOAuth);
        runIsolated(AlignTest::storageLinksAndDiskOperations);
        runIsolated(AlignTest::serverContextAndPolicies);
        runIsolated(AlignTest::typedPageQueryValues);
        runIsolated(AlignTest::perRouteMiddleware);
        runIsolated(AlignTest::makeGenerators);
        runIsolated(AlignTest::queryBuilderJoinsGroupsAndUpserts);
        runIsolated(AlignTest::softDeletedRowsStayAway);
        runIsolated(AlignTest::unknownOperatorsAreRefused);
        runIsolated(AlignTest::sqlPerDialect);
        runIsolated(AlignTest::schemaAndMigrateCommands);
        runIsolated(AlignTest::modelRelationsHiddenAndSoftDeletes);
        runIsolated(AlignTest::serviceFunctionsRunOnTheirNode);
        runIsolated(AlignTest::splitStartsTheServices);
        runIsolated(AlignTest::liveEventsThroughASharedStore);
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
        dev.lyn.cache.LynCache.reset();
        LynDb.reset();
        dev.lyn.auth.LynAuth.reset();
        dev.lyn.auth.LynAuth.setSecret("align-test-secret-0123456789abcdef0123");
        LynEnv.clear();
        LynService.reset();
        dev.lyn.storage.LynStorage.reset();
        dev.lyn.runtime.LynContext.reset();
        LynQueue.reset();
        LynSchedule.reset();
        LiveHub.resetGlobal();
    }

    static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("AlignTest assertion failed: " + msg);
    }

    static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("AlignTest: " + msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static Path project(String... files) throws IOException {
        Path tmp = Files.createTempDirectory("lynj-align-");
        Java8.writeString(tmp.resolve("lyn.json"), "{\"navigation\":\"mpa\",\"dev\":false,\"studio\":false}");
        for (int i = 0; i + 1 < files.length; i += 2) {
            Path p = tmp.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return tmp;
    }

    // ---------------------------------------------------------------------------------------------
    // /_lyn/rpc serves only what browser code calls (as Lyn PHP)

    /** `package shop.ui.pages;` at the top of a .lynj file is the file's namespace. */
    private static void packageInEveryFile() throws Exception {
        String card = "public LynNode Card(String title) {\n    return (<b class=\"card\">{title}</b>);\n}\n";
        String home = "public LynNode Home() {\n    boolean open = state(false);\n    String msg = state(\"\");\n"
            + "    return (<main><Card title=\"Tea\" /><button onClick={() -> { msg = saveNote(\"x\"); open = true; }}>Save</button>{msg}{open ? <p class=\"open\">open</p> : null}</main>);\n}\n";
        LynApp app = LynApp.fromDir(project(
            "ui/pages/index.lynj", "// The home page\npackage shop.ui.pages;\n\nimport java.util.*;\n\n" + home,
            "ui/components/card.lynj", "package shop.ui.components;\n\n" + card,
            "ui/api/notes.lynj", "package shop.ui.api;\n\npublic String saveNote(String text) {\n    return \"saved \" + text;\n}\n"));
        LynResponse res = app.handle(new LynRequest("GET", "/", "", new HashMap<>(), new byte[0], "127.0.0.1"));
        eq(200, res.status, "a page in a package renders");
        ok(new String(res.bodyBytes, StandardCharsets.UTF_8).contains("<b class=\"card\">Tea</b>"), "with a component of another package");

        String bad = "public LynNode Home() {\n    return (<p onclick={() -> { }}>x</p>);\n}\n";
        eq(compileError("\n\n" + bad).line, compileError("package shop.ui;\n\n" + bad).line, "line numbers stay those of the file");

        String[][] refused = {
            { "package goes first", card + "package shop.ui;\n" },
            { "package goes first", "import java.util.*;\npackage shop.ui;\n" + card },
            { "package goes first", "@Auth\npackage shop.ui;\n" + card },
            { "in shop.ui already", "package shop.ui;\npackage shop.api;\n" + card },
            { "Write the namespace as package", "package shop.ui {\n" + card + "}\n" },
            { "give the file your own", "package dev.lyn.runtime;\n" + card },
        };
        for (String[] r : refused) ok(String.valueOf(compileError(r[1]).getMessage()).contains(r[0]), r[0] + " for: " + r[1]);
    }

    private static LynErrors.CompileError compileError(String source) {
        try { dev.lyn.compiler.FileCompiler.compileSource(source, "a.lynj", "A"); } catch (LynErrors.CompileError e) { return e; }
        throw new AssertionError("AlignTest: compiled, but should not: " + source);
    }

    /** {/* a note *&#47;} is left out: it was code that javac refused. */
    private static void commentsInMarkup() throws Exception {
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", "public LynNode Home() {\n    int n = state(1);\n    return (\n        <div>\n            {/* it's a note */}{/* say \"one */}{/* } */}\n"
            + "            {\n                // a line that isn't code\n            }\n            <b title=\"{/* text */}\">{n /* the number's value */}</b>\n"
            + "            <button onClick={() -> { n = n + 1; }}>+</button>\n        </div>\n    );\n}\n"));
        String html = new String(app.handle(new LynRequest("GET", "/", "", new HashMap<>(), new byte[0], "127.0.0.1")).bodyBytes, StandardCharsets.UTF_8);
        ok(html.contains("title=\"{/* text */}\"") && html.contains("1<!--"), "the page renders: " + html);
        ok(!html.contains("a note") && !html.contains("say ") && !html.contains("isn't code"), "without the comments");
    }

    /** The browser and other files know a server function or component by its name: an open one must not replace a guarded one. */
    private static void oneNamePerServerFunctionAndComponent() throws Exception {
        String home = "public LynNode Home() { return (<p>home</p>); }";
        String guarded = "@Permission(\"wipe.all\")\npublic String wipe() { return \"GUARDED\"; }\npublic LynNode GuardedBox() { return (<button onClick={() -> { wipe(); }}>a</button>); }";
        String open = "public String wipe() { return \"OPEN\"; }\npublic LynNode OpenBox() { return (<button onClick={() -> { wipe(); }}>z</button>); }";
        String[][] refused = {
            { "wipe() is also defined at", "ui/api/a.lynj", guarded, "ui/api/z.lynj", open },
            { "wipe() is also defined at", "ui/api/a.lynj", open, "ui/api/z.lynj", guarded },
            { "wipe() is also defined at", "ui/api/a.lynj", guarded + "\npublic String wipe(int id) { return \"OPEN\"; }" },
            { "<Home> is also defined at", "ui/components/home.lynj", home },
        };
        for (String[] r : refused) {
            List<String> files = new ArrayList<>(Arrays.asList("ui/pages/index.lynj", home));
            files.addAll(Arrays.asList(r).subList(1, r.length));
            String error = "";
            try { LynApp.fromDir(project(files.toArray(new String[0]))); } catch (RuntimeException e) { error = String.valueOf(e.getMessage()); }
            ok(error.contains(r[0]), "two of one name are a compile error: " + error);
        }
        // Endpoints are known by their URL, private functions by their file
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", home,
            "ui/api/a.lynj", "private String slug() { return \"a\"; }\n@Route(\"/api/a\")\npublic String index() { return slug(); }",
            "ui/api/b.lynj", "private String slug() { return \"b\"; }\n@Route(\"/api/b\")\npublic String index() { return slug(); }"));
        new LynAppTester(app).get("/api/a").assertOk().assertSee("a");
        new LynAppTester(app).get("/api/b").assertOk().assertSee("b");
        assertions += 2;
    }

    /**
     * A page gets only the browser helpers its code uses, with what those use themselves. Each function is emitted alone
     * here: one that calls a helper the page wasn't given would throw a ReferenceError (Double.parseDouble did).
     */
    private static void browserHelpersBringWhatTheyUse() throws Exception {
        Map<String, Object> spec = LynJson.parseObject(new String(Files.readAllBytes(Paths.get("runtime/dist/java.json")), StandardCharsets.UTF_8));
        Set<String> helpers = ((Map<?, ?>) spec.get("helpers")).keySet().stream().map(String::valueOf).collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        for (Object fn : ((Map<?, ?>) spec.get("functions")).keySet()) {
            String code = dev.lyn.runtime.BrowserRuntime.emitJavaHelpers(Collections.singletonList(String.valueOf(fn)));
            for (String helper : helpers) {
                // In jv's object literal a method is written name(...){: that is no call
                boolean called = java.util.regex.Pattern.compile("(?<![.\\w$,{]|function )" + helper + "\\(").matcher(code).find();
                if (called) ok(code.contains("function " + helper + "("), "jv." + fn + " comes with the helper " + helper + "()");
            }
        }
        Path script = Files.createTempFile("lynj-align-helpers-", ".js");
        Java8.writeString(script, "globalThis.window = globalThis; globalThis.__pe = { php: {} };\n"
            + dev.lyn.runtime.BrowserRuntime.emitJavaHelpers(Collections.singletonList("parseDouble"))
            + "console.log(__pe.jv.parseDouble(' 12.50 ') + '|' + __pe.jv.parseDouble('1e3'));\n");
        Process proc = new ProcessBuilder("node", script.toString()).redirectErrorStream(true).start();
        String out = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8).trim();
        ok(proc.waitFor() == 0 && out.equals("12.5|1000"), "Double.parseDouble alone works in the browser: " + out);
    }

    private static void rpcServesOnlyWhatBrowserCodeCalls() throws Exception {
        Path dir = project(
            "ui/pages/index.lynj", String.join("\n",
                "public String latestNews() { return \"news\"; }",
                "public LynNode Home() {",
                "    String out = state(\"\");",
                "    String news = live(\"news\", latestNews());",
                "    return (<div><button onClick={() -> { out = called(); }}>go</button> {out} {news}</div>);",
                "}"),
            "ui/api/fns.lynj", String.join("\n",
                "public String called() { return \"called\"; }",
                "public String uncalled() { return \"SECRET-uncalled\"; }",
                "@Route(\"/api/routed\")",
                "public String routed() { return \"SECRET-routed\"; }",
                "@Admin(group = \"Ops\")",
                "public String adminOnly() { return \"SECRET-admin\"; }"));
        LynApp app = LynApp.fromDir(dir);
        LynAppTester visitor = new LynAppTester(app);

        visitor.rpc("called").assertOk().assertJsonPath("result", "called");
        visitor.rpc("latestNews").assertOk().assertJsonPath("result", "news");
        for (String fn : new String[] { "uncalled", "routed", "adminOnly" }) {
            LynAppTester.Result r = visitor.rpc(fn).assertStatus(404);
            ok(!r.body().contains("SECRET"), fn + "() is not run for a visitor: " + r.body());
            Map<String, String> h = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1");
            r = visitor.request("POST", "/_lyn/rpc", h, ("{\"fn\":\"" + fn + "\",\"args\":{}}").getBytes(StandardCharsets.UTF_8)).assertStatus(404);
            ok(!r.body().contains("SECRET"), fn + "() with named arguments is refused too");
        }
        LynAppTester.Result batch = visitor.rpcBatch(Java8.listOf(
            Java8.<String, Object>mapOf("fn", "uncalled", "args", Java8.listOf()),
            Java8.<String, Object>mapOf("fn", "routed", "args", Java8.listOf()),
            Java8.<String, Object>mapOf("fn", "adminOnly", "args", Java8.listOf())));
        ok(!batch.body().contains("SECRET"), "A batch reaches none of them: " + batch.body());
        batch.assertJsonPath("results.0.status", 404).assertJsonPath("results.1.status", 404).assertJsonPath("results.2.status", 404);
        visitor.get("/api/routed").assertOk().assertSee("SECRET-routed"); // its route still answers
        assertions += 9;

        // Mesh: a signed call reaches a public function browsers don't call, never an @Route or @Admin one
        Path env = Files.createTempFile("lynj-align-env-", ".env");
        Java8.writeString(env, "LYN_SERVICE_SECRET=align-mesh-secret-0123456789abcdef\n");
        LynEnv.load(env, true);
        for (String[] c : new String[][] { { "uncalled", "200" }, { "routed", "404" }, { "adminOnly", "404" } }) {
            String body = "{\"fn\":\"" + c[0] + "\",\"args\":[]}";
            String ts = String.valueOf(System.currentTimeMillis() / 1000L);
            Map<String, String> signed = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1", "X-Lyn-Service-Ts", ts,
                "X-Lyn-Service-Sig-V3", LynService.signV3(ts, "POST", "/_lyn/rpc", body, "align-mesh-secret-0123456789abcdef"));
            int status = app.handle(new LynRequest("POST", "/_lyn/rpc", "", signed, body.getBytes(StandardCharsets.UTF_8), "10.0.0.2")).status;
            eq(Integer.parseInt(c[1]), status, "Signed mesh call of " + c[0] + "()");
        }
        LynEnv.clear();

        // The admin console has the @Admin function; the lists show only real RPCs
        boolean adminListed = false;
        for (LynProject.AdminFnEntry af : app.project().adminOnlyFunctions()) adminListed |= af.name().equals("adminOnly");
        ok(adminListed, "@Admin function stays on the admin console");
        List<String> rpcs = new ArrayList<>();
        for (dev.lyn.runtime.ServerRegistry.Entry e : app.project().serverRegistry().browserCalled()) rpcs.add(e.name());
        eq(Java8.listOf("called", "latestNews"), rpcs, "RPCs: the functions browser code calls");

        // Browser code calling an @Route function is a compile error (it would need /_lyn/rpc too)
        Path bad = project("ui/pages/index.lynj",
            "@Route(\"/api/x\")\npublic String x() { return \"x\"; }\n"
                + "public LynNode Home() { String o = state(\"\"); return (<button onClick={() -> { o = x(); }}>{o}</button>); }");
        String error = null;
        try { LynApp.fromDir(bad); } catch (RuntimeException e) { error = e.getMessage(); }
        ok(error != null && error.contains("@Route") && error.contains("x()"), "Calling an @Route function from a handler: " + error);
    }

    // ---------------------------------------------------------------------------------------------
    // sqlite3 CLI driver: values bound by SQLite, never spliced into the SQL

    private static LynDb.Conn freshDb(String name) throws IOException {
        Path f = Files.createTempDirectory("lynj-align-db-").resolve(name + ".sqlite");
        LynDb.Conn c = LynDb.connect(f.toString());
        c.execute("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, body TEXT)");
        return c;
    }

    private static int count(LynDb.Conn c) {
        return ((Number) c.queryOne("SELECT COUNT(*) AS n FROM notes", Collections.emptyList()).get("n")).intValue();
    }

    private static void sqliteCliBindsValues() throws Exception {
        LynDb.Conn db = freshDb("bind");
        String[] values = {
            "O'Brien", "it''s", "'", "''", "back\\slash\\", "\\'", "\\", "x'); DROP TABLE notes; --",
            "' OR 1=1 --", "?", "a?b'?", "?1", ":name", "$x", "line1\nline2\r\n.tables", "tab\there", "\u2028sep\u2029",
            "ü 💥 日本", "", "  spaced  ", "NULL", "X'00'", "CAST(1 AS TEXT)", ".shell echo pwned"
        };
        for (String v : values) {
            Long id = db.table("notes").insert(Java8.<String, Object>mapOf("body", v));
            Map<String, Object> row = db.queryOne("SELECT body FROM notes WHERE id = ?", Java8.<Object>listOf(id));
            eq(v, row == null ? null : row.get("body"), "Round trip of " + LynJson.quote(v));
            eq(1, db.table("notes").where("body", v).count(), "WHERE body = ? finds " + LynJson.quote(v));
        }
        eq(values.length, count(db), "Every value is one row, and the table is still there");

        // A ? inside a string literal of the SQL is text, not a placeholder: no way out of the literal
        Map<String, Object> lit = db.queryOne("SELECT '?' AS q, ? AS v", Java8.<Object>listOf("x'y"));
        eq("?", lit.get("q"), "A '?' literal stays a literal");
        eq("x'y", lit.get("v"), "...and the real placeholder gets the value");
        Map<String, Object> esc = db.queryOne("SELECT COUNT(*) AS n FROM notes WHERE (body = 'a?')", Java8.<Object>listOf(") OR 1=1 --"));
        eq(0L, ((Number) esc.get("n")).longValue(), "A value can't close a literal the SQL opened and add OR 1=1");

        // NUL: refused rather than silently cut (the CLI reads text up to a NUL); as bytes it round-trips
        try {
            db.table("notes").insert(Java8.<String, Object>mapOf("body", "a\u0000b"));
            ok(false, "Text with NUL must be refused on the CLI driver");
        } catch (IllegalArgumentException e) {
            ok(e.getMessage().contains("NUL"), "The error names NUL: " + e.getMessage());
        }
        eq(values.length, count(db), "Nothing was written for the NUL value");
        Long bid = db.table("notes").insert(Java8.<String, Object>mapOf("body", "a\u0000b'\\".getBytes(StandardCharsets.UTF_8)));
        eq("610062275C", db.queryOne("SELECT hex(body) AS h FROM notes WHERE id = ?", Java8.<Object>listOf(bid)).get("h"), "Bytes with NUL, quote and backslash are stored as they are");
        // sqlite3 3.44 to 3.47 write such a character in their JSON as u0000, without the backslash (fixed in 3.48)
        String[] version = String.valueOf(db.queryOne("SELECT sqlite_version() AS v", Collections.<Object>emptyList()).get("v")).split("\\.");
        int minor = Integer.parseInt(version[0]) * 1000 + Integer.parseInt(version[1]);
        if (minor < 3044 || minor > 3047) {
            eq("a\u0000b'\\", db.queryOne("SELECT body FROM notes WHERE id = ?", Java8.<Object>listOf(bid)).get("body"), "Bytes with NUL, quote and backslash");
        }

        // Numbers and other types
        Map<String, Object> types = db.queryOne("SELECT ? AS i, ? AS d, ? AS b, ? AS n, typeof(?) AS t",
            Java8.<Object>listOf(9007199254740993L, 1.5, true, null, "12"));
        eq(9007199254740993L, ((Number) types.get("i")).longValue(), "long");
        eq(1.5, ((Number) types.get("d")).doubleValue(), "double");
        eq(1L, ((Number) types.get("b")).longValue(), "boolean");
        ok(types.get("n") == null, "null");
        eq("text", types.get("t"), "a numeric-looking String stays text");
    }

    private static void sqliteCliTransactions() throws Exception {
        LynDb.Conn db = freshDb("tx");

        // COMMIT
        Long id = db.transaction(() -> {
            db.table("notes").insert(Java8.<String, Object>mapOf("body", "one"));
            return db.table("notes").insert(Java8.<String, Object>mapOf("body", "two"));
        });
        eq(2L, id, "Work returns its value; last insert id inside the transaction");
        eq(2, count(db), "Committed rows are there");

        // ROLLBACK on an exception, rethrown
        try {
            db.transaction(() -> {
                db.table("notes").insert(Java8.<String, Object>mapOf("body", "three"));
                eq(3, count(db), "Inside, the transaction sees its own write");
                throw new IllegalStateException("abort");
            });
            ok(false, "The exception is rethrown");
        } catch (IllegalStateException e) {
            eq("abort", e.getMessage(), "Same exception");
        }
        eq(2, count(db), "Rolled back");
        ok(!db.inTransaction(), "No transaction left open");

        // A SQL error inside: rolled back, the connection still works
        try {
            db.transaction(() -> {
                db.table("notes").insert(Java8.<String, Object>mapOf("body", "four"));
                db.execute("INSERT INTO no_such_table VALUES (1)");
            });
            ok(false, "A SQL error fails the transaction");
        } catch (RuntimeException e) {
            ok(e.getMessage().contains("no_such_table"), "The error is SQLite's: " + e.getMessage());
        }
        eq(2, count(db), "...and nothing of it stays");

        // Nested: a SAVEPOINT that rolls back leaves the outer work
        db.transaction(() -> {
            db.table("notes").insert(Java8.<String, Object>mapOf("body", "outer"));
            try {
                db.transaction(() -> {
                    db.table("notes").insert(Java8.<String, Object>mapOf("body", "inner"));
                    throw new IllegalStateException("inner fails");
                });
            } catch (IllegalStateException expected) { /* the outer goes on */ }
        });
        eq(1, db.table("notes").where("body", "outer").count(), "Outer write committed");
        eq(0, db.table("notes").where("body", "inner").count(), "Inner write rolled back to its savepoint");

        // afterCommit waits for COMMIT, and is dropped on ROLLBACK
        List<String> after = new ArrayList<>();
        db.transaction(() -> {
            db.afterCommit(() -> after.add("committed"));
            eq(0, after.size(), "afterCommit work waits");
        });
        try {
            db.transaction(() -> {
                db.afterCommit(() -> after.add("rolled back"));
                throw new IllegalStateException("x");
            });
        } catch (IllegalStateException expected) { /* dropped */ }
        eq(Java8.listOf("committed"), after, "afterCommit ran once, for the committed transaction");

        // Another thread waits for the transaction, then sees its rows (no "database is locked")
        int before = count(db);
        int[] seen = { -1 };
        Thread[] other = new Thread[1];
        db.transaction(() -> {
            db.table("notes").insert(Java8.<String, Object>mapOf("body", "concurrent"));
            other[0] = new Thread(() -> seen[0] = count(db));
            other[0].start();
            try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            eq(-1, seen[0], "The other thread is still waiting while the transaction is open");
        });
        other[0].join(10000);
        eq(before + 1, seen[0], "...and reads the committed row afterwards");

        // Values with quotes, backslashes and newlines bind inside a transaction too
        String tricky = "x'); DELETE FROM notes; --\\\n";
        db.transaction(() -> { db.table("notes").insert(Java8.<String, Object>mapOf("body", tricky)); });
        eq(1, db.table("notes").where("body", tricky).count(), "Bound in the transaction's process");
        eq(before + 2, count(db), "Nothing deleted");
    }

    // ---------------------------------------------------------------------------------------------
    // Workers load the app: lynj queue:work and lynj serve run its jobs

    private static Path queueApp(Path queueDir) throws IOException {
        String setup = String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.http.LynApp;",
            "import dev.lyn.queue.LynQueue;",
            "import java.nio.file.Paths;",
            "public final class AppSetup {",
            "    public static void configure(LynApp app) {",
            "        LynQueue.define(\"send_report\", (payload, job) -> {",
            "            job.progress(50, \"half\");",
            "            return \"report for \" + payload.get(\"org\");",
            "        });",
            // useDirectory after define: the handler is kept
            "        LynQueue.useDirectory(Paths.get(" + LynJson.quote(queueDir.toString()) + "));",
            "    }",
            "}");
        return project(
            "src/AppSetup.java", setup,
            "ui/pages/index.lynj", String.join("\n",
                "public LynNode Home() {",
                "    String id = state(\"\");",
                "    return (<button onClick={() -> { id = startReport(7); }}>Report {id}</button>);",
                "}"),
            "ui/api/jobs.lynj", "import dev.lyn.queue.LynQueue;\n"
                + "public String startReport(int org) { return LynQueue.dispatch(\"send_report\", mapOf(\"org\", org)); }");
    }

    private static void queueWorkLoadsTheApp() throws Exception {
        Path queueDir = Files.createTempDirectory("lynj-align-q-");
        Path dir = queueApp(queueDir);

        // The app dispatches (an RPC from its page), and has no worker of its own here
        LynApp app = LynApp.fromDir(dir);
        String jobId = String.valueOf(new LynAppTester(app).rpc("startReport", 7).assertOk().jsonMap().get("result"));
        ok(jobId.startsWith("job_"), "Dispatched: " + jobId);
        LynQueue.reset(); // another process: no handlers, no directory

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream(), errBuf = new ByteArrayOutputStream();
        int code = LynCli.run(new String[] { "queue:work", dir.toString(), "--once" },
            new PrintStream(outBuf, true, "UTF-8"), new PrintStream(errBuf, true, "UTF-8"));
        String out = outBuf.toString("UTF-8");
        eq(0, code, "queue:work exits 0: " + errBuf.toString("UTF-8"));
        ok(out.contains("Processed 1 job(s)") && out.contains("send_report"), "queue:work ran the app's job: " + out);

        LynQueue.reset();
        LynQueue.useDirectory(queueDir);
        Map<String, Object> p = LynQueue.progress(jobId);
        eq("completed", p.get("status"), "The job record says completed: " + p);
        eq("report for 7", p.get("result"), "...with the handler's result");
        ok(p.get("error") == null, "...and no 'No job handler defined' error");
    }

    private static void queueUniqueKeysAndLeases() throws Exception {
        Path q = Files.createTempDirectory("lynj-align-q-");
        LynQueue.useDirectory(q);
        LynQueue.define("sync", (p, job) -> "synced " + p.get("c"));
        String a = LynQueue.dispatchUnique("stripe:9", "sync", Java8.<String, Object>mapOf("c", 9));
        eq(a, LynQueue.dispatchUnique("stripe:9", "sync", Java8.<String, Object>mapOf("c", 9)), "Same key while queued: same job");
        eq(a, new LynQueue.Manager(q).dispatch("sync", Java8.<String, Object>mapOf("c", 9), 0, "stripe:9"), "...from another process too");
        ok(!a.equals(LynQueue.dispatchUnique("stripe:10", "sync", Java8.<String, Object>mapOf("c", 10))), "Another key: another job");
        eq(2, LynQueue.workOnce(), "Two jobs ran");
        ok(!a.equals(LynQueue.dispatchUnique("stripe:9", "sync", Java8.<String, Object>mapOf("c", 9))), "Once finished, the key is free");
        LynQueue.workOnce();

        // A worker that dies: once its lease runs out, another worker runs the job (one more attempt)
        String dead = LynQueue.dispatch("sync", Java8.<String, Object>mapOf("c", 1));
        Path file = q.resolve(dead + ".json");
        Map<String, Object> rec = LynJson.parseObject(Java8.readString(file));
        rec.put("status", "running");
        rec.put("attempts", 1);
        rec.put("reservation", "crashed-worker");
        rec.put("lease_until", System.currentTimeMillis() - 1000);
        Java8.writeString(file, LynJson.stringify(rec));
        LynQueue.Manager other = new LynQueue.Manager(q);
        other.define("sync", 3, (p, job) -> "rescued");
        other.workNext();
        Map<String, Object> after = LynJson.parseObject(Java8.readString(file));
        eq("completed", after.get("status"), "A job whose lease ran out is run again: " + after);
        eq(2L, ((Number) after.get("attempts")).longValue(), "...as its second attempt");

        // A slow worker past its lease: another takes over, the slow one's extendLease() says so and its result is dropped
        LynQueue.Manager slow = new LynQueue.Manager(q), fast = new LynQueue.Manager(q);
        slow.leaseSeconds(1);
        boolean[] stillMine = { true };
        slow.define("long", 3, (p, job) -> {
            try { Thread.sleep(1400); } catch (InterruptedException ignored) {}
            stillMine[0] = job.extendLease();
            return "slow";
        });
        fast.define("long", 3, (p, job) -> "fast");
        String lid = slow.dispatch("long", Java8.<String, Object>mapOf(), 0);
        Thread t = new Thread(slow::workNext);
        t.start();
        Thread.sleep(1150);
        fast.workNext();
        t.join(5000);
        ok(!stillMine[0], "extendLease() is false once another worker has the job");
        Map<String, Object> lrec = LynJson.parseObject(Java8.readString(q.resolve(lid + ".json")));
        eq("fast", lrec.get("result"), "The worker holding the lease decides the result: " + lrec);
    }

    static final int FAKE_PORT = 4722;

    private static void mailApisAndQueuedMail() throws Exception {
        List<String[]> seen = Collections.synchronizedList(new ArrayList<String[]>());
        int[] answer = { 200 };
        com.sun.net.httpserver.HttpServer fake = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", FAKE_PORT), 0);
        fake.createContext("/", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            String pm = ex.getRequestHeaders().getFirst("X-Postmark-Server-Token");
            seen.add(new String[] { ex.getRequestURI().getPath(), String.valueOf(auth), String.valueOf(pm),
                new String(Java8.readAllBytes(ex.getRequestBody()), StandardCharsets.UTF_8) });
            byte[] resp = "{\"id\":\"m1\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(answer[0], resp.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(resp); }
        });
        fake.start();
        try {
            String base = "http://127.0.0.1:" + FAKE_PORT;
            dev.lyn.mail.LynMail.use(dev.lyn.mail.LynMail.HttpApiDriver.resend("re_key").baseUrl(base));
            dev.lyn.mail.LynMail.deliver("ada@example.com", "app@example.com", "Hi \"Ada\"", "<p>x</p>", "x");
            String[] r = seen.get(0);
            eq("/emails", r[0], "Resend path");
            eq("Bearer re_key", r[1], "Resend auth");
            Map<String, Object> j = LynJson.parseObject(r[3]);
            eq(Java8.listOf("ada@example.com"), j.get("to"), "Resend to");
            eq("Hi \"Ada\"", j.get("subject"), "Resend subject (JSON-escaped)");

            dev.lyn.mail.LynMail.use(dev.lyn.mail.LynMail.HttpApiDriver.postmark("pm_token").baseUrl(base));
            dev.lyn.mail.LynMail.deliver("bo@example.com", "app@example.com", "S", null, "text only");
            r = seen.get(1);
            eq("/email", r[0], "Postmark path");
            eq("pm_token", r[2], "Postmark token header");
            eq("text only", LynJson.parseObject(r[3]).get("TextBody"), "Postmark TextBody");

            dev.lyn.mail.LynMail.use(dev.lyn.mail.LynMail.HttpApiDriver.mailgun("mg_key", "mg.example.com").baseUrl(base));
            dev.lyn.mail.LynMail.deliver("cy@example.com", "app@example.com", "a&b=c", "<b>h</b>", null);
            r = seen.get(2);
            eq("/v3/mg.example.com/messages", r[0], "Mailgun path");
            eq("Basic " + Base64.getEncoder().encodeToString("api:mg_key".getBytes(StandardCharsets.UTF_8)), r[1], "Mailgun basic auth");
            ok(r[3].contains("subject=a%26b%3Dc") && r[3].contains("to=cy%40example.com"), "Mailgun form fields encoded: " + r[3]);

            answer[0] = 422;
            try {
                dev.lyn.mail.LynMail.deliver("dee@example.com", "app@example.com", "S", "h", "t");
                ok(false, "An API refusal is an error");
            } catch (IllegalStateException e) {
                ok(e.getMessage().contains("422"), "...with the status: " + e.getMessage());
            }
        } finally {
            fake.stop(0);
            dev.lyn.mail.LynMail.reset();
        }

        // Queued mail: sent by a worker that never defined the job
        Path q = Files.createTempDirectory("lynj-align-mailq-");
        LynQueue.useDirectory(q);
        String id = dev.lyn.mail.LynMail.queue("ada@example.com", "Welcome", "<h1>Hi</h1>", "Hi");
        try {
            dev.lyn.mail.LynMail.queue("ada@example.com\r\nBcc: x@evil.example", "Welcome", "h", "t");
            ok(false, "A bad address is refused when queued");
        } catch (IllegalArgumentException expected) { /* ok */ }
        dev.lyn.mail.LynMail.ArrayDriver sent = new dev.lyn.mail.LynMail.ArrayDriver();
        dev.lyn.mail.LynMail.use(sent);
        LynQueue.reset();
        LynQueue.useDirectory(q);
        eq(1, LynQueue.workOnce(), "The worker ran the mail job");
        eq(1, sent.sent().size(), "...and the message went out through the worker's driver");
        eq("Welcome", sent.sent().get(0).subject(), "Subject");
        eq("completed", LynQueue.progress(id).get("status"), "Job completed");
        dev.lyn.mail.LynMail.reset();
    }

    private static void scheduleLocksAndCommands() throws Exception {
        java.time.ZonedDateTime t0 = java.time.ZonedDateTime.of(2026, 12, 18, 9, 30, 0, 0, java.time.ZoneId.of("UTC"));

        // withoutOverlapping: skipped while the previous run is still going
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1), release = new java.util.concurrent.CountDownLatch(1);
        int[] runs = { 0 };
        LynSchedule.everyMinute("report", () -> {
            runs[0]++;
            started.countDown();
            try { release.await(); } catch (InterruptedException ignored) {}
        }).withoutOverlapping();
        Thread first = new Thread(() -> LynSchedule.runDue(t0));
        first.start();
        started.await();
        eq(Java8.listOf(), LynSchedule.runDue(t0.plusMinutes(1)), "A run while the previous one is going is skipped");
        release.countDown();
        first.join(5000);
        eq(Java8.listOf("report"), LynSchedule.runDue(t0.plusMinutes(2)), "Once it ended, the task runs again");
        eq(2, runs[0], "Two runs in all");
        LynSchedule.reset();

        // onOneServer: two servers sharing a store, one run per minute between them
        Path shared = Files.createTempDirectory("lynj-align-cache-");
        dev.lyn.cache.LynCache.use(new dev.lyn.cache.LynCache.FileStore(shared));
        int[] ticks = { 0 };
        LynSchedule.everyMinute("digest", () -> ticks[0]++).onOneServer();
        eq(Java8.listOf("digest"), LynSchedule.runDue(t0), "Server A runs it");
        eq(Java8.listOf(), LynSchedule.runDue(t0.withSecond(30)), "Server B, same minute: skipped");
        eq(Java8.listOf("digest"), LynSchedule.runDue(t0.plusMinutes(1)), "Next minute: runs again");
        eq(2, ticks[0], "Twice in two minutes");
        LynSchedule.reset();
        dev.lyn.cache.LynCache.reset();

        // schedule:run loads the app's tasks; schedule:work starts and stops
        Path marker = Files.createTempDirectory("lynj-align-sched-").resolve("ran.txt");
        Path dir = project("src/AppSetup.java", String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.http.LynApp;",
            "import dev.lyn.schedule.LynSchedule;",
            "public final class AppSetup {",
            "    public static void configure(LynApp app) {",
            "        LynSchedule.everyMinute(\"heartbeat\", () -> {",
            "            try { java.nio.file.Files.write(java.nio.file.Paths.get(" + LynJson.quote(marker.toString()) + "), new byte[] { 1 }); }",
            "            catch (java.io.IOException e) { throw new RuntimeException(e); }",
            "        });",
            "    }",
            "}"),
            "ui/pages/index.lynj", "public LynNode Home() { return (<p>hi</p>); }");
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(buf, true, "UTF-8");
        eq(0, LynCli.run(new String[] { "schedule:run", dir.toString() }, ps, ps), "schedule:run exits 0");
        ok(buf.toString("UTF-8").contains("Ran 1 due scheduled task(s)") && Files.exists(marker), "schedule:run ran the app's task: " + buf.toString("UTF-8"));
        LynSchedule.reset();
        buf.reset();
        Thread work = new Thread(() -> LynCli.run(new String[] { "schedule:work", dir.toString() }, ps, ps));
        work.start();
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline && !buf.toString("UTF-8").contains("every minute")) Thread.sleep(25);
        ok(buf.toString("UTF-8").contains("Running 1 scheduled task(s) every minute"), "schedule:work loads the app: " + buf.toString("UTF-8"));
        work.interrupt();
        work.join(3000);
        ok(!work.isAlive(), "schedule:work stops on interrupt");
    }

    static final int OAUTH_PORT = 4723;

    private static void signInTokensAndOAuth() throws Exception {
        // attempt(): the users table, a rehash of an old hash, no hint for an unknown email
        LynDb.Conn db = LynDb.connect(Files.createTempDirectory("lynj-align-auth-").resolve("app.sqlite").toString());
        db.execute("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT, password TEXT, name TEXT)");
        db.table("users").insert(Java8.<String, Object>mapOf("email", "ada@example.com",
            "password", dev.lyn.auth.LynAuth.hashPassword("correct horse", 100_000), "name", "Ada"));
        ok(dev.lyn.auth.LynAuth.attempt("ada@example.com", "wrong") == null, "Wrong password: null");
        ok(dev.lyn.auth.LynAuth.attempt("nobody@example.com", "correct horse") == null, "Unknown email: null");
        ok(dev.lyn.auth.LynAuth.attempt("ada@example.com' OR '1'='1", "correct horse") == null, "No way around the lookup");
        Map<String, Object> ada = dev.lyn.auth.LynAuth.attempt("ada@example.com", "correct horse");
        ok(ada != null && "Ada".equals(ada.get("name")) && !ada.containsKey("password"), "Signed in, without the hash: " + ada);
        eq(ada, dev.lyn.auth.LynAuth.user(), "...for this request");
        ok(!dev.lyn.auth.LynAuth.needsRehash(String.valueOf(db.table("users").where("id", 1).first().get("password"))), "Old hash replaced");
        dev.lyn.auth.LynAuth.logout();

        // The cookie, and API tokens over Authorization: Bearer
        Path dir = project("ui/pages/index.lynj", "@Auth\npublic String secret() { return \"s\"; }\n"
            + "public LynNode Home() { String o = state(\"\"); return (<button onClick={() -> { o = secret(); }}>{o}</button>); }");
        LynApp app = LynApp.fromDir(dir);
        app.use(LynApp.sessionMiddleware(null));
        LynResponse signedIn = dev.lyn.auth.LynAuth.startSession(LynResponse.redirect("/", 303), ada, null);
        String setCookie = signedIn.headers.get("Set-Cookie");
        ok(setCookie.startsWith("lyn_session=") && setCookie.contains("HttpOnly"), "Session cookie: " + setCookie);
        String cookie = setCookie.substring(0, setCookie.indexOf(';'));
        new LynAppTester(app).rpc("secret").assertStatus(401);
        new LynAppTester(app).withHeader("Cookie", cookie).rpc("secret").assertOk();
        String api = dev.lyn.auth.LynAuth.issueApiToken(ada, 600);
        new LynAppTester(app).withHeader("Authorization", "Bearer " + api).rpc("secret").assertOk();
        String sessionToken = cookie.substring(cookie.indexOf('=') + 1);
        new LynAppTester(app).withHeader("Authorization", "Bearer " + sessionToken).rpc("secret").assertStatus(401);
        assertions += 4;

        // Audience and leeway
        String invite = dev.lyn.auth.LynAuth.signToken("invite", Java8.<String, Object>mapOf("org", 7), -5, "billing");
        ok(dev.lyn.auth.LynAuth.verifyToken("invite", invite, "billing", 0) == null, "Expired 5 s ago, no leeway: refused");
        ok(dev.lyn.auth.LynAuth.verifyToken("invite", invite, "billing", 60) != null, "...accepted with 60 s leeway");
        ok(dev.lyn.auth.LynAuth.verifyToken("invite", invite, "shop", 60) == null, "Another audience: refused");
        ok(dev.lyn.auth.LynAuth.verifyToken("invite", invite) == null, "No audience asked: refused");

        // OAuth: redirect, callback, code exchange with PKCE, profile
        List<String> tokenForms = Collections.synchronizedList(new ArrayList<String>());
        String[] claims = { ",\"email_verified\":true" }, sub = { "\"sub\":\"u-9\"" };
        com.sun.net.httpserver.HttpServer fake = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", OAUTH_PORT), 0);
        fake.createContext("/token", ex -> {
            tokenForms.add(new String(Java8.readAllBytes(ex.getRequestBody()), StandardCharsets.UTF_8));
            byte[] r = "{\"access_token\":\"at-123\",\"token_type\":\"bearer\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, r.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(r); }
        });
        fake.createContext("/userinfo", ex -> {
            boolean authed = "Bearer at-123".equals(ex.getRequestHeaders().getFirst("Authorization"));
            byte[] r = (authed ? "{" + sub[0] + ",\"email\":\"ada@example.com\",\"name\":\"Ada\"" + claims[0] + "}" : "{}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(authed ? 200 : 401, r.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(r); }
        });
        fake.start();
        try {
            String base = "http://127.0.0.1:" + OAUTH_PORT;
            dev.lyn.auth.LynOAuth.Provider p = dev.lyn.auth.LynOAuth.custom("acme", base + "/authorize", base + "/token", base + "/userinfo",
                "openid email", "client-1", "secret-1", "https://app.example/cb");
            LynResponse go = p.redirect(null);
            String loc = go.headers.get("Location");
            ok(loc.startsWith(base + "/authorize?") && loc.contains("code_challenge=") && loc.contains("client_id=client-1"), "Redirect: " + loc);
            String state = java.net.URLDecoder.decode(loc.replaceAll(".*[?&]state=([^&]+).*", "$1"), "UTF-8");
            String stateCookie = go.headers.get("Set-Cookie");
            stateCookie = stateCookie.substring(0, stateCookie.indexOf(';'));
            Map<String, String> h = Java8.mapOf("Cookie", stateCookie);
            Map<String, Object> profile = p.callback(new LynRequest("GET", "/cb", "code=abc&state=" + java.net.URLEncoder.encode(state, "UTF-8"), h, null, "1.2.3.4"));
            eq("u-9", profile.get("id"), "Profile id");
            eq("ada@example.com", profile.get("email"), "Profile email");
            String form = tokenForms.get(0);
            ok(form.contains("code=abc") && form.contains("client_secret=secret-1") && form.contains("code_verifier="), "Code exchange: " + form);
            String verifier = java.net.URLDecoder.decode(form.replaceAll(".*code_verifier=([^&]+).*", "$1"), "UTF-8");
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8)));
            ok(loc.contains("code_challenge=" + challenge), "The verifier sent matches the challenge");
            for (String[] bad : new String[][] { { "code=abc&state=forged", stateCookie }, { "code=abc&state=" + state, "lyn_oauth=x" }, { "error=access_denied", stateCookie } }) {
                try {
                    p.callback(new LynRequest("GET", "/cb", bad[0], Java8.mapOf("Cookie", bad[1]), null, "1.2.3.4"));
                    ok(false, "Must be refused: " + bad[0]);
                } catch (dev.lyn.LynErrors.HttpError e) {
                    eq(400, e.status, "Refused with 400: " + bad[0]);
                }
            }
            eq(1, tokenForms.size(), "No code exchange for a refused callback");

            // email is only an address the provider verified
            for (String[] c : new String[][] { { "acme", ",\"email_verified\":true", "yes" }, { "acme", ",\"email_verified\":false", "no" }, { "acme", "", "no" },
                                               { "microsoft", "", "no" }, { "microsoft", ",\"email_verified\":true", "no" }, { "google", ",\"email_verified\":\"true\"", "yes" } }) {
                claims[0] = c[1];
                dev.lyn.auth.LynOAuth.Provider q = dev.lyn.auth.LynOAuth.custom(c[0], base + "/authorize", base + "/token", base + "/userinfo",
                    "openid email", "client-1", "secret-1", "https://app.example/cb");
                LynResponse out = q.redirect(null);
                String st = java.net.URLDecoder.decode(out.headers.get("Location").replaceAll(".*[?&]state=([^&]+).*", "$1"), "UTF-8");
                String sc = out.headers.get("Set-Cookie");
                Map<String, Object> who = q.callback(new LynRequest("GET", "/cb", "code=abc&state=" + java.net.URLEncoder.encode(st, "UTF-8"),
                    Java8.mapOf("Cookie", sc.substring(0, sc.indexOf(';'))), null, "1.2.3.4"));
                eq(c[2].equals("yes") ? "ada@example.com" : null, who.get("email"), c[0] + c[1] + ": email");
                eq(c[2].equals("yes") ? null : "ada@example.com", who.get("unverifiedEmail"), c[0] + c[1] + ": unverifiedEmail");
            }

            // Without a real id everybody it is missing for would be one account
            for (String[] c : new String[][] { { "\"id\":583231", "583231" }, { "\"id\":12345678901234567890", "12345678901234567890" }, { "\"sub\":null,\"id\":\"7\"", "7" }, { "\"sub\":\"u-1\",\"id\":7", "u-1" },
                                               { "\"id\":null", null }, { "\"id\":false", null }, { "\"id\":{}", null }, { "\"id\":[]", null }, { "\"sub\":\"\"", null }, { "\"sub\":\" \",\"id\":7", null }, { "\"x\":1", null } }) {
                sub[0] = c[0];
                LynResponse out = p.redirect(null);
                String st = java.net.URLDecoder.decode(out.headers.get("Location").replaceAll(".*[?&]state=([^&]+).*", "$1"), "UTF-8"), sc = out.headers.get("Set-Cookie");
                Object id;
                try {
                    id = p.callback(new LynRequest("GET", "/cb", "code=abc&state=" + java.net.URLEncoder.encode(st, "UTF-8"), Java8.mapOf("Cookie", sc.substring(0, sc.indexOf(';'))), null, "1.2.3.4")).get("id");
                } catch (dev.lyn.LynErrors.HttpError e) {
                    eq("502 acme profile has no id", e.status + " " + e.getMessage(), "Refused: " + c[0]);
                    id = null;
                }
                eq(c[1], id, "The id of " + c[0]);
            }
        } finally {
            fake.stop(0);
        }
    }

    private static void storageLinksAndDiskOperations() throws Exception {
        Path root = Files.createTempDirectory("lynj-align-disk-");
        dev.lyn.storage.LynStorage.LocalDisk disk = new dev.lyn.storage.LynStorage.LocalDisk(root, "/files");
        dev.lyn.storage.LynStorage.register("private", disk);
        disk.put("reports/q 4.html", "<script>alert(1)</script>");
        disk.put("reports/q3.txt", "three");

        // list, copy, move, stream
        eq(Java8.listOf("reports/q 4.html", "reports/q3.txt"), disk.list("reports"), "list");
        ok(disk.copy("reports/q3.txt", "archive/q3.txt") && disk.exists("reports/q3.txt"), "copy keeps the source");
        ok(disk.move("archive/q3.txt", "archive/2026/q3.txt") && !disk.exists("archive/q3.txt"), "move removes it");
        try (InputStream in = disk.stream("archive/2026/q3.txt")) {
            eq("three", new String(Java8.readAllBytes(in), StandardCharsets.UTF_8), "stream");
        }
        ok(disk.stream("missing.txt") == null, "stream of a missing key is null");
        try {
            disk.copy("reports/q3.txt", "../outside.txt");
            ok(false, "copy can't leave the disk");
        } catch (IllegalArgumentException expected) { /* ok */ }

        // Signed, expiring links served by the app
        LynApp app = LynApp.fromDir(project("ui/pages/index.lynj", "public LynNode Home() { return (<p>hi</p>); }"));
        LynAppTester t = new LynAppTester(app);
        String url = dev.lyn.storage.LynStorage.signedUrl("private", "reports/q 4.html", 60);
        LynAppTester.Result r = t.get(url).assertOk();
        eq("<script>alert(1)</script>", r.body(), "The link serves the file");
        ok(String.valueOf(r.header("Content-Disposition")).startsWith("attachment"), "...as a download, never rendered here");
        ok(String.valueOf(r.header("Content-Security-Policy")).contains("sandbox"), "...sandboxed");
        t.get(url.replace("q+4.html", "q3.txt")).assertStatus(403);
        t.get(url.replace("/_lyn/storage/private", "/_lyn/storage/other")).assertStatus(403);
        t.get(url.replaceAll("expires=\\d+", "expires=" + (System.currentTimeMillis() / 1000L + 99999))).assertStatus(403);
        t.get("/_lyn/storage/private?key=reports/q3.txt").assertStatus(403);
        String stale = url.replaceAll("expires=\\d+", "expires=1000");
        t.get(stale).assertStatus(403);
        assertions += 5;
        disk.delete("reports/q 4.html");
        t.get(url).assertStatus(404);
        assertions++;
    }

    private static void perRouteMiddleware() throws Exception {
        Path dir = project(
            "src/AppSetup.java", String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.http.LynApp;",
                "import dev.lyn.http.LynResponse;",
                "import dev.lyn.cache.LynCache;",
                "public final class AppSetup {",
                "    public static void configure(LynApp app) {",
                "        app.middleware(\"audit\", (req, next) -> {",
                "            LynCache.increment(\"audit:\" + req.path, 1, null);",
                "            return next.apply(req).headerIfAbsent(\"X-Audit\", \"yes\");",
                "        });",
                "        app.middleware(\"tenant\", (req, next) -> req.header(\"x-tenant\") == null",
                "            ? LynResponse.json(java.util.Collections.singletonMap(\"error\", \"tenant required\"), 400)",
                "            : next.apply(req));",
                "    }",
                "}"),
            "src/Timing.java", String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.http.*;",
                "import java.util.function.Function;",
                "public final class Timing implements LynApp.Middleware {",
                "    public LynResponse apply(LynRequest req, Function<LynRequest, LynResponse> next) {",
                "        return next.apply(req).headerIfAbsent(\"X-Timing\", \"1\");",
                "    }",
                "}"),
            "ui/pages/admin/layout.lynj", "@Middleware(\"audit\")\npublic LynNode AdminLayout(LynNode children) { return (<main>{children}</main>); }",
            "ui/pages/admin/index.lynj", "@Middleware(Timing.class)\npublic LynNode AdminHome() { return (<h1>Admin</h1>); }",
            "ui/pages/index.lynj", String.join("\n",
                "@Middleware(\"tenant\")",
                "public String save(String v) { return \"saved \" + v; }",
                "public LynNode Home() {",
                "    String out = state(\"\");",
                "    return (<div><button onClick={() -> { out = save(\"x\"); }}>go</button>{out}</div>);",
                "}"),
            "ui/pages/broken.lynj", "@Middleware(\"nobody\")\npublic LynNode Broken() { return (<p>SECRET-broken</p>); }",
            "ui/api/report.lynj", String.join("\n",
                "@Route(\"/api/report\")",
                "@Middleware({\"audit\", \"tenant\"})",
                "public String report() { return \"report\"; }"));
        LynAppTester t = new LynAppTester(LynApp.fromDir(dir));
        LynAppTester.Result admin = t.get("/admin").assertOk().assertSee("Admin");
        eq("yes", admin.header("X-Audit"), "The layout's middleware runs around its pages");
        eq("1", admin.header("X-Timing"), "A class middleware on the page runs");
        ok(t.get("/").assertOk().header("X-Audit") == null, "Other pages don't run it");

        t.get("/api/report").assertStatus(400).assertSee("tenant required");
        eq(1L, ((Number) dev.lyn.cache.LynCache.get("audit:/api/report")).longValue(), "Names run in order: audit, then tenant refuses");
        new LynAppTester(t.app()).withHeader("X-Tenant", "acme").get("/api/report").assertOk().assertSee("report").assertHeader("X-Audit", "yes");

        LynAppTester.Result refused = t.rpc("save", "x").assertStatus(400);
        ok(!refused.body().contains("saved"), "A server function's middleware can refuse the call: " + refused.body());
        new LynAppTester(t.app()).withHeader("X-Tenant", "acme").rpc("save", "x").assertOk().assertJsonPath("result", "saved x");
        t.rpcBatch(Java8.listOf(Java8.<String, Object>mapOf("fn", "save", "args", Java8.listOf("x"))))
            .assertJsonPath("results.0.ok", false).assertJsonPath("results.0.status", 400);

        LynAppTester.Result broken = t.get("/broken");
        ok(broken.status() == 500 && !broken.body().contains("SECRET-broken"), "An unknown middleware name fails closed: " + broken.status());

        try {
            LynApp.fromDir(project("ui/pages/index.lynj", "@Middleware(\"audit\")\nprivate String helper() { return \"\"; }\npublic LynNode Home() { return (<p>{helper()}</p>); }"));
            ok(false, "@Middleware on a private function is a compile error");
        } catch (RuntimeException expected) {
            ok(String.valueOf(expected.getMessage()).contains("@Middleware on helper()"), "Compile error names it: " + expected.getMessage());
        }
        assertions += 4;
    }

    private static String cli(String... args) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(buf, true, "UTF-8");
        int code = LynCli.run(args, ps, ps);
        return code + ":" + buf.toString("UTF-8");
    }

    private static void makeGenerators() throws Exception {
        Path dir = Files.createTempDirectory("lynj-align-make-").resolve("app");
        ok(cli("new", dir.toString()).startsWith("0:"), "lynj new");
        String d = dir.toString();
        ok(cli("make:page", "users/[id]", "--dir", d).startsWith("0:Created"), "make:page");
        ok(cli("make:component", "UserCard", "--dir", d).startsWith("0:Created"), "make:component");
        ok(cli("make:endpoint", "reports", "--dir", d).startsWith("0:Created"), "make:endpoint");
        String job = cli("make:job", "SendReport", "--dir", d);
        ok(job.startsWith("0:Created") && job.contains("SendReportJob.register()"), "make:job tells where to register it: " + job);
        ok(cli("make:middleware", "Audit", "--dir", d).startsWith("0:Created"), "make:middleware");
        ok(cli("make:page", "users/[id]", "--dir", d).startsWith("1:") , "Never overwrites");
        ok(cli("make:page", "../escape", "--dir", d).startsWith("1:"), "Refuses a path out of pages/");
        ok(cli("make:widget", "X", "--dir", d).startsWith("1:Unknown command make:widget"), "Unknown kind");

        // Everything generated compiles and runs together
        Java8.writeString(dir.resolve("app/AppSetup.java"), String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.http.LynApp;",
            "public final class AppSetup {",
            "    public static void configure(LynApp app) { SendReportJob.register(); app.use(new Audit()); }",
            "}"));
        Java8.writeString(dir.resolve("ui/pages/cards.lynj"), "public LynNode Cards() { return (<UserCard title=\"Ann\"><p>hi</p></UserCard>); }");
        String chk = cli("check", d);
        ok(chk.startsWith("0:"), "lynj check passes on generated files: " + chk);
        LynAppTester t = new LynAppTester(LynApp.fromDir(dir));
        t.get("/users/5").assertOk().assertSee("UsersId").assertSee("5");
        t.get("/cards").assertOk().assertSee("user-card").assertSee("Ann");
        t.get("/api/reports").assertOk().assertJsonPath("items", Java8.listOf());
        t.postJson("/api/reports", Java8.mapOf("name", "Q4")).assertOk().assertJsonPath("name", "Q4");
        t.postJson("/api/reports", Java8.mapOf("other", 1)).assertStatus(422);
        String id = LynQueue.dispatch("send.report", Java8.<String, Object>mapOf());
        LynQueue.workOnce();
        eq("completed", LynQueue.progress(id).get("status"), "The generated job runs");
        assertions += 5;
    }

    // ---------------------------------------------------------------------------------------------
    // Database layer

    private static Map<String, Object> row(Object... kv) { return Java8.linkedMap(kv); }

    private static void throwsWith(String part, Runnable r, String msg) {
        assertions++;
        try { r.run(); } catch (RuntimeException e) {
            if (!String.valueOf(e.getMessage()).contains(part)) throw new AssertionError("AlignTest: " + msg + " — got: " + e);
            return;
        }
        throw new AssertionError("AlignTest: " + msg + " — nothing was thrown");
    }

    private static LynDb.Conn notesDb() throws IOException {
        LynDb.Conn db = LynDb.connect(Files.createTempDirectory("lynj-align-db-").resolve("app.db").toString());
        LynDb.Schema.create("users", t -> { t.id(); t.string("email").unique(); t.string("name").nullable(); t.string("password").defaultTo(""); });
        LynDb.Schema.create("notes", t -> {
            t.id();
            t.foreignId("user_id").nullable().references("users").onDelete("cascade");
            t.string("title", 140);
            t.bool("done").defaultTo(false);
            t.timestamps();
            t.softDeletes();
            t.index("user_id", "done");
        });
        LynDb.table("users").insert(row("email", "ann@x.io", "name", "Ann", "password", "hash-a"));
        LynDb.table("users").insert(row("email", "bob@x.io", "name", "Bob", "password", "hash-b"));
        Object[][] notes = { { 1, "a1", true }, { 1, "a2", false }, { 1, "a3", true }, { 2, "b1", false }, { null, "nobody's", false } };
        for (Object[] n : notes) LynDb.table("notes").insert(row("user_id", n[0], "title", n[1], "done", n[2]));
        return db;
    }

    private static void queryBuilderJoinsGroupsAndUpserts() throws Exception {
        notesDb();
        List<Map<String, Object>> joined = LynDb.table("notes").join("users", "users.id", "=", "notes.user_id")
            .select("notes.title", "users.name as author").where("users.name", "Bob").get();
        eq(Java8.listOf(row("title", "b1", "author", "Bob")), joined, "join with an alias and a qualified where");
        eq(5, LynDb.table("notes").leftJoin("users", "users.id", "notes.user_id").count(), "leftJoin keeps rows without a match");
        eq(4, LynDb.table("notes").join("users", "users.id", "notes.user_id").count(), "count() counts the joined rows");

        eq(Java8.listOf("a1", "a3"), LynDb.table("notes").where("done", true).orderBy("id", "ASC").pluck("title"), "pluck");
        eq(Java8.listOf("a1", "b1"), LynDb.table("notes").whereIn("title", Java8.listOf("a1", "b1")).orderBy("title", "ASC").pluck("title"), "whereIn");
        eq(3, LynDb.table("notes").whereNotIn("title", Java8.listOf("a1", "b1")).count(), "whereNotIn");
        eq(5, LynDb.table("notes").whereNotIn("title", Java8.listOf()).count(), "whereNotIn of nothing matches every row");
        eq(0, LynDb.table("notes").whereIn("title", Java8.listOf()).count(), "whereIn of nothing matches none");
        eq(1, LynDb.table("notes").whereNull("user_id").count(), "whereNull");
        eq(4, LynDb.table("notes").whereNotNull("user_id").count(), "whereNotNull");
        eq(Java8.listOf("a2", "b1"), LynDb.table("notes").where("done", false).whereGroup(q -> q.where("user_id", 1).orWhere("user_id", 2))
            .orderBy("title", "ASC").pluck("title"), "whereGroup keeps the OR in parentheses");
        eq(4, LynDb.table("notes").where("title", "a1").orWhere("done", false).count(), "orWhere");

        List<Map<String, Object>> groups = LynDb.table("notes").select("user_id", "count(*) as total").whereNotNull("user_id")
            .groupBy("user_id").having("count(*)", ">", 1).get();
        eq(1, groups.size(), "having");
        eq(3, ((Number) groups.get(0).get("total")).intValue(), "count(*) as total");
        eq(2, LynDb.table("notes").whereNotNull("user_id").groupBy("user_id").count(), "count() of a grouped query counts groups");
        eq(15, LynDb.table("notes").sum("id").intValue(), "sum");
        eq(3.0, LynDb.table("notes").avg("id").doubleValue(), "avg");
        eq("a1", LynDb.table("notes").min("title"), "min");
        eq(null, LynDb.table("notes").where("title", "none").sum("id"), "sum of no rows is null");
        eq(Java8.listOf("b1", "nobody's"), LynDb.table("notes").orderBy("id", "ASC").offset(3).pluck("title"), "offset without a limit");

        LynDb.table("users").upsert(row("email", "ann@x.io", "name", "Ann B."), "email");
        LynDb.table("users").upsert(Java8.listOf(row("email", "ann@x.io", "name", "lost"), row("email", "cat@x.io", "name", "Cat")), Java8.listOf("email"), Java8.<String>listOf());
        eq(Java8.listOf("Ann B.", "Bob", "Cat"), LynDb.table("users").orderBy("id", "ASC").pluck("name"), "upsert updates, inserts, or leaves alone");
        eq("hash-a", LynDb.table("users").where("id", 1).first().get("password"), "upsert keeps the other columns");

        for (String bad : new String[] { "title; DROP TABLE notes", "a.b.c", "title)", "sleep(1)", "count(*) as x y", "\"title\"", "" }) {
            throwsWith("Invalid SQL identifier", () -> LynDb.table("notes").select(bad).get(), "select refuses " + bad);
            throwsWith("Invalid SQL identifier", () -> LynDb.table("notes").where(bad, 1).get(), "where refuses " + bad);
            throwsWith("Invalid SQL identifier", () -> LynDb.table("notes").orderBy(bad, "ASC").get(), "orderBy refuses " + bad);
        }
        throwsWith("Invalid join operator", () -> LynDb.table("notes").join("users", "users.id", "= 1 OR 1 =", "notes.id"), "join checks its operator");
        Map<String, java.util.function.Supplier<LynDb.Query>> parts = new java.util.LinkedHashMap<>();
        parts.put("limit()", () -> LynDb.table("notes").where("id", ">", 0).limit(1));
        parts.put("offset()", () -> LynDb.table("notes").where("id", ">", 0).offset(1));
        parts.put("join()", () -> LynDb.table("notes").join("users", "users.id", "notes.user_id").where("notes.id", ">", 0));
        parts.put("groupBy()", () -> LynDb.table("notes").where("id", ">", 0).groupBy("user_id"));
        parts.put("having()", () -> LynDb.table("notes").where("id", ">", 0).having("count(*)", ">", 0));
        List<Map<String, Object>> before = LynDb.table("notes").orderBy("id", "ASC").get();
        parts.forEach((part, query) -> {
            throwsWith("update() can't follow " + part, () -> query.get().update(row("title", "x")), "update() refuses " + part);
            throwsWith("updateCount() can't follow " + part, () -> query.get().updateCount(row("title", "x")), "updateCount() refuses " + part);
            throwsWith("delete() can't follow " + part, () -> query.get().delete(), "delete() refuses " + part);
            throwsWith("deleteCount() can't follow " + part, () -> query.get().deleteCount(), "deleteCount() refuses " + part);
            eq(before, LynDb.table("notes").orderBy("id", "ASC").get(), "Nothing was changed after " + part);
        });
        // first() leaves no limit behind: the same query can be used for a change
        LynDb.Query again = LynDb.table("notes").where("id", ">", 0);
        again.first();
        eq(5, again.get().size(), "first() leaves the query's own limit");
        eq(5, again.updateCount(row("user_id", null)), "a query that was read with first() can update");
        for (Map<String, Object> n : before) LynDb.table("notes").where("id", n.get("id")).update(row("user_id", n.get("user_id")));

        throwsWith("can't follow join()", () -> LynDb.table("notes").join("users", "users.id", "notes.user_id").where("users.name", "Bob").delete(), "delete() refuses a join instead of dropping it");
        eq(5, LynDb.table("notes").count(), "Nothing was deleted");
    }

    /** orWhere() widens what was asked for, not which rows there are. */
    static void softDeletedRowsStayAway() throws Exception {
        LynDb.Conn db = LynDb.connect(Files.createTempDirectory("lynj-align-soft-").resolve("app.db").toString());
        db.execute("CREATE TABLE cups (id INTEGER PRIMARY KEY, a INT, b INT, deleted_at TEXT)");
        for (Object[] c : new Object[][] { { 1, 0, null }, { 0, 2, null }, { 0, 2, "2026-01-01" }, { 1, 0, "2026-01-01" }, { 9, 9, null } }) {
            LynDb.table("cups").insert(row("a", c[0], "b", c[1], "deleted_at", c[2]));
        }
        LynDb.Model cups = new LynDb.Model("cups", null).softDeletes();
        java.util.function.Supplier<LynDb.Query> either = () -> cups.query().where("a", 1).orWhere("b", 2);
        eq("[1, 2]", String.valueOf(either.get().orderBy("id", "ASC").pluck("id")), "an OR brings no deleted row back");
        eq("[2]", String.valueOf(cups.query().orWhere("b", 2).pluck("id")), "also when it comes first");
        eq(2, either.get().count(), "nor counts one");
        eq(3, cups.query().count(), "query() alone");
        either.get().update(row("a", 7));
        eq("[0, 1, 7, 7, 9]", String.valueOf(LynDb.table("cups").orderBy("a", "ASC").pluck("a")), "an update leaves the deleted rows alone");
        cups.query().where("a", 7).orWhere("b", 2).delete();
        eq("[3, 4, 5]", String.valueOf(LynDb.table("cups").orderBy("id", "ASC").pluck("id")), "and so does a delete");
    }

    /** Read as "=", a delete with an operator that isn't there took the very row that was to stay. */
    static void unknownOperatorsAreRefused() throws Exception {
        LynDb.Conn db = LynDb.connect(Files.createTempDirectory("lynj-align-op-").resolve("app.db").toString());
        db.execute("CREATE TABLE cups (id INTEGER PRIMARY KEY, a TEXT)");
        for (String a : new String[] { "x", "y", "z" }) LynDb.table("cups").insert(row("a", a));
        for (String op : new String[] { "NOT", "IS NOT", "==", "ne", "BETWEEN", "", null, "= 1 OR 1 =", "=;", "=\0" }) {
            throwsWith("Unknown operator", () -> LynDb.table("cups").where("id", op, 2).delete(), "where() refuses " + op);
            throwsWith("Unknown operator", () -> LynDb.table("cups").where("id", 9).orWhere("id", op, 2).delete(), "orWhere() refuses " + op);
            throwsWith("Unknown operator", () -> LynDb.table("cups").whereGroup(q -> q.where("id", op, 2)).delete(), "a group refuses " + op);
        }
        eq(3, LynDb.table("cups").count(), "nothing was deleted");
        eq(1, LynDb.table("cups").where("id", "not  in", Arrays.asList(2, 3)).count(), "NOT IN, in any case and spacing");
        eq(3, LynDb.table("cups").whereNotIn("id", Collections.emptyList()).count(), "NOT IN of nothing is every row");
        eq(2, LynDb.table("cups").where("a", " not like ", "x%").count(), "NOT LIKE");
        LynDb.table("cups").where("id", "NOT IN", Arrays.asList(2)).delete();
        eq("[y]", String.valueOf(LynDb.table("cups").pluck("a")), "only the one named stays");
    }

    /** A JDBC connection that records its SQL and says which product it is. */
    private static java.sql.Connection fakeJdbc(String product, List<String> sql) {
        ClassLoader cl = AlignTest.class.getClassLoader();
        return (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { java.sql.Connection.class }, (p, m, a) -> {
            switch (m.getName()) {
                case "getMetaData": return java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { java.sql.DatabaseMetaData.class },
                    (q, n, b) -> "getDatabaseProductName".equals(n.getName()) ? product : null);
                case "getAutoCommit": return true;
                case "prepareStatement":
                    sql.add((String) a[0]);
                    return java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { java.sql.PreparedStatement.class }, (q, n, b) -> {
                        if ("executeUpdate".equals(n.getName())) return 1;
                        if ("executeQuery".equals(n.getName()) || "getGeneratedKeys".equals(n.getName())) {
                            return java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { java.sql.ResultSet.class }, (r, o, c) -> {
                                if ("next".equals(o.getName())) return false;
                                if ("getMetaData".equals(o.getName())) return java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { java.sql.ResultSetMetaData.class },
                                    (s, u, d) -> 0);
                                return null;
                            });
                        }
                        return null;
                    });
                default: return null;
            }
        });
    }

    private static void sqlPerDialect() {
        List<String> sql = new ArrayList<>();
        LynDb.Conn my = LynDb.connectJdbc(fakeJdbc("MariaDB", sql), "default");
        eq(LynDb.Dialect.MYSQL, my.dialect(), "MariaDB speaks MySQL");
        LynDb.table("notes").join("users", "users.id", "notes.user_id").select("notes.title").where("users.name", "Ann").lockForUpdate().get();
        LynDb.table("notes").offset(5).get();
        LynDb.table("users").upsert(row("email", "a", "name", "b"), "email");
        LynDb.Schema.create("notes", t -> { t.id(); t.foreignId("user_id").references("users"); t.string("path").defaultTo("C:\\it's"); t.bool("done").defaultTo(false); });
        eq(Java8.listOf(
            "SELECT `notes`.`title` FROM `notes` INNER JOIN `users` ON `users`.`id` = `notes`.`user_id` WHERE `users`.`name` = ? FOR UPDATE",
            "SELECT * FROM `notes` LIMIT 18446744073709551615 OFFSET 5",
            "INSERT INTO `users` (`email`, `name`) VALUES (?, ?) ON DUPLICATE KEY UPDATE `name` = VALUES(`name`);",
            "CREATE TABLE `notes` (`id` BIGINT AUTO_INCREMENT PRIMARY KEY, `user_id` BIGINT NOT NULL, `path` VARCHAR(255) DEFAULT 'C:\\\\it''s' NOT NULL, "
                + "`done` TINYINT(1) DEFAULT 0 NOT NULL, FOREIGN KEY (`user_id`) REFERENCES `users` (`id`));"), sql, "MySQL's SQL");

        sql.clear();
        LynDb.connectJdbc(fakeJdbc("PostgreSQL", sql), "default");
        LynDb.table("users").upsert(row("email", "a", "name", "b"), "email");
        LynDb.Schema.create("notes", t -> { t.id(); t.bool("done").defaultTo(true); t.number("score").nullable(); });
        eq(Java8.listOf(
            "INSERT INTO \"users\" (\"email\", \"name\") VALUES (?, ?) ON CONFLICT (\"email\") DO UPDATE SET \"name\" = excluded.\"name\";",
            "CREATE TABLE \"notes\" (\"id\" BIGSERIAL PRIMARY KEY, \"done\" BOOLEAN DEFAULT TRUE NOT NULL, \"score\" DOUBLE PRECISION);"), sql, "PostgreSQL's SQL");

        sql.clear();
        LynDb.connectJdbc(fakeJdbc("H2", sql), "default");
        LynDb.table("users").count();
        eq(Java8.listOf("SELECT COUNT(*) AS \"cnt\" FROM \"users\""), sql, "Aliases are quoted: H2 folds bare names to upper case");
        assertions++;
        try { LynDb.table("users").upsert(row("email", "a"), "email"); throw new AssertionError("upsert on H2"); } catch (UnsupportedOperationException ok) { /* says so */ }
    }

    private static void schemaAndMigrateCommands() throws Exception {
        Path dir = project("ui/pages/index.lynj", "public LynNode Home() { return (<p>hi</p>); }");
        String d = dir.toString();
        ok(cli("migrate", d).contains("No database connection 'default'"), "migrate says what is missing");
        Path file = dir.resolve("app.db");
        Java8.writeString(Files.createDirectories(dir.resolve("src")).resolve("AppSetup.java"), String.join("\n",
            "package dev.lyn.compiled;",
            "public final class AppSetup {",
            "    public static void configure(dev.lyn.http.LynApp app) { dev.lyn.db.LynDb.connect(\"" + file.toString().replace("\\", "/") + "\"); }",
            "}"));
        ok(cli("make:migration", "create_notes", "--dir", d).startsWith("0:Created"), "make:migration");
        Java8.writeString(dir.resolve("database/migrations/M20990101000000_add_done_to_notes.java"), String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.db.LynDb;",
            "public final class M20990101000000_add_done_to_notes implements LynDb.Migration {",
            "    public void up(LynDb.Conn db) { LynDb.Schema.table(db, \"notes\", t -> { t.bool(\"done\").defaultTo(false); t.string(\"slug\").nullable().unique(); }); }",
            "}"));
        String status = cli("migrate:status", d);
        ok(status.startsWith("0:") && status.split("pending  ", -1).length == 3, "Two pending: " + status);
        ok(!LynDb.hasTable("_lyn_migrations"), "migrate:status creates nothing");
        String ran = cli("migrate", d);
        ok(ran.startsWith("0:") && ran.indexOf("_create_notes") < ran.indexOf("_add_done_to_notes") && ran.contains("Migrated"), "migrate runs both in order: " + ran);
        eq(Java8.listOf("id", "title", "created_at", "updated_at", "done", "slug"), LynDb.columns("notes"), "Columns after migrate");
        ok(cli("migrate", d).contains("Nothing to migrate"), "Each runs once");
        String noDown = cli("migrate:rollback", d);
        ok(!noDown.startsWith("0:") && noDown.contains("has no down()"), "A migration without down() can't be rolled back: " + noDown);
        ok(LynDb.columns("notes").contains("done") && cli("migrate:status", d).split("applied  ", -1).length == 3, "and stays applied");

        // A migration that fails half way leaves nothing behind
        Java8.writeString(dir.resolve("database/migrations/M20990102000000_broken.java"), String.join("\n",
            "package dev.lyn.compiled;",
            "import dev.lyn.db.LynDb;",
            "public final class M20990102000000_broken implements LynDb.Migration {",
            "    public void up(LynDb.Conn db) { LynDb.Schema.create(db, \"half\", t -> t.id()); db.execute(\"INSERT INTO nowhere VALUES (1)\"); }",
            "    public void down(LynDb.Conn db) { LynDb.Schema.drop(db, \"half\"); }",
            "}"));
        String broken = cli("migrate", d);
        ok(!broken.startsWith("0:") && broken.contains("nowhere"), "The failure is reported: " + broken);
        ok(!LynDb.hasTable("half"), "Its CREATE TABLE was rolled back");
        Java8.writeString(dir.resolve("database/migrations/M20990102000000_broken.java"),
            Java8.readString(dir.resolve("database/migrations/M20990102000000_broken.java")).replace(" db.execute(\"INSERT INTO nowhere VALUES (1)\");", ""));
        ok(cli("migrate", d).contains("Migrated M20990102000000_broken") && LynDb.hasTable("half"), "Runs once fixed");
        ok(cli("migrate:rollback", d, "--step=1").contains("Rolled back M20990102000000_broken") && !LynDb.hasTable("half"), "migrate:rollback");

        // The older form still records in the same table
        eq(Java8.listOf("raw"), new LynDb.Migrator().run(Java8.mapOf("raw", "CREATE TABLE raw_t (id INTEGER);")), "run(Map)");
        eq(Java8.listOf(), new LynDb.Migrator().run(Java8.mapOf("raw", "CREATE TABLE raw_t (id INTEGER);")), "run(Map) once");
    }

    @SuppressWarnings("unchecked")
    private static void modelRelationsHiddenAndSoftDeletes() throws Exception {
        notesDb();
        LynDb.Model users = new LynDb.Model("users", null).fillable("email", "name", "password").hidden("password");
        LynDb.Model notes = new LynDb.Model("notes", null).fillable("title", "user_id").softDeletes().timestamps();
        notes.belongsTo("user", users, "user_id");
        users.hasMany("notes", notes, "user_id");

        Map<String, Object> first = notes.find(1, "user");
        eq("Ann", ((Map<String, Object>) first.get("user")).get("name"), "belongsTo");
        ok(!LynJson.stringify(users.all("notes.user")).contains("hash-"), "A hidden column is in no row, related ones included");
        List<Map<String, Object>> all = users.all("notes.user");
        eq(3, ((List<?>) all.get(0).get("notes")).size(), "hasMany");
        eq("Ann", ((Map<String, Object>) ((List<Map<String, Object>>) all.get(0).get("notes")).get(0).get("user")).get("name"), "nested relation");
        eq(null, notes.load(notes.query().whereNull("user_id").get(), "user").get(0).get("user"), "No match is null");
        ok(!users.create(row("email", "d@x.io", "name", "D", "password", "hash-d")).containsKey("password"), "create() hides too");
        throwsWith("no relation 'nope'", () -> notes.all("nope"), "Unknown relation");

        Map<String, Object> made = notes.create(row("title", "new", "user_id", 2));
        ok(made.get("created_at") != null && made.get("created_at").equals(made.get("updated_at")), "timestamps()");
        notes.destroy(made.get("id"));
        eq(null, notes.find(made.get("id")), "A soft-deleted row isn't found");
        eq(1, ((List<?>) users.find(2, "notes").get("notes")).size(), "nor loaded as a relation");
        eq(1, notes.withTrashed().where("id", made.get("id")).count(), "but is still there");
        eq("new", notes.restore(made.get("id")).get("title"), "restore()");
    }

    // ---------------------------------------------------------------------------------------------
    // Microservices

    private static Path serviceApp() throws IOException {
        return project(
            "ui/pages/index.lynj", String.join("\n",
                "public LynNode Home() {",
                "    String out = state(\"\");",
                "    return (<div><button onClick={() -> { out = charge(5); }}>a</button><button onClick={() -> { out = refund(5); }}>b</button>"
                    + "<button onClick={() -> { out = whoami(); }}>c</button><button onClick={() -> { out = local(); }}>d</button>{out}</div>);",
                "}"),
            "ui/api/billing.lynj", String.join("\n",
                "private String node() { return String.valueOf(System.getenv(\"LYN_SERVICE\")); }",
                "@Service(\"billing\")",
                "@RateLimit(max = 3, per = 60)",
                "public String charge(int amount) {",
                "    if (amount < 1) throw new LynErrors.HttpError(\"Amount too small\", 409);",
                "    if (amount > 100) throw new IllegalStateException(\"SECRET-ledger\");",
                "    return \"charged \" + amount + \" on \" + node();",
                "}",
                "@Service(\"billing\")",
                "@Auth(\"refund\")",
                "public String refund(int amount) { return \"refunded \" + amount; }",
                "@Service(\"billing\")",
                "@Auth",
                "public String whoami() { return str(get(LynAuth.user(), \"name\")); }",
                "@Service(\"billing\")",
                "public String audit() { return \"SECRET-audit\"; }",
                "public String local() { return \"local on \" + node(); }"),
            "src/AppSetup.java", String.join("\n",
                "package dev.lyn.compiled;",
                "public final class AppSetup {",
                "    public static void configure(dev.lyn.http.LynApp app) {",
                "        dev.lyn.auth.LynAuth.defineGate(\"refund\", u -> u instanceof java.util.Map && \"admin\".equals(((java.util.Map<?, ?>) u).get(\"role\")));",
                "    }",
                "}"));
    }

    private static void serviceFunctionsRunOnTheirNode() throws Exception {
        Path dir = serviceApp();
        String secret = "align-mesh-secret-0123456789abcdef";
        LynApp gateway = LynApp.fromDir(dir);
        LynAppTester visitor = new LynAppTester(gateway);
        visitor.rpc("charge", 5).assertOk().assertJsonPath("result", "charged 5 on null"); // one process: an ordinary function
        visitor.rpc("audit").assertStatus(404);

        Path env = Files.createTempFile("lynj-align-env-", ".env");
        Java8.writeString(env, "LYN_SERVICE_SECRET=" + secret + "\n");
        LynEnv.load(env, true);
        LynConfig nodeCfg = LynConfig.load(dir);
        nodeCfg.serviceOnly = true;
        LynApp node = new LynApp(nodeCfg);
        List<String> bodies = Collections.synchronizedList(new ArrayList<String>());
        node.use((req, next) -> { bodies.add(req.rawBody()); return next.apply(req); });
        dev.lyn.http.DevServer server = new dev.lyn.http.DevServer(node, "127.0.0.1", 4725, true);
        server.start();
        try {
            LynService.register("billing", "http://127.0.0.1:4725", secret);
            gateway = LynApp.fromDir(dir); // fresh rate-limit counts
            visitor = new LynAppTester(gateway);
            visitor.rpc("local").assertOk().assertJsonPath("result", "local on null");
            eq(0, bodies.size(), "A function without @Service stays here");
            visitor.rpc("charge", 5).assertOk().assertJsonPath("result", "charged 5 on null");
            eq(1, bodies.size(), "A @Service function runs on its node");
            Map<String, String> h = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1");
            visitor.request("POST", "/_lyn/rpc", h, "{\"fn\":\"charge\",\"args\":{\"amount\":0}}".getBytes(StandardCharsets.UTF_8))
                .assertStatus(409).assertSee("Amount too small");
            LynAppTester.Result failed = visitor.rpc("charge", 500).assertStatus(500);
            ok(!failed.body().contains("SECRET"), "An unexpected error stays in the log: " + failed.body());
            visitor.rpc("charge", 5).assertStatus(429); // the fourth: counted once per call, on the gateway
            int sent = bodies.size();
            eq(3, sent, "A refused call isn't forwarded");

            visitor.rpc("whoami").assertStatus(401);
            visitor.rpc("refund", 5).assertStatus(401);
            visitor.rpc("audit").assertStatus(404);
            new LynAppTester(gateway).actingAs(Java8.mapOf("name", "Eve", "role", "member")).rpc("refund", 5).assertStatus(403);
            eq(sent, bodies.size(), "Guards run on the gateway, before the call");
            new LynAppTester(gateway).actingAs(Java8.mapOf("name", "Ann", "role", "admin")).rpc("whoami").assertOk().assertJsonPath("result", "Ann");
            new LynAppTester(gateway).actingAs(Java8.mapOf("name", "Ann", "role", "admin")).rpc("refund", 7).assertOk().assertJsonPath("result", "refunded 7");
            eq("SECRET-audit", LynService.call("billing", "audit", null), "LynService.call reaches one browser code doesn't call");
            for (int i = 0; i < 4; i++) { // the same call again within a second is a new call, not a replay of the first
                eq("SECRET-audit", LynService.call("billing", "audit", null), "Identical call " + (i + 2));
                new LynAppTester(gateway).actingAs(Java8.mapOf("name", "Ann", "role", "admin")).rpc("whoami").assertOk();
            }

            // The node trusts a user only inside a signed body
            String claim = "{\"fn\":\"whoami\",\"args\":[],\"forwarded\":true,\"user\":{\"name\":\"Mallory\"}}";
            new LynAppTester(node).request("POST", "/_lyn/rpc", h, claim.getBytes(StandardCharsets.UTF_8)).assertStatus(401);
            LynAppTester.Result onGateway = new LynAppTester(LynApp.fromDir(dir)).request("POST", "/_lyn/rpc", h, claim.getBytes(StandardCharsets.UTF_8)).assertStatus(401);
            ok(!onGateway.body().contains("Mallory"), "A visitor can't claim a user on the gateway");

            LynService.register("billing", "http://127.0.0.1:4725", "another-secret-0123456789abcdef0123");
            new LynAppTester(LynApp.fromDir(dir)).rpc("charge", 5).assertStatus(500); // not the visitor's 401
        } finally {
            server.stop();
        }
        for (String[] bad : new String[][] {
            { "@Service(\"billing\")\nprivate String x() { return \"\"; }", "it is private" },
            { "@Service(\"billing\")\n@Route(\"/x\")\npublic String x() { return \"\"; }", "@Route" },
            { "@Service(\"billing\")\npublic LynNode X() { return (<p>x</p>); }", "component" },
            { "@Service(NAME)\npublic String x() { return \"\"; }", "written out" } }) {
            String out = cli("check", project("ui/api/x.lynj", bad[0]).toString());
            ok(out.startsWith("1:") && out.contains(bad[1]), "Compile error: " + out);
        }
        assertions += 12;
    }

    private static void splitStartsTheServices() throws Exception {
        Path dir = serviceApp();
        String plan = cli("split:plan", dir.toString());
        ok(plan.startsWith("0:billing:") && plan.contains("charge()\n") && plan.contains("audit()  (LynService.call only)") && !plan.contains("local()"), "split:plan: " + plan);
        ok(cli("split:plan", dir.toString(), "--json").contains("\"billing\":["), "split:plan --json");
        ok(cli("serve", dir.toString(), "--port", "0", "--split=nope").contains("no function has @Service(\"nope\")"), "An unknown service is an error");

        int port = TestKit.freePort(), other = TestKit.freePort();
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(log, true, "UTF-8");
        Thread t = new Thread(() -> {
            try { LynCli.run(new String[] { "serve", dir.toString(), "--port", String.valueOf(port), "--no-worker", "--split", "--split-port=" + other }, ps, ps); } catch (Exception e) { e.printStackTrace(ps); }
        });
        t.start();
        try {
            waitForHttp("http://127.0.0.1:" + port + "/_lyn/health", 90_000, log);
            Map<String, String> h = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1");
            String charged = Java8.httpRequest("POST", "http://127.0.0.1:" + port + "/_lyn/rpc", h, "{\"fn\":\"charge\",\"args\":[5]}".getBytes(StandardCharsets.UTF_8), 10_000).bodyString();
            ok(charged.contains("charged 5 on billing"), "The browser's RPC ran in the billing process: " + charged);
            String here = Java8.httpRequest("POST", "http://127.0.0.1:" + port + "/_lyn/rpc", h, "{\"fn\":\"local\",\"args\":[]}".getBytes(StandardCharsets.UTF_8), 10_000).bodyString();
            ok(here.contains("local on null"), "Other functions stay: " + here);
            eq(401, Java8.httpRequest("POST", "http://127.0.0.1:" + other + "/_lyn/rpc", h, "{\"fn\":\"charge\",\"args\":[5]}".getBytes(StandardCharsets.UTF_8), 10_000).status, "The node refuses unsigned calls");
        } finally {
            t.interrupt();
            t.join(20_000);
        }
        boolean up = true;
        for (long until = System.currentTimeMillis() + 15_000; up && System.currentTimeMillis() < until; ) {
            try { Java8.httpRequest("GET", "http://127.0.0.1:" + other + "/_lyn/health", new HashMap<String, String>(), null, 1000); Thread.sleep(100); } catch (IOException gone) { up = false; }
        }
        ok(!up, "The service process stops with serve");
    }

    private static void waitForHttp(String url, long ms, ByteArrayOutputStream log) throws Exception {
        for (long until = System.currentTimeMillis() + ms; System.currentTimeMillis() < until; Thread.sleep(100)) {
            try { if (Java8.httpRequest("GET", url, new HashMap<String, String>(), null, 1000).status < 500) return; } catch (IOException notYet) { /* starting */ }
        }
        throw new AssertionError("AlignTest: " + url + " never answered:\n" + log.toString("UTF-8"));
    }

    private static void liveEventsThroughASharedStore() throws Exception {
        Path cache = Files.createTempDirectory("lynj-align-live-");
        LiveHub a = new LiveHub(), b = new LiveHub();
        a.notify("old", 1);
        throwsWith("several processes share", () -> a.shareThrough(new dev.lyn.cache.LynCache.MemoryStore()), "A per-process store is refused");
        a.shareThrough(new dev.lyn.cache.LynCache.FileStore(cache));
        b.shareThrough(new dev.lyn.cache.LynCache.FileStore(cache));
        try {
            a.notify("notes", Java8.mapOf("id", 7));
            eq(1, a.since(0, Java8.listOf("notes")).size(), "The sender's own visitors see it at once");
            List<Map<String, Object>> got = Collections.emptyList();
            for (long until = System.currentTimeMillis() + 5000; got.isEmpty() && System.currentTimeMillis() < until; Thread.sleep(20)) got = b.since(0, Java8.listOf("notes"));
            eq(1, got.size(), "Another process's hub gets it");
            eq("7", String.valueOf(((Map<?, ?>) got.get(0).get("payload")).get("id")), "with its payload");
            b.notify("notes", "second");
            List<Map<String, Object>> both = Collections.emptyList();
            for (long until = System.currentTimeMillis() + 5000; both.size() < 2 && System.currentTimeMillis() < until; Thread.sleep(20)) both = a.since(0, Java8.listOf("notes"));
            eq("[" + (b.cursor()) + ", second]", Java8.listOf(both.get(1).get("id"), both.get(1).get("payload")).toString(), "One numbering for every node");
            eq(a.etagFor(Java8.listOf("notes")), b.etagFor(Java8.listOf("notes")), "and one ETag");
        } finally {
            a.shareThrough(null);
            b.shareThrough(null);
        }
    }

    private static void typedPageQueryValues() throws Exception {
        Path dir = project(
            "ui/pages/products.lynj", "public LynNode Products() {\n"
                + "    String q = Page.query(\"q\", \"all\");\n"
                + "    int page = Page.queryInt(\"page\", 1);\n"
                + "    double min = Page.queryDouble(\"min\", 0.5);\n"
                + "    boolean stock = Page.queryBool(\"stock\", false);\n"
                + "    return (<p id=\"r\">{q}|{page + 1}|{min * 2}|{stock ? \"yes\" : \"no\"}</p>);\n"
                + "}");
        LynAppTester t = new LynAppTester(LynApp.fromDir(dir));
        String a = t.get("/products?q=desk&page=4&min=1.5&stock=on").assertOk().body();
        ok(a.contains("desk|5|3.0|yes"), "Typed query values: " + a);
        String b = t.get("/products").assertOk().body();
        ok(b.contains("all|2|1.0|no"), "Defaults when missing: " + b);
        String c = t.get("/products?q=&page=x&min=NaN&stock=maybe").assertOk().body();
        ok(c.contains("all|2|1.0|no"), "Defaults when empty or malformed: " + c);
        String d = t.get("/products?page=99999999999").assertOk().body();
        ok(d.contains("all|2|"), "An int out of range gives the default: " + d);
    }

    private static void serverContextAndPolicies() throws Exception {
        Path dir = project(
            "src/AppSetup.java", String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.http.LynApp;",
                "import dev.lyn.cache.LynCache;",
                "import dev.lyn.runtime.LynContext;",
                "public final class AppSetup {",
                "    public static void configure(LynApp app) {",
                "        LynContext.set(\"locale\", \"fr\");",
                "        LynContext.define(\"plan\", () -> { LynCache.increment(\"plan-calls\", 1, null); return \"pro\"; });",
                "        LynContext.set(\"apiKey\", \"sk-SECRET\").serverOnly();",
                "        LynContext.set(\"metrics\", 42).allow(\"Admin*\");",
                "    }",
                "}"),
            "ui/pages/index.lynj", "public LynNode Home() {\n"
                + "    String loc = context(\"locale\", \"en\");\n"
                + "    String plan = String.valueOf(LynContext.get(\"plan\", \"free\")) + String.valueOf(LynContext.get(\"plan\", \"free\"));\n"
                + "    String key = String.valueOf(LynContext.get(\"apiKey\", \"\")).substring(0, 3);\n"
                + "    return (<div><p id=\"l\">{loc}</p><p id=\"p\">{plan}</p><p id=\"k\">{key}</p><button onClick={() -> { loc = \"de\"; }}>de</button></div>);\n"
                + "}",
            "ui/pages/leak.lynj", "public LynNode Leak() { String k = context(\"apiKey\", \"\"); return (<p>{k}</p>); }",
            "ui/pages/admin.lynj", "public LynNode AdminStats() { int m = context(\"metrics\", 0); return (<p id=\"m\">{m}</p>); }",
            "ui/pages/other.lynj", "public LynNode Other() { int m = context(\"metrics\", 0); return (<p>{m}</p>); }");
        LynApp app = LynApp.fromDir(dir);
        LynAppTester t = new LynAppTester(app);
        String home = t.get("/").assertOk().body();
        ok(home.contains("<p id=\"l\">") && home.contains("fr") && home.contains("propro") && home.contains("sk-"), "Context from AppSetup: " + home);
        t.get("/").assertOk();
        eq(2L, ((Number) dev.lyn.cache.LynCache.get("plan-calls")).longValue(), "A defined value is computed once per request");
        LynAppTester.Result leak = t.get("/leak");
        ok(leak.status() == 403 && !leak.body().contains("SECRET"), "A server-only key can't be bound to the browser: " + leak.status());
        ok(t.get("/admin").assertOk().body().contains("42"), "An allowed component binds it");
        ok(t.get("/other").status() == 403, "Another component can't");
        eq("fr", dev.lyn.runtime.LynContext.get("locale", "en"), "Server code reads it directly");
    }

    private static void serveRunsAQueueWorker() throws Exception {
        int port = TestKit.freePort();
        Path queueDir = Files.createTempDirectory("lynj-align-q-");
        Path dir = queueApp(queueDir);
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outBuf, true, "UTF-8");
        Thread serve = new Thread(() -> LynCli.run(new String[] { "serve", dir.toString(), "--port", String.valueOf(port) }, out, out));
        serve.setDaemon(true);
        serve.start();
        try {
            long deadline = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < deadline && !outBuf.toString("UTF-8").contains("Queue:")) Thread.sleep(25);
            ok(outBuf.toString("UTF-8").contains("worker running"), "serve says it runs a worker: " + outBuf.toString("UTF-8"));

            // A visitor's click dispatches the job over HTTP; serve's worker completes it
            HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/_lyn/rpc").openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-Lyn-Rpc", "1");
            try (OutputStream os = c.getOutputStream()) { os.write("{\"fn\":\"startReport\",\"args\":[3]}".getBytes(StandardCharsets.UTF_8)); }
            eq(200, c.getResponseCode(), "RPC dispatched the job");
            String jobId = String.valueOf(LynJson.parseObject(new String(Java8.readAllBytes(c.getInputStream()), StandardCharsets.UTF_8)).get("result"));
            Map<String, Object> p = null;
            deadline = System.currentTimeMillis() + 10000;
            while (System.currentTimeMillis() < deadline) {
                p = LynQueue.progress(jobId);
                if (p != null && "completed".equals(p.get("status"))) break;
                Thread.sleep(50);
            }
            eq("completed", p == null ? null : p.get("status"), "serve's worker completed the job: " + p);
            eq("report for 3", p.get("result"), "...with the handler's result");
        } finally {
            serve.interrupt();
            serve.join(5000);
        }
        ok(!serve.isAlive(), "Interrupting serve stops it");
        Thread.sleep(600);
        boolean workerAlive = false;
        for (Thread t : Thread.getAllStackTraces().keySet()) workerAlive |= t.getName().equals("lyn-queue-worker") && t.isAlive();
        ok(!workerAlive, "...and its worker");
    }
}
