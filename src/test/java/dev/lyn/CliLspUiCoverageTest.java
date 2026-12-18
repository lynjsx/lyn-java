package dev.lyn;

import dev.lyn.cli.LynCli;
import dev.lyn.env.LynEnv;
import dev.lyn.json.LynJson;
import dev.lyn.lsp.LspServer;
import dev.lyn.queue.LynQueue;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.service.LynService;
import dev.lyn.ui.UiKit;
import dev.lyn.util.Java8;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Comprehensive coverage tests for LynCli, LspServer (JSON-RPC stdio framing & all handlers),
 * and UiKit (Entry.toMap, export/install validation, built-in fallback resolution).
 */
public final class CliLspUiCoverageTest {
    private static int assertions = 0;

    private CliLspUiCoverageTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        testUiKit();
        testLspServer();
        testLynCli();
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("CliLspUiCoverageTest failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void expectThrows(Class<? extends Throwable> exType, RunnableWithEx fn, String msg) {
        assertions++;
        try {
            fn.run();
        } catch (Throwable t) {
            if (exType.isInstance(t)) return;
            throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but got " + t.getClass().getName() + ": " + t.getMessage(), t);
        }
        throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but nothing was thrown");
    }

    private interface RunnableWithEx { void run() throws Exception; }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    private static void testUiKit() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-uikit-cov-");
        try {
            // Entry.toMap()
            UiKit.Entry dt = UiKit.find("DataTable");
            ok(dt != null, "DataTable exists in catalog");
            Map<String, Object> m = dt.toMap();
            eq("DataTable", m.get("name"), "Entry.toMap name");
            eq("Data", m.get("category"), "Entry.toMap category");
            ok(m.get("tags") instanceof List<?>, "Entry.toMap tags");

            // export: file with no components
            Path noComp = tmp.resolve("OnlyFn.lynj");
            Java8.writeString(noComp, "public String helper() { return \"x\"; }");
            expectThrows(IllegalArgumentException.class, () -> UiKit.export(noComp, null, null), "export file with no components throws");

            // export: outFile is a directory -> UncheckedIOException
            Path goodComp = tmp.resolve("GoodBox.lynj");
            Java8.writeString(goodComp, "public LynNode GoodBox() { return (<div>ok</div>); }");
            Path outDir = tmp.resolve("as-dir");
            Files.createDirectories(outDir);
            expectThrows(UncheckedIOException.class, () -> UiKit.export(goodComp, outDir, null), "export to dir throws UncheckedIOException");

            // install: invalid JSON, InvalidPathException path fallback, missing source, source with no component
            expectThrows(IllegalArgumentException.class, () -> UiKit.install("{bad-json\0", tmp, true), "install invalid json & invalid path");
            String noSrc = LynJson.stringify(Java8.linkedMap("schema", UiKit.SCHEMA, "language", UiKit.LANGUAGE, "name", "Foo", "source", "  "));
            expectThrows(IllegalArgumentException.class, () -> UiKit.install(noSrc, tmp, true), "install empty source throws");
            String noCompBundle = LynJson.stringify(Java8.linkedMap("schema", UiKit.SCHEMA, "language", UiKit.LANGUAGE, "name", "Foo", "source", "public String f() { return \"a\"; }"));
            expectThrows(IllegalArgumentException.class, () -> UiKit.install(noCompBundle, tmp, true), "install bundle without component throws");

            // writeComponent IOException -> UncheckedIOException (target file is a directory)
            Path destDir = tmp.resolve("comps");
            Files.createDirectories(destDir.resolve("Pagination.lynj"));
            expectThrows(UncheckedIOException.class, () -> UiKit.add("Pagination", destDir, true), "writeComponent to dir throws UncheckedIOException");

            // sanitizeName starting with non-letter
            String badNameBundle = LynJson.stringify(Java8.linkedMap("schema", UiKit.SCHEMA, "language", UiKit.LANGUAGE, "name", "123Bad", "source", "public LynNode A() { return (<div/>); }"));
            expectThrows(IllegalArgumentException.class, () -> UiKit.install(badNameBundle, tmp, true), "sanitizeName non-letter throws");

            // readBuiltIn missing component -> traverses classpath + sourceDirs() and throws IllegalStateException
            expectThrows(IllegalStateException.class, () -> {
                java.lang.reflect.Method rb = UiKit.class.getDeclaredMethod("readBuiltIn", String.class);
                rb.setAccessible(true);
                try {
                    rb.invoke(null, "DefinitelyMissingBuiltInComp");
                } catch (java.lang.reflect.InvocationTargetException ite) {
                    if (ite.getCause() instanceof RuntimeException) throw (RuntimeException) ite.getCause();
                    throw new RuntimeException(ite.getCause());
                }
            }, "readBuiltIn missing throws IllegalStateException");
        } finally {
            deleteTree(tmp);
        }
    }

    private static byte[] frameLsp(String json) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        byte[] hdr = ("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream out = new ByteArrayOutputStream(hdr.length + body.length);
        out.write(hdr, 0, hdr.length);
        out.write(body, 0, body.length);
        return out.toByteArray();
    }

    private static void testLspServer() throws Exception {
        String validLynj = String.join("\n",
            "@Route(\"/p\")",
            "public LynNode MyPage() { var x = state(1); return (<div>{x}</div>); }",
            "@Route(\"/api/hi\")",
            "public String sayHi() { return \"hi\"; }",
            "public String helperFn() { return \"ok\"; }"
        );
        String brokenLynj = "public LynNode Broken() { return (<div>unclosed); }";

        ByteArrayOutputStream reqStream = new ByteArrayOutputStream();
        reqStream.write(frameLsp("[]")); // non-Map JSON skipped
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Collections.emptyMap()))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap("jsonrpc", "2.0", "method", "initialized"))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "textDocument/didOpen",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", "file:///tmp/test.lynj", "text", validLynj))
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "id", 2, "method", "textDocument/documentSymbol",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", "file:///tmp/test.lynj"))
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "textDocument/didSave",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", "file:///tmp/test.lynj"), "text", validLynj)
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "textDocument/didSave",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", "file:///tmp/test.lynj"))
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "textDocument/didChange",
            "params", Java8.linkedMap(
                "textDocument", Java8.linkedMap("uri", "file://[invalid-uri"),
                "contentChanges", Java8.listOf(Java8.linkedMap("text", brokenLynj))
            )
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "textDocument/didOpen",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", "untitled:mem.lynj", "text", validLynj))
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "textDocument/didClose",
            "params", Java8.linkedMap("textDocument", Java8.linkedMap("uri", "file:///tmp/test.lynj"))
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "id", 3, "method", "unknown/method", "params", Collections.emptyMap()
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "unknown/notification"
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "id", 4, "method", "shutdown"
        ))));
        reqStream.write(frameLsp(LynJson.stringify(Java8.linkedMap(
            "jsonrpc", "2.0", "method", "exit"
        ))));

        ByteArrayOutputStream respStream = new ByteArrayOutputStream();
        LspServer srv = new LspServer();
        srv.run(new ByteArrayInputStream(reqStream.toByteArray()), respStream);
        ok(srv.isShutdownRequested(), "LspServer shutdown requested");
        String outStr = respStream.toString("UTF-8");
        ok(outStr.contains("\"lyn-java-lsp\""), "LSP initialize response written");
        ok(outStr.contains("\"sayHi\""), "LSP documentSymbol includes server functions");
        ok(outStr.contains("@Route(\\\"/api/hi\\\")") || outStr.contains("@Route(\"/api/hi\")"), "LSP documentSymbol includes route detail");
        ok(outStr.contains("-32601"), "LSP unknown method returns -32601 error");

        // Header with no Content-Length (empty line) -> readMessage returns null & exits loop cleanly
        ByteArrayOutputStream resp2 = new ByteArrayOutputStream();
        new LspServer().run(new ByteArrayInputStream("\r\n".getBytes(StandardCharsets.US_ASCII)), resp2);
        eq(0, resp2.size(), "LSP exits cleanly when Content-Length missing");

        // runStdio with empty System.in (via LynCli "lsp" command as well!)
        InputStream origIn = System.in;
        PrintStream origOut = System.out;
        try {
            System.setIn(new ByteArrayInputStream(new byte[0]));
            System.setOut(new PrintStream(new ByteArrayOutputStream(), true, "UTF-8"));
            ByteArrayOutputStream cliOut = new ByteArrayOutputStream();
            ByteArrayOutputStream cliErr = new ByteArrayOutputStream();
            eq(0, LynCli.run(new String[] { "lsp" }, new PrintStream(cliOut, true, "UTF-8"), new PrintStream(cliErr, true, "UTF-8")), "lynj lsp exits 0 on EOF");
        } finally {
            System.setIn(origIn);
            System.setOut(origOut);
        }
    }

    private static void testLynCli() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-cli-cov-");
        try {
            ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
            ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
            PrintStream out = new PrintStream(outBuf, true, "UTF-8");
            PrintStream err = new PrintStream(errBuf, true, "UTF-8");

            // main() with --version (exit code 0 -> does not call System.exit)
            PrintStream origOut = System.out;
            try {
                ByteArrayOutputStream mainCap = new ByteArrayOutputStream();
                System.setOut(new PrintStream(mainCap, true, "UTF-8"));
                LynCli.main(new String[] { "--version" });
                ok(mainCap.toString("UTF-8").contains("lyn-java "), "LynCli.main --version");
            } finally {
                System.setOut(origOut);
            }

            // No args, help, version, unknown command
            eq(0, LynCli.run(new String[0], out, err), "no args -> help 0");
            eq(0, LynCli.run(new String[] { "--help" }, out, err), "--help -> 0");
            eq(0, LynCli.run(new String[] { "version" }, out, err), "version -> 0");
            eq(1, LynCli.run(new String[] { "no-such-cmd" }, out, err), "unknown command -> 1");
            ok(errBuf.toString("UTF-8").contains("Unknown command"), "unknown command message");

            // Usage errors (missing args)
            eq(1, LynCli.run(new String[] { "new" }, out, err), "new missing arg -> 1");
            eq(1, LynCli.run(new String[] { "compile" }, out, err), "compile missing arg -> 1");
            eq(1, LynCli.run(new String[] { "ui:add" }, out, err), "ui:add missing arg -> 1");
            eq(1, LynCli.run(new String[] { "ui:export" }, out, err), "ui:export missing arg -> 1");
            eq(1, LynCli.run(new String[] { "ui:install" }, out, err), "ui:install missing arg -> 1");

            // Create a sample app with page + endpoint + RPC, test list (text & json) and compile (java & --js)
            Path appDir = tmp.resolve("sample");
            Files.createDirectories(appDir.resolve("ui/pages"));
            Files.createDirectories(appDir.resolve("ui/api"));
            Path pageFile = appDir.resolve("ui/pages/index.lynj");
            Java8.writeString(pageFile, String.join("\n",
                "public String ping() { return \"pong\"; }",
                "@Route(\"/api/hello\")",
                "public String hello() { return \"hi\"; }",
                "public String unused() { return \"x\"; }",
                "public LynNode Home() { var n = state(0); return (<button onClick={() -> { ping(); n = n + 1; }}>{n}</button>); }"
            ));

            outBuf.reset();
            eq(0, LynCli.run(new String[] { "list", appDir.toString() }, out, err), "list text -> 0");
            String listTxt = outBuf.toString("UTF-8");
            ok(listTxt.contains("Pages (1):") && listTxt.contains("Endpoints (1):") && listTxt.contains("RPC   ping()"), "list text output");
            ok(!listTxt.contains("RPC   hello()") && !listTxt.contains("RPC   unused()") && listTxt.contains("MESH  unused()"),
                "list: an @Route function and a function no browser code calls are not RPCs");

            outBuf.reset();
            eq(0, LynCli.run(new String[] { "list", appDir.toString(), "--json" }, out, err), "list json -> 0");
            ok(outBuf.toString("UTF-8").contains("\"hello\""), "list json includes endpoints");

            outBuf.reset();
            eq(0, LynCli.run(new String[] { "compile", pageFile.toString() }, out, err), "compile java -> 0");
            ok(outBuf.toString("UTF-8").contains("extends LynBase"), "compile java output");

            outBuf.reset();
            eq(0, LynCli.run(new String[] { "compile", pageFile.toString(), "--js" }, out, err), "compile --js -> 0");
            ok(outBuf.toString("UTF-8").contains("// Component: Home"), "compile --js output");

            // check --format=github on a broken project
            Path badDir = tmp.resolve("badapp");
            Files.createDirectories(badDir.resolve("ui/pages"));
            Java8.writeString(badDir.resolve("ui/pages/index.lynj"), "public LynNode Bad() { return (<div>unclosed); }");
            outBuf.reset();
            eq(1, LynCli.run(new String[] { "check", badDir.toString(), "--format=github" }, out, err), "check github format -> 1");
            ok(outBuf.toString("UTF-8").contains("::error file="), "github error annotation printed");

            // schedule:run
            LynSchedule.reset();
            outBuf.reset();
            eq(0, LynCli.run(new String[] { "schedule:run" }, out, err), "schedule:run -> 0");
            ok(outBuf.toString("UTF-8").contains("Ran 0 due scheduled task(s)"), "schedule:run output");

            // queue:work --once AND continuous mode interrupted cleanly
            Path qDir = tmp.resolve("q");
            LynQueue.reset();
            outBuf.reset();
            eq(0, LynCli.run(new String[] { "queue:work", "--dir", qDir.toString(), "--once" }, out, err), "queue:work --once -> 0");
            ok(outBuf.toString("UTF-8").contains("Processed 0 job(s)"), "queue:work --once output");

            Thread qThread = new Thread(() -> LynCli.run(new String[] { "queue:work", "--dir", qDir.toString() }, out, err));
            qThread.start();
            Thread.sleep(60);
            qThread.interrupt();
            qThread.join(2000);
            ok(!qThread.isAlive(), "queue:work continuous loop stopped on interrupt");
            LynQueue.reset();

            // serve --service without LYN_SERVICE_SECRET -> returns 1 cleanly (parses --port=, --host, --service, --split)
            LynEnv.unset("LYN_SERVICE_SECRET");
            errBuf.reset();
            eq(1, LynCli.run(new String[] {
                "serve", appDir.toString(), "--port=0", "--host", "127.0.0.1", "--service", "--split", "svc=http://127.0.0.1:9"
            }, out, err), "serve --service without secret -> 1");
            ok(errBuf.toString("UTF-8").contains("LYN_SERVICE_SECRET"), "serve --service missing secret message");

            // serve on ephemeral port 0 + non-loopback host + --split=... in a background thread, interrupt once ready
            final ByteArrayOutputStream srvOutBuf = new ByteArrayOutputStream();
            final ByteArrayOutputStream srvErrBuf = new ByteArrayOutputStream();
            final PrintStream srvOut = new PrintStream(srvOutBuf, true, "UTF-8");
            final PrintStream srvErr = new PrintStream(srvErrBuf, true, "UTF-8");
            Thread srvThread = new Thread(() -> LynCli.run(new String[] {
                "serve", appDir.toString(), "--port", "0", "--host=0.0.0.0", "--split=peer=http://127.0.0.1:9999"
            }, srvOut, srvErr));
            srvThread.setDaemon(true);
            srvThread.start();
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline && !srvOutBuf.toString("UTF-8").contains("Health:")) {
                Thread.sleep(25);
            }
            srvThread.interrupt();
            srvThread.join(2000);
            String srvTxt = srvOutBuf.toString("UTF-8");
            ok(srvTxt.contains("Split services:") && srvTxt.contains("Health:"), "serve printed split services & health URL");
            ok(srvErrBuf.toString("UTF-8").contains("WARNING: dev mode"), "serve printed non-loopback dev warning");
            LynService.reset();
        } finally {
            deleteTree(tmp);
        }
    }
}
