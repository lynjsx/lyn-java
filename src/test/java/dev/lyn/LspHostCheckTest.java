package dev.lyn;

import dev.lyn.json.LynJson;
import dev.lyn.lsp.LspServer;
import dev.lyn.util.Java8;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * lynj lsp reports what javac says about a page's Java: names that are never declared, syntax and type errors, at
 * their .lynj line, and nothing for pages that build.
 */
public final class LspHostCheckTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("LspHostCheckTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        Path app = project();
        try {
            undefinedName(app);
            trailingPlus(app);
            cleanPage(app);
            jsxAndGeneratedCode(app);
            serverPublishesJavacErrors(app);
            examplesAndFixturesStayClean();
            standardLayout();
        } finally {
            deleteTree(app);
        }
        return assertions;
    }

    public static final String PAGE = String.join("\n",
        "package app.ui.pages;",                                        // 1
        "",                                                             // 2
        "public List<Map<String, Object>> listItems() {",               // 3
        "    String label = AppStore.prefix();",                        // 4
        "    return AppStore.items(label);",                            // 5
        "}",                                                            // 6
        "",                                                             // 7
        "public LynNode Items() {",                                     // 8
        "    List<Map<String, Object>> items = state(listItems());",    // 9
        "    String title = state(\"\");",                              // 10
        "    int total = size(items);",                                 // 11
        "    return (",                                                 // 12
        "        <section>",                                            // 13
        "            <h1>Items ({total})</h1>",                         // 14
        "            <input value={title} onInput={e -> { title = e.target.value; }} />",
        "            <ul>{map(items, it -> (<li>{get(it, \"name\")}</li>))}</ul>",
        "        </section>",                                           // 17
        "    );",                                                       // 18
        "}",                                                            // 19
        "",                                                             // 20
        "public LynNode Footer() {",                                    // 21
        "    String year = \"2026\";",                                  // 22
        "    return (",                                                 // 23
        "        <footer>",                                             // 24
        "            <p>Made in {year}</p>",                            // 25
        "        </footer>",                                            // 26
        "    );",                                                       // 27
        "}",                                                            // 28
        "");

    private static Path project() throws IOException {
        Path root = Files.createTempDirectory("lyn-lsp-hostcheck-");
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
            "        List<Map<String, Object>> out = new ArrayList<>();",
            "        Map<String, Object> m = new LinkedHashMap<>();",
            "        m.put(\"name\", label + \" 1\");",
            "        out.add(m);",
            "        return out;",
            "    }",
            "}",
            ""));
        Files.createDirectories(root.resolve("ui/pages"));
        Java8.writeString(root.resolve("ui/pages/index.lynj"), PAGE);
        return root;
    }

    private static String page(Path app) { return app.resolve("ui/pages/index.lynj").toString(); }

    private static List<Map<String, Object>> diags(Path app, String text) {
        return LspServer.diagnosticsFor(page(app), text);
    }

    @SuppressWarnings("unchecked")
    private static int line(Map<String, Object> d) {
        return ((Number) ((Map<String, Object>) ((Map<String, Object>) d.get("range")).get("start")).get("line")).intValue() + 1;
    }

    @SuppressWarnings("unchecked")
    private static int col(Map<String, Object> d) {
        return ((Number) ((Map<String, Object>) ((Map<String, Object>) d.get("range")).get("start")).get("character")).intValue() + 1;
    }

    private static Map<String, Object> only(List<Map<String, Object>> ds, String what) {
        eq(1, ds.size(), what + ": one diagnostic (" + ds + ")");
        Map<String, Object> d = ds.get(0);
        eq(1, ((Number) d.get("severity")).intValue(), what + ": an error");
        return d;
    }

    private static void undefinedName(Path app) {
        // (a) a local used under a name that is never declared, in a server function
        Map<String, Object> d = only(diags(app, PAGE.replace("return AppStore.items(label);", "return AppStore.items(lable);")),
            "undefined name");
        eq(5, line(d), "undefined name: at its .lynj line");
        eq(27, col(d), "undefined name: at its column");
        ok(String.valueOf(d.get("message")).contains("cannot find symbol") && String.valueOf(d.get("message")).contains("lable"),
            "undefined name: javac's wording, with the name (" + d.get("message") + ")");
        ok(!String.valueOf(d.get("message")).contains("LynPage"), "undefined name: the generated class is not named");
        eq("javac", d.get("source"), "undefined name: from javac");

        // ... and in a component's own Java code
        d = only(diags(app, PAGE.replace("int total = size(items);", "int total = size(itemz);")), "undefined name in a component");
        eq(11, line(d), "undefined name in a component: at its line");
        eq(22, col(d), "undefined name in a component: at its column");
    }

    private static void trailingPlus(Path app) {
        // (b) an extra trailing + before the semicolon
        Map<String, Object> d = only(diags(app, PAGE.replace("String label = AppStore.prefix();", "String label = AppStore.prefix() +;")),
            "trailing +");
        eq(4, line(d), "trailing +: at its .lynj line");
        eq("illegal start of expression", d.get("message"), "trailing +: javac's wording");

        // a trailing + at the end of a function's last line: javac stops at the closing brace, as on plain Java
        // (the brace Lyn writes is mapped to the page's own brace, not to the blank line after it)
        d = only(diags(app, PAGE.replace("return AppStore.items(label);", "return AppStore.items(label) +")), "trailing + at the end");
        eq(6, line(d), "trailing + at the end of a function: at the function's closing brace");
        eq(1, col(d), "trailing + at the end of a function: at the brace");

        // a type error
        d = only(diags(app, PAGE.replace("int total = size(items);", "int total = \"many\";")), "type error");
        eq(11, line(d), "type error: at its line");
        ok(String.valueOf(d.get("message")).contains("incompatible types"), "type error: javac's wording");
    }

    private static void cleanPage(Path app) {
        // (c) a page that builds: nothing, with the project's helper class in src/ visible to it
        eq(0, diags(app, PAGE).size(), "clean page: no diagnostics");
        eq(0, LspServer.diagnosticsFor(app.resolve("ui/pages/other.lynj").toString(), "public LynNode Other() { return (<p>{AppStore.prefix()}</p>); }").size(),
            "clean page that uses a helper class: no diagnostics");
    }

    private static void jsxAndGeneratedCode(Path app) {
        // A server-rendered JSX expression: the generated block maps to the line its return starts on
        Map<String, Object> d = only(diags(app, PAGE.replace("<p>Made in {year}</p>", "<p>Made in {yeer}</p>")), "undefined name in JSX");
        eq(25, line(d), "undefined name in JSX: at its own line, not the return's");
        eq(25, col(d), "undefined name in JSX: at its column");

        d = only(diags(app, PAGE.replace("<p>Made in {year}</p>", "<p>Made in {year +}</p>")), "trailing + in JSX");
        eq(25, line(d), "trailing + in JSX: at its own line");
        eq(31, col(d), "trailing + in JSX: at the closing brace");

        // Lyn's own error still comes first, and alone
        List<Map<String, Object>> ds = diags(app, PAGE.replace("</section>", "</div>"));
        eq(1, ds.size(), "Lyn compile error: one diagnostic");
        eq("lyn-java", ds.get(0).get("source"), "Lyn compile error: from Lyn's compiler");
    }

    /** The real server over a stream: javac runs off the request path and publishes when it is done. */
    @SuppressWarnings("unchecked")
    private static void serverPublishesJavacErrors(Path app) throws Exception {
        String uri = Paths.get(page(app)).toUri().toString();
        PipedOutputStream toServer = new PipedOutputStream();
        PipedInputStream serverIn = new PipedInputStream(toServer, 1 << 20);
        ByteArrayOutputStream fromServer = new ByteArrayOutputStream();
        LspServer srv = new LspServer();
        Thread t = new Thread(() -> {
            try { srv.run(serverIn, fromServer); } catch (IOException ignored) {}
        });
        t.setDaemon(true);
        t.start();
        try {
            send(toServer, Java8.linkedMap("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Collections.emptyMap()));
            send(toServer, Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/didOpen", "params",
                Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri, "languageId", "lynj", "version", 1,
                    "text", PAGE.replace("String label = AppStore.prefix();", "String label = AppStore.prefix() +;")))));
            List<Map<String, Object>> first = waitForDiagnostics(fromServer, uri, 1);
            eq(1, first.size(), "server: didOpen publishes javac's error");
            eq(4, line(first.get(0)), "server: at its line");

            // Several quick edits: only the last text's result is published once typing pauses
            for (int v = 2; v <= 4; v++) {
                String text = v < 4 ? PAGE.replace("total = size(items)", "total = size(itemz" + v + ")") : PAGE;
                send(toServer, Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/didChange", "params",
                    Java8.linkedMap("textDocument", Java8.linkedMap("uri", uri, "version", v),
                        "contentChanges", Java8.listOf(Java8.linkedMap("text", text)))));
            }
            List<Map<String, Object>> second = waitForDiagnostics(fromServer, uri, 2);
            eq(0, second.size(), "server: the fixed text clears the error");
            Thread.sleep(1000); // well past the server's 300 ms pause after an edit
            eq(2, publishes(fromServer, uri).size(), "server: quick edits publish once, for the last text");

            send(toServer, Java8.linkedMap("jsonrpc", "2.0", "id", 2, "method", "shutdown"));
            send(toServer, Java8.linkedMap("jsonrpc", "2.0", "method", "exit"));
            t.join(10000);
            ok(!t.isAlive(), "server: exits");
        } finally {
            toServer.close();
        }
    }

    private static void examplesAndFixturesStayClean() throws IOException {
        List<Path> files = new ArrayList<>();
        for (String dir : new String[] { "examples", "test/fixtures" }) {
            try (Stream<Path> s = Files.walk(Paths.get(dir))) {
                files.addAll(s.filter(p -> p.toString().endsWith(".lynj")).map(p -> p.toAbsolutePath().normalize()).sorted().collect(Collectors.toList()));
            }
        }
        ok(files.size() >= 20, "examples and fixtures found (" + files.size() + ")");
        for (Path f : files) {
            List<Map<String, Object>> ds = LspServer.diagnosticsFor(f.toString(), Java8.readString(f));
            eq(Collections.emptyList(), ds, "no diagnostics for " + f);
        }
    }

    /** The project format's folders: the server code is in app/, and lyn.json says where pages and components are. */
    private static void standardLayout() throws IOException {
        Path root = Files.createTempDirectory("lyn-lsp-layout-");
        try {
            for (String dir : new String[] { "app", "web/pages", "shared/components", "database/migrations" }) Files.createDirectories(root.resolve(dir));
            Java8.writeString(root.resolve("lyn.json"), "{\"name\": \"Shop\", \"sources\": {\"web\": \"\"}, \"components\": \"shared/components\"}\n");
            Java8.writeString(root.resolve("app/Shop.java"), "package dev.lyn.compiled;\npublic final class Shop { public static String greeting() { return \"hi\"; } }\n");
            Java8.writeString(root.resolve("shared/components/Price.lynj"), "public String price(int cents) { return \"$\" + cents; }\npublic LynNode Price(int cents) { return (<b>{price(cents)}</b>); }\n");
            String page = "public LynNode Home() {\n    String shown = state(\"\");\n    return (<p>{Shop.greeting()} {shown} <button onClick={() -> { shown = price(5); }}>x</button></p>);\n}\n";
            String path = root.resolve("web/pages/index.lynj").toString();
            Java8.writeString(root.resolve("web/pages/index.lynj"), page);
            ok(new LynProject(LynConfig.load(root)).checkAll().ok(), "the project builds");
            eq(Collections.emptyList(), LspServer.diagnosticsFor(path, page), "the editor finds app/, and the functions of the components folder");
            Map<String, Object> d = only(LspServer.diagnosticsFor(path, page.replace("greeting()", "greting()")), "a misspelled method of app/");
            eq(3, line(d), "at its line");
            // A lyn.json that stops the build is what the page says too
            Java8.writeString(root.resolve("lyn.json"), "{\"sources\": ");
            d = only(LspServer.diagnosticsFor(path, page), "a broken lyn.json");
            ok(String.valueOf(d.get("message")).contains("lyn.json can't be read"), "which file is broken: " + d.get("message"));
        } finally {
            deleteTree(root);
        }
    }

    private static void send(OutputStream out, Map<String, Object> msg) throws IOException {
        byte[] body = LynJson.stringify(msg).getBytes(StandardCharsets.UTF_8);
        out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    @SuppressWarnings("unchecked")
    private static List<List<Map<String, Object>>> publishes(ByteArrayOutputStream out, String uri) {
        String all = new String(out.toByteArray(), StandardCharsets.UTF_8);
        List<List<Map<String, Object>>> found = new ArrayList<>();
        int i = 0;
        while ((i = all.indexOf("Content-Length: ", i)) >= 0) {
            int hdrEnd = all.indexOf("\r\n\r\n", i);
            if (hdrEnd < 0) break;
            int len = Integer.parseInt(all.substring(i + 16, all.indexOf("\r\n", i)).trim());
            byte[] rest = all.substring(hdrEnd + 4).getBytes(StandardCharsets.UTF_8);
            if (rest.length < len) break;
            String body = new String(rest, 0, len, StandardCharsets.UTF_8);
            Map<String, Object> m = (Map<String, Object>) LynJson.parse(body);
            if ("textDocument/publishDiagnostics".equals(m.get("method"))) {
                Map<String, Object> p = (Map<String, Object>) m.get("params");
                if (uri.equals(p.get("uri"))) found.add((List<Map<String, Object>>) p.get("diagnostics"));
            }
            i = hdrEnd + 4 + body.length();
        }
        return found;
    }

    private static List<Map<String, Object>> waitForDiagnostics(ByteArrayOutputStream out, String uri, int nth) throws InterruptedException {
        long until = System.currentTimeMillis() + 60000;
        while (System.currentTimeMillis() < until) {
            List<List<Map<String, Object>>> got = publishes(out, uri);
            if (got.size() >= nth) return got.get(nth - 1);
            Thread.sleep(50);
        }
        throw new AssertionError("LspHostCheckTest: no publishDiagnostics #" + nth + " for " + uri);
    }

    private static void deleteTree(Path root) {
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) Files.deleteIfExists(p);
        } catch (IOException ignored) {}
    }

    static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("LspHostCheckTest assertion failed: " + msg);
    }

    static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("LspHostCheckTest: " + msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }
}
