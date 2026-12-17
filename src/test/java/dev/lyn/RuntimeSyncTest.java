package dev.lyn;

import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import dev.lyn.runtime.LynCall;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Objects;

/**
 * The browser runtime files shared with Lyn PHP (runtime/call.js, runtime/components.js) and what Java wires to them:
 * call()'s errorData and code, an island's text kept as the server wrote it (a whole double, a long past 2^53, and
 * lyn.keepServerText), and a component's failed update reported for it alone. test/fixtures/runtime-sync is served
 * over HTTP (LynAppTester) and to Node (test/node_runtime_sync_test.mjs). Also what Java's own nav.js, hmr.js and
 * blocks.js took from Lyn PHP: each component script run on its own, no <script> or <base> made from data, and SPA
 * navigation that gives the new page's islands their own state and loads the runtime modules they need.
 */
public final class RuntimeSyncTest {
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
        callSlots();
        componentInBrowserMarkupIsACompileError();
        fixtureOverHttp();
        fixtureInNode();
        isolationInNode();
        spaStateInNode();
        return assertions;
    }

    private static LynApp fixtureApp() {
        return LynApp.fromDir(Paths.get("test/fixtures/runtime-sync").toAbsolutePath());
    }

    /** LynCall's members on the server: what the first render shows before any response. */
    private static void callSlots() {
        LynCall c = new LynCall();
        eq(null, c.errorData, "errorData starts null");
        eq(0, c.code, "code starts 0");
    }

    /**
     * A component in markup the browser renders (here a condition in an island) is a compile error at its line, for
     * lynj check and for lynj serve: Lyn Java renders components on the server only, and never emits JavaScript that
     * can't run (it emitted __pe.comp(...), which nothing defines).
     */
    private static void componentInBrowserMarkupIsACompileError() throws Exception {
        Path dir = Files.createTempDirectory("lyn-rs-comp-");
        try {
            Files.createDirectories(dir.resolve("ui/pages"));
            Java8.writeString(dir.resolve("ui/pages/index.lynj"), "// header line\n"
                + "public LynNode Badge(String label) { return (<b>{label}</b>); }\n"
                + "public LynNode Index() {\n"
                + "    boolean show = state(true);\n"
                + "    return (<main><button onClick={() -> { show = !show; }}>t</button>\n"
                + "        {show ? (<Badge label=\"x\" />) : null}</main>);\n"
                + "}\n");
            LynProject proj = new LynProject(LynConfig.load(dir));
            try {
                LynProject.CheckResult res = proj.checkAll();
                ok(!res.ok(), "lynj check refuses a component in markup the browser renders");
                Map<String, Object> d = res.diagnostics().get(0);
                String msg = String.valueOf(d.get("message"));
                ok(msg.contains("<Badge>") && msg.contains("server only") && msg.contains("inline"), "the message says what to do: " + msg);
                eq(6, ((Number) d.get("line")).intValue(), "reported at the component's line: " + msg);
            } finally {
                proj.close();
            }
            // lynj serve: the app doesn't start, with the same error at its line
            String served;
            try {
                LynApp app = LynApp.fromDir(dir);
                try {
                    LynAppTester.Result r = new LynAppTester(app).get("/");
                    served = r.status() + " " + r.body();
                } finally {
                    app.project().close();
                }
            } catch (LynErrors.CompileError e) {
                served = e.getMessage();
            }
            ok(served.contains("index.lynj:6:") && served.contains("<Badge>"), "serve reports it at its line: " + served);
        } finally {
            deleteTree(dir.toFile());
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static void fixtureOverHttp() throws Exception {
        LynApp app = fixtureApp();
        try {
            LynAppTester t = new LynAppTester(app);
            String html = t.get("/").assertOk().body();
            // The browser binds both new slots, and the island's state starts them as the server rendered them
            ok(html.contains("\"errorData\": \"signup_errorData\"") && html.contains("\"code\": \"signup_code\""), "call() binds errorData and code: " + html);
            ok(html.contains("\"signup_errorData\":null") && html.contains("\"signup_code\":0"), "errorData and code in the island's state: " + html);
            ok(html.contains("(s.signup_code)"), "signup.code reads the call's code in the browser: " + html);
            // call(() -> fn(x)): the callback returns fn's value, the call's data
            ok(html.contains("{ return await __lyn.callServer(\"saveEmail\", [s.email]); }"), "an expression callback returns its value: " + html);
            ok(html.matches("(?s).*<p id=\"signup-code\"><!--pe:t:\\d+-->0<!--.*"), "the server renders code 0: " + html);
            ok(html.matches("(?s).*<p id=\"signup-none\"><!--pe:t:\\d+-->none<!--.*"), "the server renders errorData null: " + html);
            // The endpoint's 422: per-field errors in "data" (what call()'s errorData is)
            String body = t.post("/api/signup", "{\"email\": \"bad\", \"name\": \"\"}".getBytes(StandardCharsets.UTF_8), "application/json")
                .assertStatus(422).body();
            ok(body.contains("\"data\":{\"errors\":{\"email\":\"email must be a valid email\",\"name\":\"name is required\"}}"), "422 body: " + body);
            // Numbers as Java writes them
            String numbers = t.get("/numbers").assertOk().body();
            ok(numbers.contains("-->3.0<!--") && numbers.contains("-->9007199254740993<!--") && numbers.contains("-->w=3.0<!--"), "numbers page: " + numbers);
        } finally {
            app.project().close();
        }
    }

    /**
     * runtime/dist in Node, pages from a map (test/node_runtime_isolation_test.mjs): after an SPA navigation or a hot
     * reload, one component script that throws is reported once and the islands after it still hydrate (nav.js
     * runScript); a <script>, <base> or a name that isn't a tag, from data, renders nothing in __pe.h / __pe.t and is
     * reported once (blocks.js).
     */
    private static void isolationInNode() throws Exception {
        Process proc = new ProcessBuilder("node", Paths.get("test/node_runtime_isolation_test.mjs").toAbsolutePath().toString())
            .redirectErrorStream(true).start();
        String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
        int code = proc.waitFor();
        ok(code == 0 && output.contains("NODE RUNTIME ISOLATION PASSED!"), "Node runtime isolation:\n" + output);
    }

    /**
     * SPA navigation between pages Java renders (test/fixtures/spa-state, node test/node_spa_state_test.mjs): / and
     * /beta both have islands i1 and i2, with their state at the end of <body>, outside the slot. Each page's islands
     * start from that page's state (nav.js swapState), the layout's island keeps its own, and /beta's blocks.js,
     * which / doesn't load, is loaded once before its components run (loadScripts). A page fetch redirected to another
     * site is a full page load, never swapped in; one redirected on this site is swapped in.
     */
    private static void spaStateInNode() throws Exception {
        LynApp app = LynApp.fromDir(Paths.get("test/fixtures/spa-state").toAbsolutePath());
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            Process proc = new ProcessBuilder("node", Paths.get("test/node_spa_state_test.mjs").toAbsolutePath().toString(), srv.baseUrl())
                .redirectErrorStream(true).start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            int code = proc.waitFor();
            ok(code == 0 && output.contains("NODE SPA STATE PASSED!"), "Node SPA state:\n" + output);
        } finally {
            srv.stop();
            app.project().close();
        }
    }

    private static void fixtureInNode() throws Exception {
        LynApp app = fixtureApp();
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            Process proc = new ProcessBuilder("node", Paths.get("test/node_runtime_sync_test.mjs").toAbsolutePath().toString(), srv.baseUrl())
                .redirectErrorStream(true).start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            int code = proc.waitFor();
            ok(code == 0 && output.contains("NODE RUNTIME SYNC E2E PASSED!"), "Node runtime-sync E2E:\n" + output);
        } finally {
            srv.stop();
            app.project().close();
        }
    }
}
