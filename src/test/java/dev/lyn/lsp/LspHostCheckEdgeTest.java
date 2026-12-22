package dev.lyn.lsp;

import dev.lyn.LspHostCheckTest;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import java.io.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Edge cases of the javac check (HostCheck) and of how the server schedules it: no JDK compiler, a timeout, a page
 * outside a project, other pages read as saved, Windows line endings, non-ASCII text, a large page, a close or a newer
 * edit dropping a check, and the mapping of javac's positions in code Lyn writes.
 */
public final class LspHostCheckEdgeTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("LspHostCheckEdgeTest PASSED (" + runAll() + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        Path app = project();
        try {
            pageOutsideProject();
            hostChecksOff(app);
            noJdkCompiler(app);
            timeout(app);
            otherPagesAsSaved(app);
            helperErrorsStayInTheirFile(app);
            windowsLineEndings(app);
            nonAscii(app);
            largePage(app);
            closeDropsThePendingCheck(app);
            newerEditDropsTheOlderCheck(app);
            locateInGeneratedCode(app);
            helpers();
        } finally {
            deleteTree(app);
        }
        return assertions;
    }

    private static final String PAGE = LspHostCheckTest.PAGE;

    private static Path project() throws IOException {
        Path root = Files.createTempDirectory("lyn-lsp-hostcheck-edge-");
        Java8.writeString(root.resolve("lyn.json"), "{\"title\": \"Host check\"}\n");
        Files.createDirectories(root.resolve("src"));
        Java8.writeString(root.resolve("src/AppStore.java"), String.join("\n",
            "package dev.lyn.compiled;",
            "",
            "import java.util.*;",
            "",
            "public final class AppStore {",
            "    public static String prefix() { return \"item\"; }",
            "    public static List<Map<String, Object>> items(String label) {",
            "        return new ArrayList<>();",
            "    }",
            "}",
            ""));
        Files.createDirectories(root.resolve("ui/pages"));
        Java8.writeString(root.resolve("ui/pages/index.lynj"), PAGE);
        return root;
    }

    private static String page(Path app) { return app.resolve("ui/pages/index.lynj").toString(); }

    private static String uri(Path app) { return Paths.get(page(app)).toUri().toString(); }

    private static String bad() { return PAGE.replace("return AppStore.items(label);", "return AppStore.items(lable);"); }

    @SuppressWarnings("unchecked")
    private static int[] start(Map<String, Object> d) {
        Map<String, Object> s = (Map<String, Object>) ((Map<String, Object>) d.get("range")).get("start");
        return new int[] { ((Number) s.get("line")).intValue() + 1, ((Number) s.get("character")).intValue() + 1 };
    }

    @SuppressWarnings("unchecked")
    private static int endChar(Map<String, Object> d) {
        Map<String, Object> e = (Map<String, Object>) ((Map<String, Object>) d.get("range")).get("end");
        return ((Number) e.get("character")).intValue() + 1;
    }

    /** A file with no lyn.json above it and no ui/ folder: javac still checks the page alone. */
    private static void pageOutsideProject() throws IOException {
        Path dir = Files.createTempDirectory("lyn-lsp-loose-");
        try {
            Path f = dir.resolve("loose.lynj");
            String text = "public LynNode Loose() {\n    String s = nosuch;\n    return (<p>{s}</p>);\n}\n";
            Java8.writeString(f, text);
            eq(null, HostCheck.projectRoot(f), "a loose file has no project");
            List<Map<String, Object>> ds = LspServer.diagnosticsFor(f.toString(), text);
            eq(1, ds.size(), "loose file: javac's error (" + ds + ")");
            eq(2, start(ds.get(0))[0], "loose file: at its line");
            ok(String.valueOf(ds.get(0).get("message")).contains("nosuch"), "loose file: names it");
            // a file under ui/ without lyn.json: the folder above ui/ is the project
            Path inUi = dir.resolve("app/ui/pages/p.lynj");
            Files.createDirectories(inUi.getParent());
            eq(dir.resolve("app"), HostCheck.projectRoot(inUi), "the folder above ui/ is the project");
            eq(null, HostCheck.projectRoot(null), "no file, no project");
        } finally {
            deleteTree(dir);
        }
        // an untitled buffer (not a file: URI): Lyn's compiler only
        LspServer s = new LspServer();
        s.handleMessage(open("untitled:Untitled-1", "public LynNode X() {\n    return (<p>{nosuch}</p>);\n}\n"));
        List<Map<String, Object>> n = s.drainNotifications();
        ok(!n.isEmpty(), "untitled buffer: diagnostics are published");
    }

    private static void hostChecksOff(Path app) {
        LspServer s = new LspServer().hostChecks(false);
        s.handleMessage(open(uri(app), bad()));
        eq(Collections.emptyList(), lastDiagnostics(s), "hostChecks(false): only Lyn's compiler runs");
    }

    /** On a JRE (no javax.tools compiler) the server logs once and reports Lyn's errors only. */
    private static void noJdkCompiler(Path app) throws Exception {
        Field javac = HostCheck.class.getDeclaredField("javac");
        Field missing = HostCheck.class.getDeclaredField("javacMissing");
        javac.setAccessible(true);
        missing.setAccessible(true);
        Object had = javac.get(null);
        PrintStream err = System.err;
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        try {
            javac.set(null, null);
            missing.set(null, true);
            System.setErr(new PrintStream(log, true, "UTF-8"));
            eq(null, HostCheck.compiler(), "no JDK compiler");
            CompiledFile cf = FileCompiler.compileSource(bad(), page(app), HostCheck.CLASS_NAME);
            eq(Collections.emptyList(), HostCheck.check(cf, bad(), app), "check without javac: nothing");
            LspServer s = new LspServer();
            s.handleMessage(open(uri(app), bad()));
            eq(Collections.emptyList(), lastDiagnostics(s), "no javac: Lyn's diagnostics only");
            s.handleMessage(open(uri(app), bad()));
            String logged = new String(log.toByteArray(), StandardCharsets.UTF_8);
            eq(1, count(logged, "no JDK compiler"), "no javac: logged once (" + logged + ")");
            // a Lyn error is still reported
            s.handleMessage(open(uri(app), PAGE.replace("</section>", "</div>")));
            eq(1, lastDiagnostics(s).size(), "no javac: Lyn's own error");
        } finally {
            System.setErr(err);
            missing.set(null, false);
            javac.set(null, had);
        }
        ok(HostCheck.compiler() != null, "the JDK compiler is back");
    }

    /** A javac run that takes too long is given up: the page shows Lyn's findings (none here) and the log says so. */
    private static void timeout(Path app) throws Exception {
        long had = LspServer.hostCheckTimeoutMs;
        PrintStream err = System.err;
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        Server srv = new Server();
        try {
            LspServer.hostCheckTimeoutMs = 1;
            System.setErr(new PrintStream(log, true, "UTF-8"));
            srv.send(open(uri(app), bad()));
            List<Map<String, Object>> d = srv.waitFor(uri(app), 1);
            eq(Collections.emptyList(), d, "timeout: nothing from javac");
            ok(new String(log.toByteArray(), StandardCharsets.UTF_8).contains("javac took over 1 ms"), "timeout: logged");
        } finally {
            LspServer.hostCheckTimeoutMs = had;
            System.setErr(err);
            srv.close();
        }
    }

    /** The project's helper classes and other pages are read from disk: an edit to them counts once it is saved. */
    private static void otherPagesAsSaved(Path app) throws IOException {
        Path extra = app.resolve("src/Extra.java");
        Path other = app.resolve("ui/pages/other.lynj");
        String uses = PAGE.replace("String label = AppStore.prefix();", "String label = Extra.label();");
        try {
            List<Map<String, Object>> ds = LspServer.diagnosticsFor(page(app), uses);
            ok(ds.size() == 1 && String.valueOf(ds.get(0).get("message")).contains("Extra"), "before Extra.java is saved: unknown (" + ds + ")");
            Java8.writeString(extra, "package dev.lyn.compiled;\n\npublic final class Extra { public static String label() { return \"x\"; } }\n");
            eq(Collections.emptyList(), LspServer.diagnosticsFor(page(app), uses), "after saving it: no error");
            // other pages: one that doesn't analyze is left out, not an error on this page; a saved change is read again
            Java8.writeString(other, "public LynNode Other( {\n");
            eq(Collections.emptyList(), LspServer.diagnosticsFor(page(app), PAGE), "a broken other page: nothing on this one");
            Java8.writeString(other, "public String otherLabel() {\n    return \"x\";\n}\n");
            other.toFile().setLastModified(System.currentTimeMillis() + 5000); // a new mtime even on a coarse clock
            eq(Collections.emptyList(), LspServer.diagnosticsFor(page(app), PAGE), "the other page fixed: nothing on this one");
            ok(HostCheck.projectFns(app, Paths.get(page(app))).containsKey("otherLabel"), "the other page's saved function is known");
            eq(Collections.emptyMap(), HostCheck.projectFns(null, null), "no project, no functions");
        } finally {
            Files.deleteIfExists(extra);
            Files.deleteIfExists(other);
        }
    }

    /** A helper class with its own error: lynj check reports it in its file, not on the page. */
    private static void helperErrorsStayInTheirFile(Path app) throws IOException {
        Path helper = app.resolve("src/Broken.java");
        Path hidden = app.resolve("src/.hidden/Skip.java");
        Path unreadable = app.resolve("src/locked");
        try {
            Java8.writeString(helper, "package dev.lyn.compiled;\n\npublic final class Broken { int x = \"no\"; }\n");
            Files.createDirectories(hidden.getParent());
            Java8.writeString(hidden, "this is not Java");
            Files.createDirectories(unreadable);
            Java8.writeString(unreadable.resolve("X.java"), "this is not Java either");
            boolean locked = unreadable.toFile().setReadable(false) && !Files.isReadable(unreadable);
            eq(Collections.emptyList(), LspServer.diagnosticsFor(page(app), PAGE), "a helper's errors are not the page's");
            if (locked) ok(true, "an unreadable folder in src/ is skipped");
        } finally {
            unreadable.toFile().setReadable(true);
            deleteTree(unreadable);
            deleteTree(hidden.getParent());
            Files.deleteIfExists(helper);
        }
    }

    private static void windowsLineEndings(Path app) {
        String crlf = PAGE.replace("\n", "\r\n");
        eq(Collections.emptyList(), LspServer.diagnosticsFor(page(app), crlf), "CRLF: a clean page stays clean");
        String bad = bad().replace("\n", "\r\n");
        List<Map<String, Object>> ds = LspServer.diagnosticsFor(page(app), bad);
        eq(1, ds.size(), "CRLF: one error (" + ds + ")");
        eq(5, start(ds.get(0))[0], "CRLF: at its line");
        eq(27, start(ds.get(0))[1], "CRLF: at its column");
        ds = LspServer.diagnosticsFor(page(app), PAGE.replace("String label = AppStore.prefix();", "String label = AppStore.prefix() +;").replace("\n", "\r\n"));
        eq(1, ds.size(), "CRLF trailing +: one error (" + ds + ")");
        eq(4, start(ds.get(0))[0], "CRLF trailing +: at its line");
    }

    /** Columns are UTF-16 code units, as LSP counts them (Java strings are UTF-16 too). */
    private static void nonAscii(Path app) {
        String text = PAGE.replace("String label = AppStore.prefix();", "String label = \"h\u00e9llo \uD83D\uDE00\" + nosuch;");
        List<Map<String, Object>> ds = LspServer.diagnosticsFor(page(app), text);
        eq(1, ds.size(), "non-ASCII: one error (" + ds + ")");
        String line = text.split("\n", -1)[3];
        eq(line.indexOf("nosuch") + 1, start(ds.get(0))[1], "non-ASCII: the column after an emoji");
        eq(line.indexOf("nosuch") + 1 + "nosuch".length(), endChar(ds.get(0)), "non-ASCII: the end column");
        // in markup
        text = PAGE.replace("<p>Made in {year}</p>", "<p>\u00c9t\u00e9 \uD83D\uDE00 {yeer}</p>");
        ds = LspServer.diagnosticsFor(page(app), text);
        eq(1, ds.size(), "non-ASCII in JSX: one error (" + ds + ")");
        line = text.split("\n", -1)[24];
        eq(25, start(ds.get(0))[0], "non-ASCII in JSX: line");
        eq(line.indexOf("yeer") + 1, start(ds.get(0))[1], "non-ASCII in JSX: column");
    }

    private static void largePage(Path app) {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 2000; i++) body.append("    int v").append(i).append(" = ").append(i).append(";\n");
        String text = PAGE.replace("    String year = \"2026\";\n", body + "    String year = yeer;\n");
        long t0 = System.nanoTime();
        List<Map<String, Object>> ds = LspServer.diagnosticsFor(page(app), text);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        eq(1, ds.size(), "large page: one error (" + ds.size() + ")");
        eq(22 + 2000, start(ds.get(0))[0], "large page: at its line");
        ok(ms < 30000, "large page: checked in " + ms + " ms");
    }

    /** didClose clears the page and drops a check that hasn't run yet. */
    private static void closeDropsThePendingCheck(Path app) throws Exception {
        Server srv = new Server();
        try {
            srv.send(change(uri(app), bad(), 2)); // debounced: 300 ms
            srv.send(Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/didClose", "params",
                Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri(app)))));
            List<Map<String, Object>> cleared = srv.waitFor(uri(app), 1);
            eq(Collections.emptyList(), cleared, "close: clears the page");
            Thread.sleep(LspServer.CHANGE_DEBOUNCE_MS * 3);
            eq(1, srv.publishes(uri(app)).size(), "close: the pending check never publishes");
        } finally {
            srv.close();
        }
    }

    /** A check whose page changed while it waited publishes nothing; the newer one does. */
    private static void newerEditDropsTheOlderCheck(Path app) throws Exception {
        Server srv = new Server();
        try {
            srv.send(open(uri(app), bad()));
            srv.send(change(uri(app), PAGE, 2));
            long until = System.currentTimeMillis() + 60000;
            while (!srv.publishes(uri(app)).contains(Collections.emptyList()) && System.currentTimeMillis() < until) Thread.sleep(20);
            Thread.sleep(LspServer.CHANGE_DEBOUNCE_MS * 3);
            List<List<Map<String, Object>>> all = srv.publishes(uri(app));
            ok(!all.isEmpty(), "the newer text is published");
            eq(Collections.emptyList(), all.get(all.size() - 1), "the last publish is for the newest (clean) text (" + all + ")");
            ok(all.size() == 1 || (all.size() == 2 && !all.get(0).isEmpty()), "the older check publishes at most once, before the newer (" + all + ")");
        } finally {
            srv.close();
        }
    }

    /** javac's positions in code Lyn writes, on hand-made line maps. */
    private static void locateInGeneratedCode(Path app) throws Exception {
        Method locate = HostCheck.class.getDeclaredMethod("locate", Diagnostic.class, CompiledFile.class, String.class,
            String[].class, String[].class, int[].class, boolean.class);
        locate.setAccessible(true);
        CompiledFile cf = FileCompiler.compileSource(PAGE, page(app), HostCheck.CLASS_NAME);
        Field rewritten = CompiledFile.class.getDeclaredField("rewritten");
        rewritten.setAccessible(true);
        boolean[] had = (boolean[]) rewritten.get(cf);
        rewritten.set(cf, new boolean[8]); // no line is code Lyn wrote for a JSX block, until the last cases
        String gen = "a\nb\nc\nd\ne\n";
        String[] genLines = gen.split("\n", -1);
        String[] src = { "x = f(1,", "", "  ", "y" };

        // generated code (map 0) after the page's line 1: a syntax error there was left open on line 1
        Object p = locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.illegal.start.of.expr", 3, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 1, 0, 0, 0, 0 }, true);
        eq("1:8: error: illegal start of expression", String.valueOf(p), "generated code: at the end of the page line before it");
        eq(null, locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.cant.resolve", 3, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 1, 0, 0, 0, 0 }, true), "generated code: other errors are not the page's");
        eq(null, locate.invoke(null, diag(Diagnostic.Kind.WARNING, "compiler.err.illegal.start.of.expr", 3, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 1, 0, 0, 0, 0 }, false), "generated code: warnings are not the page's");
        eq(null, locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.illegal.start.of.expr", 3, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 0, 0, 0, 0, 0 }, true), "generated code with no page line before it: nothing");
        eq(null, locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.illegal.start.of.expr", 9, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 1, 0, 0, 0, 0 }, true), "a line past the generated code: nothing");

        // a blank page line: an open syntax error on the page's last line above it
        p = locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.premature.eof", 2, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 1, 3, 0, 0, 0 }, true);
        eq("1:8: error: reached end of file while parsing", String.valueOf(p), "blank page line: on the line above");
        p = locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.premature.eof", 2, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 1, 9, 0, 0, 0 }, true);
        eq("4:1: error: reached end of file while parsing", String.valueOf(p), "past the page's end: on its last code line");
        eq(null, locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.cant.resolve", 2, 1, -1, -1, -1), cf, gen, genLines, src,
            new int[] { 0, 1, 3, 0, 0, 0 }, true), "blank page line: other errors are code Lyn writes");
        eq(null, locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.premature.eof", 2, 1, -1, -1, -1), cf, gen, genLines,
            new String[] { "", " " }, new int[] { 0, 2, 2, 0, 0, 0 }, true), "only blank lines above: nothing");

        // a token that isn't on the page's line: the expected column, one character
        p = locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.cant.resolve", 1, 3, 0, 1, 0), cf, "zz\n", new String[] { "zz", "" },
            new String[] { "    y" }, new int[] { 0, 1 }, true);
        eq("1:5: error: cannot find symbol", String.valueOf(p), "token not on the line: at the code's start");

        // code Lyn wrote for a JSX block: the run of page code before the error places it
        try {
            rewritten.set(cf, new boolean[] { false, true, false });
            String g = "<p>{a+BAR\n";
            String[] s2 = { "x", "  <p>{a+bar} xBAR BAR</p>" }; // the name inside another word first
            p = locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.cant.resolve", 1, 7, 6, 9, 6), cf, g, g.split("\n", -1), s2,
                new int[] { 0, 2, 0 }, true);
            eq("2:19: error: cannot find symbol", String.valueOf(p), "JSX block: the name where it is on the line, as a whole word");
            g = "<p>{a+QQQ\n";
            p = locate.invoke(null, diag(Diagnostic.Kind.ERROR, "compiler.err.cant.resolve", 1, 7, 6, 9, 6), cf, g, g.split("\n", -1), s2,
                new int[] { 0, 2, 0 }, true);
            eq("2:9: error: cannot find symbol", String.valueOf(p), "JSX block: a name not on the page, after its code");
        } finally {
            rewritten.set(cf, had);
        }
    }

    private static void helpers() {
        // the page's text ends where the generated text does: the position after its last character
        int[] at = HostCheck.alignInBlock("abc", 0, 3, new String[] { "a b c" }, 1, 1, 1);
        eq("1:5", at[0] + ":" + at[1], "alignInBlock: a match at the end");
        eq(null, HostCheck.alignInBlock("xyz", 0, 3, new String[] { "abc" }, 1, 1, 1), "alignInBlock: no match");
        ok(!HostCheck.isSyntaxError(null) && HostCheck.isSyntaxError("compiler.err.illegal.char") && !HostCheck.isSyntaxError("compiler.err.cant.resolve"),
            "isSyntaxError");
        eq("1:2: warning: w", new HostCheck.Problem(1, 2, 3, false, "w").toString(), "Problem.toString");
    }

    // --- a server over a stream ---------------------------------------------------------------------------------

    private static final class Server {
        final PipedOutputStream toServer = new PipedOutputStream();
        final ByteArrayOutputStream fromServer = new ByteArrayOutputStream();
        final Thread thread;

        Server() throws IOException {
            PipedInputStream in = new PipedInputStream(toServer, 1 << 20);
            LspServer srv = new LspServer();
            thread = new Thread(() -> {
                try { srv.run(in, fromServer); } catch (IOException ignored) {}
            });
            thread.setDaemon(true);
            thread.start();
            send(Java8.linkedMap("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Collections.emptyMap()));
        }

        void send(Map<String, Object> msg) throws IOException {
            byte[] body = LynJson.stringify(msg).getBytes(StandardCharsets.UTF_8);
            toServer.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            toServer.write(body);
            toServer.flush();
        }

        @SuppressWarnings("unchecked")
        List<List<Map<String, Object>>> publishes(String uri) {
            byte[] all = fromServer.toByteArray();
            List<List<Map<String, Object>>> found = new ArrayList<>();
            int i = 0;
            String s = new String(all, StandardCharsets.ISO_8859_1);
            while ((i = s.indexOf("Content-Length: ", i)) >= 0) {
                int hdrEnd = s.indexOf("\r\n\r\n", i);
                if (hdrEnd < 0) break;
                int len = Integer.parseInt(s.substring(i + 16, s.indexOf("\r\n", i)).trim());
                if (hdrEnd + 4 + len > all.length) break;
                Map<String, Object> m = (Map<String, Object>) LynJson.parse(new String(all, hdrEnd + 4, len, StandardCharsets.UTF_8));
                if ("textDocument/publishDiagnostics".equals(m.get("method"))) {
                    Map<String, Object> p = (Map<String, Object>) m.get("params");
                    if (uri.equals(p.get("uri"))) found.add((List<Map<String, Object>>) p.get("diagnostics"));
                }
                i = hdrEnd + 4 + len;
            }
            return found;
        }

        List<Map<String, Object>> waitFor(String uri, int nth) throws InterruptedException {
            long until = System.currentTimeMillis() + 60000;
            while (System.currentTimeMillis() < until) {
                List<List<Map<String, Object>>> got = publishes(uri);
                if (got.size() >= nth) return got.get(nth - 1);
                Thread.sleep(20);
            }
            throw new AssertionError("LspHostCheckEdgeTest: no publishDiagnostics #" + nth + " for " + uri);
        }

        void close() throws Exception {
            send(Java8.linkedMap("jsonrpc", "2.0", "id", 2, "method", "shutdown"));
            send(Java8.linkedMap("jsonrpc", "2.0", "method", "exit"));
            thread.join(10000);
            toServer.close();
            ok(!thread.isAlive(), "server: exits");
        }
    }

    private static Map<String, Object> open(String uri, String text) {
        return Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/didOpen", "params",
            Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri, "languageId", "lynj", "version", 1, "text", text)));
    }

    private static Map<String, Object> change(String uri, String text, int version) {
        return Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/didChange", "params",
            Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri, "version", version),
                "contentChanges", Java8.listOf(Java8.linkedMap("text", text))));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> lastDiagnostics(LspServer s) {
        List<Map<String, Object>> n = s.drainNotifications();
        return (List<Map<String, Object>>) ((Map<String, Object>) n.get(n.size() - 1).get("params")).get("diagnostics");
    }

    private static Diagnostic<JavaFileObject> diag(Diagnostic.Kind kind, String code, long line, long col, long pos, long end, long start) {
        return new Diagnostic<JavaFileObject>() {
            public Kind getKind() { return kind; }
            public JavaFileObject getSource() { return null; }
            public long getPosition() { return pos; }
            public long getStartPosition() { return start; }
            public long getEndPosition() { return end; }
            public long getLineNumber() { return line; }
            public long getColumnNumber() { return col; }
            public String getCode() { return code; }
            public String getMessage(Locale locale) {
                if (code.contains("premature.eof")) return "reached end of file while parsing";
                if (code.contains("illegal.start")) return "illegal start of expression";
                return "cannot find symbol";
            }
        };
    }

    private static int count(String s, String sub) {
        int n = 0;
        for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + 1)) n++;
        return n;
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) return;
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) Files.deleteIfExists(p);
        } catch (IOException ignored) {}
    }

    static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("LspHostCheckEdgeTest assertion failed: " + msg);
    }

    static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("LspHostCheckEdgeTest: " + msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }
}
