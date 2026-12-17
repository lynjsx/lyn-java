package dev.lyn;

import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import dev.lyn.runtime.LynCall;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.Objects;

/**
 * The browser runtime files shared with Lyn PHP (runtime/call.js, runtime/components.js) and what Java wires to them:
 * call()'s errorData and code, an island's text kept as the server wrote it (a whole double, a long past 2^53, and
 * lyn.keepServerText), and a component's failed update reported for it alone. test/fixtures/runtime-sync is served
 * over HTTP (LynAppTester) and to Node (test/node_runtime_sync_test.mjs).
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
        fixtureOverHttp();
        fixtureInNode();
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
