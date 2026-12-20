package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.LiveHub;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The demo apps written for Java 11, 17, 21 and 25 (examples/java11 to examples/java25), and what newer Java needs of
 * the framework: records as data, text blocks in server functions.
 *
 * <p>Every version's app that the running JDK can compile answers the same requests as the Java 8 app in examples/,
 * and the answers must be the same. An app for a newer Java must not compile: it would mean that the app uses nothing
 * of its own version.</p>
 */
public final class JavaVersionsTest {
    private static final int JDK = jdk();
    private static final int[] VERSIONS = {11, 17, 21, 25};

    /** What each app is asked, in order: a path to get, or the JSON of a server function and its arguments. */
    private static final Map<String, String[]> REQUESTS = new LinkedHashMap<>();

    static {
        REQUESTS.put("taskboard", new String[] {
            "/", "/?priority=high", "/about", "/nope", "/style.css", "/api/stats",
            "['listTasks']", "['createTask','A','high']", "['createTask','','urgent']", "['createTask',null,null]",
            "['createTask','  New task  ','high']", "['createTask','No prio','']", "['moveTask','t5','doing']",
            "['moveTask','t999','done']", "['moveTask','','x']", "['moveTask','t4','done']", "['deleteTask','t1']",
            "['deleteTask','t1']", "['deleteTask',null]", "['nope']", "['listTasks']", "/api/stats", "/"
        });
        REQUESTS.put("roster", new String[] {
            "/", "/?dept=icu&q=nair", "/staff", "/staff?dept=ER", "/requests", "/requests?tab=all", "/nope", "/style.css",
            "/api/roster", "/api/shifts", "/api/staff", "['rosterListShifts']", "['rosterListSwaps']", "['rosterListTimeOff']",
            "['rosterClaimShift','sh131']", "['rosterClaimShift','sh131']", "['rosterClaimShift','zzz']", "['rosterClaimShift',null]",
            "['rosterAddShift','OPEN','er','wed','evening','  hi ']", "['rosterAddShift','e2','ICU','SUN','night',null]",
            "['rosterAddShift',null,null,null,null,null]", "['rosterAddShift','e99','XX','zzz','long','n']",
            "['rosterUnassignShift','sh101']", "['rosterUnassignShift',null]", "['rosterDeleteShift','sh102']",
            "['rosterDeleteShift','sh102']", "['rosterDeleteShift',null]",
            "['rosterReviewSwap','sw1','approved']", "['rosterReviewSwap','sw2','nah']", "['rosterReviewSwap',null,null]",
            "['rosterReviewTimeOff','to1','approved']", "['rosterReviewTimeOff','q','approved']",
            "['rosterSubmitSwap','sh105','OPEN','tired']", "['rosterSubmitSwap','sh105','e3',' x ']",
            "['rosterSubmitSwap','zz','e3','long enough']", "['rosterSubmitSwap',null,null,null]",
            "['rosterReviewSwap','sw201','approved']", "['rosterSubmitTimeOff','Next Wed','CME','Conference']",
            "['rosterSubmitTimeOff','','','']", "['rosterSubmitTimeOff','Next Wed','','no']",
            "['rosterSwitchPersona','e2']", "['rosterSwitchPersona','zz']", "['rosterSwitchPersona',null]",
            "['rosterDeleteShift','sh103']", "['rosterReviewSwap','sw1','approved']", "['rosterClaimShift','sh128']",
            "/", "/staff", "/requests?tab=all", "/api/roster", "/api/staff", "/api/shifts"
        });
        REQUESTS.put("coop", new String[] {
            "/", "/savings", "/loans", "/approvals", "/login", "/nope", "/style.css", "/api/dashboard", "/api/approvals", "/api/personas",
            "['coopDashLedger']", "['coopDashLoans']", "['coopRecordSavingsTx','savings','deposit',100.5,'  pay ']",
            "['coopRecordSavingsTx','cbu','deposit',1000,null]", "['coopRecordSavingsTx','cbu','withdrawal',10,'']",
            "['coopRecordSavingsTx','savings','withdrawal',10.25,'']", "['coopRecordSavingsTx','savings','withdrawal',499999,'']",
            "['coopRecordSavingsTx','savings','deposit',0,'']", "['coopRecordSavingsTx','savings','deposit',500001,'']",
            "['coopRecordSavingsTx','savings','deposit','abc','']", "['coopSavingsLedger']",
            "['coopApplyLoan','Emergency Loan',20000,12,'marco','New roof']", "['coopApplyLoan','',20000,7,' david ','New roof']",
            "['coopApplyLoan','x',999,12,'marco','New roof']", "['coopApplyLoan','x',20000,12,'elena','New roof']",
            "['coopApplyLoan','x',20000,12,'marco','abc']", "['coopApplyLoan',null,20000,24,'zz','long enough']",
            "['coopLoanPendingCount']", "/loans", "/approvals",
            "['coopReviewLoan','LN-2026-024','approved','']", "['coopReviewLoan','LN-2026-025','declined',' no ']",
            "['coopReviewLoan','zz','approved','']", "['coopReviewLoan',null,null,null]",
            "['coopReviewRequest','APR-101','approved','']", "['coopReviewRequest','APR-102','approved','ok']",
            "['coopReviewRequest','zz','approved','']", "['coopGetHistory']", "['coopApprovalsSwitch','carla']",
            "['coopReviewLoan','LN-2026-014','approved','']", "['coopReviewRequest','APR-101','approved','']",
            "['coopDashSwitch','zz']", "['coopDashSwitch',null]", "['coopLoginPersona','marco']",
            "/", "/savings", "/loans", "/approvals", "/login", "/api/dashboard", "/api/approvals", "/api/personas"
        });
        REQUESTS.put("site", new String[] {
            "/", "/products", "/products?cat=tea", "/products?q=uji", "/products?sort=price-asc", "/products?q=zzzz", "/about", "/nowhere",
            "/site.css", "/products/zzz", "/products/green-tea", "/products/kettle", "/api/products", "/api/cart", "/api/stats",
            "['sitePlaceOrder','Ann','a@b.c','']", "['siteQuickAdd','green-tea']", "['siteQuickAdd','zz']", "['siteQuickAdd',null]",
            "['siteAddProduct',' teapot ',3]", "['siteAddProduct','kettle',500]", "['siteAddProduct','kettle',-5]",
            "['siteAddProduct','kettle','x']", "['siteSetCartQty','green-tea',500]", "['siteSetCartQty','zz',5]",
            "['siteSetCartQty','teapot',0]", "['siteSetCartQty','chasen',2]", "['siteRemoveCartItem','kettle']",
            "['siteRemoveCartItem',null]", "['siteCartItems']", "/", "/api/cart",
            "['sitePlaceOrder','A','a@b.c','']", "['sitePlaceOrder','Ann','ab.c','']", "['sitePlaceOrder',null,null,null]",
            "['sitePlaceOrder',' Ann ',' a@b.c ',' gift ']", "/api/stats"
        });
    }

    private static int assertions = 0;

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError(msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + "\n  expected: " + expected + "\n  actual:   " + actual);
        }
    }

    public static int runAll() throws Exception {
        assertions = 0;
        try {
            rosterDeletesNothingForNull();
            appsAnswerLikeTheJava8Ones();
            if (JDK >= 15) textBlocksInServerFunctions();
            if (JDK >= 16) recordsAsData();
        } finally {
            resetAll();
        }
        return assertions;
    }

    private static int jdk() {
        String v = System.getProperty("java.specification.version");
        return Integer.parseInt(v.startsWith("1.") ? v.substring(2) : v);
    }

    /** What an app puts in the framework's own registries, so that the next app starts with none of it. */
    private static void resetAll() {
        AdminRegistry.reset();
        AdminGroups.reset();
        Permissions.reset();
        LynAuth.reset();
        LiveHub.resetGlobal();
    }

    private static Path example(String name) {
        return Paths.get("examples").toAbsolutePath().normalize().resolve(name);
    }

    /** The Java 8 store looped forever, with its lock held, when a call named no shift. */
    private static void rosterDeletesNothingForNull() throws Exception {
        resetAll();
        final LynAppTester app = LynAppTester.fromDir(example("roster"));
        final int[] status = {0};
        Thread call = new Thread(() -> status[0] = app.rpc("rosterDeleteShift", new Object[] {null}).status());
        call.setDaemon(true);
        call.start();
        call.join(30_000);
        ok(!call.isAlive(), "rosterDeleteShift(null) must answer");
        eq(500, status[0], "rosterDeleteShift(null) reports that there is no such shift");
    }

    private static void appsAnswerLikeTheJava8Ones() throws IOException {
        for (Map.Entry<String, String[]> e : REQUESTS.entrySet()) {
            String name = e.getKey();
            List<String> java8 = null;
            for (int version : VERSIONS) {
                Path dir = example("java" + version).resolve(name);
                String label = "examples/java" + version + "/" + name;
                eq(files(example(name).resolve("public")), files(dir.resolve("public")), label + " has the Java 8 app's public files");
                if (version > JDK) {
                    ok(!compiles(dir), label + " must use something that Java " + JDK + " doesn't have");
                    continue;
                }
                if (java8 == null) java8 = answers(name, example(name), e.getValue());
                List<String> answers = answers(name, dir, e.getValue());
                for (int i = 0; i < java8.size(); i++) eq(java8.get(i), answers.get(i), label + ", answer " + (i + 1));
            }
        }
    }

    private static boolean compiles(Path dir) {
        return new LynProject(LynConfig.load(dir)).checkAll().ok();
    }

    private static Map<String, String> files(Path dir) throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.filter(Files::isRegularFile).collect(Collectors.toList())) {
                out.put(dir.relativize(p).toString(), new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }

    private static List<String> answers(String name, Path dir, String[] requests) {
        resetAll();
        LynAppTester app = LynAppTester.fromDir(dir);
        List<String> out = new ArrayList<>();
        PrintStream err = System.err;
        System.setErr(new PrintStream(new ByteArrayOutputStream())); // the server logs each refusal with its stack trace
        try {
            for (String request : requests) {
                if (request.startsWith("/")) {
                    out.add(answer(request, app.get(request)));
                } else {
                    List<?> call = (List<?>) LynJson.parse(request.replace('\'', '"'));
                    out.add(answer(request, app.rpc((String) call.get(0), call.subList(1, call.size()).toArray())));
                }
            }
            if (name.equals("taskboard")) adminAnswers(app, out);
        } finally {
            System.setErr(err);
        }
        return out;
    }

    /** The admin console's data, a CSV import as a trial and for real, an invitation and the purge. */
    private static void adminAnswers(LynAppTester app, List<String> out) {
        Map<String, String> headers = new LinkedHashMap<>(Java8.<String, String>mapOf(
            "X-Lyn-Admin", "1", "Content-Type", "application/json", "Host", "localhost:8084"));
        LynAppTester.Result login = app.request("POST", "/_lyn/admin/api/dev-login", headers, utf8("{\"id\":\"1\"}")).assertOk();
        String cookie = login.header("Set-Cookie");
        headers.put("Cookie", cookie.substring(0, cookie.indexOf(';')));
        app.withHeader("Cookie", headers.get("Cookie"));

        String csv = "Title,Priority,Col\r\nGood one,HIGH,todo\r\n\r\nX,low,todo\r\nBad prio,urgent,\r\nBad col,,later\r\n\"Quoted \"\"q\"\", x\",,\r\nShort\r\n";
        for (String dryRun : new String[] {"true", "false"}) {
            LynAppTester.Result imported = app.postMultipart("/api/admin/tasks/import",
                Java8.mapOf("dryRun", dryRun), "file", "t.csv", "text/csv", utf8(csv)).assertOk();
            imported.assertJsonPath("imported", 3).assertJsonPath("skipped", 3);
            out.add(answer("import, dryRun=" + dryRun, imported));
        }
        out.add(answer("empty import", app.postMultipart("/api/admin/tasks/import",
            Collections.<String, String>emptyMap(), "file", "t.csv", "text/csv", new byte[0])));
        for (String body : new String[] {
            "{\"name\":\" Zed \",\"email\":\"Z@X.io\",\"role\":\"lead\"}", "{\"name\":\"Z\",\"email\":\"bad\",\"role\":\"boss\"}"
        }) {
            out.add(answer(body, app.request("POST", "/api/admin/users/invite", headers, utf8(body))));
        }
        out.add(answer("purge", app.request("POST", "/_lyn/admin/api/invoke", headers,
            utf8("{\"id\":\"admin_rpc:adminPurgeCompleted\",\"args\":{}}"))));
        for (String path : new String[] {
            "/api/admin/stats", "/api/admin/priority-chart", "/api/admin/tasks?priority=HIGH", "/api/admin/users",
            "/api/admin/audit", "/_lyn/admin/api/schema", "/_lyn/admin/api/rbac"
        }) {
            out.add(answer(path, app.request("GET", path, headers, new byte[0]).assertOk()));
        }
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Status and body, without what differs from run to run and without the label that names the Java version. */
    private static String answer(String request, LynAppTester.Result r) {
        return request + " -> " + r.status() + " " + r.body()
            .replaceAll("Lyn (on Java \\d+|Java)", "Lyn")
            .replaceAll("\"ref\":\"[^\"]*\"|\\(ref [^)]*\\)", "REF")
            .replaceAll("\"durationMs\":[\\d.]+", "MS")
            .replaceAll("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d(:\\d\\d)?", "TIME")
            .replaceAll("\\?v=[0-9a-f]+", "?v=")
            .replaceAll("(content|data-lyn-[a-z]+)=\"[0-9a-f]{12}\"", "$1=")
            // JDK 14 and later say what was null
            .replaceAll("java\\.lang\\.NullPointerException|Cannot invoke [^\\n]*? is null", "NPE");
    }

    private static LynAppTester app(String page, String... sources) throws IOException {
        resetAll();
        Path dir = Files.createTempDirectory("lynj-versions-");
        Files.createDirectories(dir.resolve("ui/pages"));
        Files.createDirectories(dir.resolve("src"));
        Java8.writeString(dir.resolve("lyn.json"), "{\"navigation\":\"mpa\"}");
        Java8.writeString(dir.resolve("ui/pages/index.lynj"), page);
        for (int i = 0; i < sources.length; i += 2) Java8.writeString(dir.resolve("src").resolve(sources[i]), sources[i + 1]);
        return LynAppTester.fromDir(dir);
    }

    /** Quotes, braces and comment marks in a text block are text. */
    private static void textBlocksInServerFunctions() throws IOException {
        LynAppTester app = app(String.join("\n",
            "public String note(String name) {",
            "    var text = \"\"\"",
            "        Say \"{ hi\", it's // not a comment",
            "        /* nor this: \\\"\"\" ( [",
            "        \"\"\";",
            "    return text + name;",
            "}",
            "public LynNode Home() {",
            "    String shown = state(\"\");",
            "    return (<button onClick={() -> { shown = note(\"Ann\"); }}>{shown}</button>);",
            "}"));
        app.get("/").assertOk();
        app.rpc("note", "Ann").assertOk()
            .assertJsonPath("result", "Say \"{ hi\", it's // not a comment\n/* nor this: \"\"\" ( [\nAnn");
    }

    /** A record is an object with its components, in their order, in JSON and for get(), size(), keys() and withKey(). */
    private static void recordsAsData() throws IOException {
        LynAppTester app = app(String.join("\n",
            "public List<Point> points() { return List.of(new Point(\"b\", 2, null), new Point(\"a\", 1, new Tag(\"red\"))); }",
            "public Map<String, Object> helpers() {",
            "    var p = new Point(\"b\", 2, null);",
            "    return mapOf(\"name\", get(p, \"name\"), \"none\", get(p, \"nope\", \"-\"), \"size\", size(p), \"keys\", keys(p),",
            "        \"with\", withKey(p, \"x\", 5), \"sorted\", sortBy(points(), \"name\", false));",
            "}",
            "public LynNode Home() {",
            "    List<Point> rows = state(points());",
            "    return (<ul onClick={() -> { rows = points(); helpers(); }}>{map(rows, p -> (<li>{get(p, \"name\")}={get(p, \"x\")}</li>))}</ul>);",
            "}"),
            "Point.java", "package dev.lyn.compiled;\npublic record Point(String name, int x, Tag tag) {}\n",
            "Tag.java", "package dev.lyn.compiled;\n/** Not public: its components are read all the same. */\nrecord Tag(String color) {}\n");
        String b = "{\"name\":\"b\",\"x\":2,\"tag\":null}";
        String a = "{\"name\":\"a\",\"x\":1,\"tag\":{\"color\":\"red\"}}";
        app.rpc("points").assertOk().assertSee("[" + b + "," + a + "]");
        app.rpc("helpers").assertOk()
            .assertSee("{\"name\":\"b\",\"none\":\"-\",\"size\":3,\"keys\":[\"name\",\"x\",\"tag\"],")
            .assertSee("\"with\":{\"name\":\"b\",\"x\":5,\"tag\":null},\"sorted\":[" + a + "," + b + "]");
        app.get("/").assertOk().assertSee("color").assertDontSee("Point[");
        ok(app.get("/").body().replaceAll("<!--.*?-->", "").contains("b=2"), "A record's components are rendered");
    }
}
