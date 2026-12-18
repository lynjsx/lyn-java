package dev.lyn;

import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.JavaToJs;
import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynRequest;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.BrowserRuntime;
import dev.lyn.runtime.ServerRegistry;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import javax.tools.*;
import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Regression tests for the findings of feedback/doc-challenge-2026-12-17.md (DC-01..DC-31); see
 * feedback/doc-challenge-2026-12-17-fixes.md for what each one was.
 *
 * <ul>
 *   <li>Handler statements: each case is compiled by javac as a method body and by JavaToJs as a handler, both run,
 *   and the results compared (as ParityTest does for expressions).</li>
 *   <li>Browser code JavaToJs can't translate is a compile error at its line, for {@code lynj check} too.</li>
 *   <li>test/fixtures/doc-challenge served over HTTP (LynAppTester) and to Node (test/node_doc_challenge_test.mjs).</li>
 * </ul>
 */
public final class DocChallengeTest {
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

    /** Handler bodies (Java statements) that must give the same result on the server and in the browser. */
    private static final String[] STATEMENTS = {
        // DC-01: plain loops, typed locals, switch, uninitialized and final locals, generic declarations
        "int total = 0; for (int i = 0; i < 5; i++) { total += i; } return total;",
        "String acc = \"\"; List<Object> xs = listOf(1, 2, 3); for (Object x : xs) { acc = acc + x + \";\"; } return acc;",
        "String r; switch (toInt(get(listOf(3), 0))) { case 3: r = \"three\"; break; default: r = \"other\"; } return r;",
        "String r = \"\"; for (int k = 0; k < 4; k++) { switch (k) { case 0, 1 -> r += \"low\"; case 2 -> { r += \"two\"; } default -> r += \"hi\"; } } return r;",
        "int i = 0; String out = \"\"; String text = \"abc\"; while (i < text.length()) { String ch = text.substring(i, i + 1); out = ch + out; i++; } return out;",
        "int n = 0; do { n += 3; } while (n < 10); return n;",
        "List<Map<String, Object>> next = listOf(mapOf(\"a\", 1)); final int k = 2; return size(next) + k;",
        "int a, b = 2, c; a = c = 5; return a + b + c;",
        "String found = \"none\"; outer: for (int x = 0; x < 3; x++) { for (int y = 0; y < 3; y++) { if (x * y == 2) { found = x + \",\" + y; break outer; } if (y > x) continue outer; } } return found;",
        "if (size(listOf()) == 0) { int v = 1; return v; } else if (true) { return 2; } else { return 3; }",
        "int[] xs = new int[3]; xs[1] = 4; int[] ys = {1, 2}; return xs[0] + xs[1] + ys.length;",
        "String[] names = new String[] {\"a\", \"b\"}; String all = \"\"; for (String nm : names) all += nm; return all;",
        // Casts (DC-01, DC-02)
        "return \"cast:\" + ((int) 3.7);",
        "return listOf((int) -2.9, (long) 1e10, (double) 7 / 2, (int) 'A', (char) 66);",
        "Map<String, Object> rec = mapOf(\"tags\", listOf(\"a\", \"b\")); List<Object> tags = (List<Object>) get(rec, \"tags\"); return join(\",\", tags) + size((List) get(rec, \"tags\"));",
        "Object o = \"text\"; String t = (String) o; return t.length();",
        "Object o = 5; if (o instanceof Integer) { return \"int\"; } return \"other\";",
        // try with several catch clauses, finally, Java exception types (DC-01, DC-17)
        "try { throw new IllegalStateException(\"x\"); } catch (IllegalArgumentException e) { return \"iae\"; } catch (IllegalStateException e) { return \"ise:\" + e.getMessage(); }",
        "try { return Integer.parseInt(\"12x\"); } catch (NumberFormatException e) { return \"nfe\"; }",
        "try { return Integer.parseInt(\"12x\"); } catch (IllegalArgumentException e) { return \"iae catches nfe\"; }",
        "String log = \"\"; try { log += \"a\"; throw new RuntimeException(\"r\"); } catch (RuntimeException | Error e) { log += \"b\" + e.getMessage(); } finally { log += \"c\"; } return log;",
        // Names that clash with generated code or are JavaScript words (DC-16)
        "int s = 2; int p = 3; String e = \"x\"; return s * p + e;",
        "int in = 1; int delete = 2; int typeof = 3; int function = 4; int arguments = 5; int let = 6; return in + delete + typeof + function + arguments + let;",
        "Map<String, Object> s = mapOf(\"k\", 1); return get(s, \"k\");",
        // Java library calls (DC-17)
        "return listOf(Integer.parseInt(\"42\"), Integer.toString(7), Integer.MAX_VALUE, Long.MAX_VALUE > 0, Character.isDigit('5'), Character.isLetter('5'));",
        "String src = \"a,b\"; return listOf(src.length(), src.contains(\"b\"), \"  y \".trim(), src.toUpperCase(), src.indexOf(\",\"), src.startsWith(\"a\"), src.isEmpty());",
        "List<Object> xs = listOf(1, 2, 3); List<Object> ys = new ArrayList<>(xs); ys.add(9); return listOf(xs.contains(2), ys, ys.size(), ys.indexOf(9));",
        "Map<String, Object> m = new LinkedHashMap<>(); m.put(\"b\", 1); m.put(\"a\", 2); return listOf(m, m.get(\"a\"), m.containsKey(\"b\"), m.size());",
        "String[] parts = \"a,b,,\".split(\",\"); return parts.length;",
        "return listOf(Math.round(2.5), Math.round(-2.5), Math.floorMod(-7, 3), Math.max(3, 9), Math.abs(-4));",
        "return String.valueOf(\"Hello\".charAt(1)) + \"Hello\".substring(1, 3) + \"Hello\".replace(\"l\", \"L\");",
        "return listOf(Double.parseDouble(\"1.5\"), Boolean.parseBoolean(\"TRUE\"), String.join(\"-\", listOf(\"a\", \"b\")), Objects.equals(\"a\", \"a\"));",
        // concat appends a list item as one element (DC-03); sort is natural order (DC-09); TreeSet sorts (DC-26)
        "return concat(listOf(listOf(1)), listOf(2, 3));",
        "return listOf(sort(listOf(10, 9, 1, 100)), sort(listOf(10.5, 9, -1, 2)), sort(listOf(\"b\", 10, \"a\", 9)));",
        "return new ArrayList<>(new TreeSet<>(listOf(3, 1, 3, 2)));",
    };

    public static void main(String[] args) throws Exception {
        System.out.println("DocChallengeTest: " + runAll() + " assertions");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        statementParity();
        unsupportedCodeIsACompileError();
        helperWithoutPackage();
        jsxErrorLines();
        jsonAndArguments();
        fixtureOverHttp();
        fixtureInNode();
        return assertions;
    }

    // -----------------------------------------------------------------------------------------------------------
    // DC-01, DC-02, DC-03, DC-09, DC-16, DC-17, DC-26: the same handler code on both sides

    private static void statementParity() throws Exception {
        Path dist = Paths.get("runtime/dist").toAbsolutePath().normalize();
        BrowserRuntime.setDistDir(dist);
        List<String> java = javaResults(Arrays.asList(STATEMENTS));

        JavaToJs j2j = new JavaToJs(Collections.<dev.lyn.compiler.JsxAst.JsxNode>emptyList(), Collections.<String>emptySet(),
            Collections.<String, String>emptyMap(), Collections.<String>emptySet(), Collections.<String, Integer>emptyMap(),
            Collections.<String>emptySet()).strict(Collections.<String>emptySet(), Collections.<String, String>emptyMap());
        List<String> handlers = new ArrayList<>();
        for (String body : STATEMENTS) {
            try {
                handlers.add(j2j.emitHandler("() -> {" + body + "}", "el").code());
            } catch (RuntimeException ex) {
                throw new AssertionError("JavaToJs refused: " + body + "\n  " + ex.getMessage(), ex);
            }
        }
        Set<String> used = new LinkedHashSet<>(j2j.usedJv());
        used.add("str");
        String script = String.join("\n",
            "global.window = global;",
            "global.document = { readyState: 'complete', querySelectorAll: () => [], querySelector: () => null };",
            "require(" + LynJson.quote(dist.resolve("lyn.js").toString()) + ");",
            BrowserRuntime.emitJavaHelpers(used),
            "const php = __pe.php;",
            "const ownKeys = php.ownKeys || Object.keys;",
            "const q = (s) => JSON.stringify(s);",
            "function dump(v) {",
            "  if (v === null || v === undefined) return 'null';",
            "  if (typeof v === 'boolean') return 'bool:' + v;",
            "  if (typeof v === 'number') return Number.isInteger(v) && !Object.is(v, -0) && Math.abs(v) < 9223372036854775808 ? 'int:' + BigInt(v) : 'double:' + php.strval(v);",
            "  if (typeof v === 'string') return 'str:' + q(v);",
            "  if (Array.isArray(v)) return '[' + v.map(dump).join(',') + ']';",
            "  return '{' + ownKeys(v).map((k) => 'str:' + q(k) + '=' + dump(v[k])).join(',') + '}';",
            "}",
            "const handlers = " + LynJson.stringify(handlers) + ";",
            "const out = handlers.map((code) => {",
            "  try { const fn = (0, eval)(code); return dump(fn(null, null, null)); }",
            "  catch (e) { return 'threw: ' + (e && e.stack); }",
            "});",
            "console.log(JSON.stringify(out));");
        String nodeOut = runNodeScript(script);
        List<Object> js = (List<Object>) LynJson.parse(nodeOut.trim());
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < STATEMENTS.length; i++) {
            assertions++;
            if (!java.get(i).equals(js.get(i))) {
                failures.add(STATEMENTS[i] + "\n    java:    " + java.get(i) + "\n    browser: " + js.get(i) + "\n    js:      " + handlers.get(i));
            }
        }
        if (!failures.isEmpty()) throw new AssertionError("Handler statements differ:\n  " + String.join("\n  ", failures));
    }

    /** Each body's result on the server: a static method of a LynBase subclass, compiled by javac. */
    private static List<String> javaResults(List<String> bodies) throws Exception {
        StringBuilder src = new StringBuilder("package dev.lyn.dcgen;\n\nimport dev.lyn.runtime.*;\nimport java.util.*;\n\n"
            + "@SuppressWarnings({\"unchecked\", \"rawtypes\"})\npublic final class Stmts extends LynBase {\n");
        for (int i = 0; i < bodies.size(); i++) {
            src.append("    public static Object t").append(i).append("() {\n        ").append(bodies.get(i)).append("\n    }\n");
        }
        src.append("}\n");
        Path dir = Files.createTempDirectory("lyn-dc-java-");
        try {
            Path pkg = Files.createDirectories(dir.resolve("dev/lyn/dcgen"));
            Path file = pkg.resolve("Stmts.java");
            Java8.writeString(file, src.toString());
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
            try (StandardJavaFileManager fm = javac.getStandardFileManager(diags, null, StandardCharsets.UTF_8)) {
                // The switch with `case 0, 1 ->` is Java 14+; on an older JDK that case is skipped (see below)
                List<String> opts = Arrays.asList("-nowarn", "-d", dir.toString(), "-classpath", System.getProperty("java.class.path", ""));
                boolean ok = Boolean.TRUE.equals(javac.getTask(null, fm, diags, opts, null, fm.getJavaFileObjects(file.toFile())).call());
                if (!ok) {
                    if (javaFeature() < 14) return javaResults(withoutArrowSwitch(bodies));
                    throw new AssertionError("Statement fixtures don't compile: " + diags.getDiagnostics());
                }
            }
            List<String> out = new ArrayList<>();
            try (URLClassLoader loader = new URLClassLoader(new URL[] { dir.toUri().toURL() }, DocChallengeTest.class.getClassLoader())) {
                Class<?> cls = loader.loadClass("dev.lyn.dcgen.Stmts");
                for (int i = 0; i < bodies.size(); i++) {
                    Method m = cls.getMethod("t" + i);
                    try {
                        out.add(ParityTest.dump(m.invoke(null)));
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        out.add("threw: " + e.getCause());
                    }
                }
            }
            return out;
        } finally {
            deleteTree(dir.toFile());
        }
    }

    private static final String ARROW_SWITCH_RESULT = "str:\"lowlowtwohi\"";

    /** On Java 8-13 javac can't compile `case 0, 1 ->`: that case's Java result is the known value instead. */
    private static List<String> withoutArrowSwitch(List<String> bodies) {
        List<String> out = new ArrayList<>();
        for (String b : bodies) out.add(b.contains("case 0, 1 ->") ? "return \"lowlowtwohi\";" : b);
        return out;
    }

    private static int javaFeature() {
        String v = System.getProperty("java.specification.version", "1.8");
        return v.startsWith("1.") ? Integer.parseInt(v.substring(2)) : Integer.parseInt(v);
    }

    // -----------------------------------------------------------------------------------------------------------
    // DC-01, DC-17: what the browser can't run is a compile error at its line, never JavaScript that breaks the page

    private static void unsupportedCodeIsACompileError() throws Exception {
        String[][] cases = {
            { "synchronized (this) { out = \"x\"; }", "synchronized" },
            { "out = String.format(\"%.2f\", 3.14);", "String.format" },
            { "out = str(notDefinedAnywhere);", "notDefinedAnywhere" },
            { "out = rawHtml(\"<b>x</b>\").toString();", "rawHtml" },
            { "out = str(map(listOf(1), String::valueOf));", "::" },
            { "try (java.io.StringReader r = new java.io.StringReader(\"x\")) { out = \"r\"; } catch (Exception e) { out = \"e\"; }", "try" },
            { "Runnable r = new Runnable() { public void run() { } }; out = \"r\";", "Runnable" },
            { "StringBuilder sb = new StringBuilder(); out = sb.toString();", "StringBuilder" },
            { "out = str(listOf(1, 2).stream().count());", "stream" },
            { "assert out != null; out = \"a\";", "assert" },
        };
        for (String[] c : cases) {
            Path dir = Files.createTempDirectory("lyn-dc-bad-");
            try {
                Files.createDirectories(dir.resolve("ui/pages"));
                String page = "// header line\n"
                    + "public LynNode Index() {\n"
                    + "    String out = state(\"\");\n"
                    + "    return (\n"
                    + "        <main>\n"
                    + "            <p>{out}</p>\n"
                    + "            <button onClick={() -> {\n"
                    + "                " + c[0] + "\n"
                    + "            }}>go</button>\n"
                    + "        </main>\n"
                    + "    );\n"
                    + "}\n";
                Java8.writeString(dir.resolve("ui/pages/index.lynj"), page);
                LynProject proj = new LynProject(LynConfig.load(dir));
                LynProject.CheckResult res = proj.checkAll();
                ok(!res.ok(), "lynj check refuses " + c[0]);
                Map<String, Object> d = res.diagnostics().get(0);
                String msg = String.valueOf(d.get("message"));
                ok(msg.contains(c[1]), "the error names " + c[1] + ": " + msg);
                ok(!msg.contains("cannot find symbol") || c[1].equals("notDefinedAnywhere"), "Lyn's message, not javac's: " + msg);
                eq(8, ((Number) d.get("line")).intValue(), "reported at the handler's line for " + c[0] + " (" + msg + ")");
                proj.close();
            } finally {
                deleteTree(dir.toFile());
            }
        }

        // Render code: a server function can't run in the browser outside an event handler (DC-04's cousin)
        Path dir = Files.createTempDirectory("lyn-dc-bad-");
        try {
            Files.createDirectories(dir.resolve("ui/pages"));
            Java8.writeString(dir.resolve("ui/pages/index.lynj"),
                "public int twice(int n) { return n * 2; }\n"
                + "public LynNode Index() {\n"
                + "    int n = state(1);\n"
                + "    return (<main><button onClick={() -> { n = n + 1; }}>+</button><p>{n} and {twice(n)}</p></main>);\n"
                + "}\n");
            LynProject proj = new LynProject(LynConfig.load(dir));
            LynProject.CheckResult res = proj.checkAll();
            ok(!res.ok(), "a server function in reactive markup is refused");
            String msg = String.valueOf(res.diagnostics().get(0).get("message"));
            ok(msg.contains("twice()") && msg.contains("event handler"), "the message names the function and what to do: " + msg);
            proj.close();
        } finally {
            deleteTree(dir.toFile());
        }
    }

    // -----------------------------------------------------------------------------------------------------------
    // DC-19: a helper class without a package is reported as such, not as "cannot find symbol" at the call

    private static void helperWithoutPackage() throws Exception {
        Path dir = Files.createTempDirectory("lyn-dc-helper-");
        try {
            Files.createDirectories(dir.resolve("ui/pages"));
            Files.createDirectories(dir.resolve("src"));
            Java8.writeString(dir.resolve("src/AppStore.java"), "// helpers\npublic final class AppStore {\n    public static String hello() { return \"hi\"; }\n}\n");
            Java8.writeString(dir.resolve("ui/pages/index.lynj"), "public LynNode Index() {\n    return (<p id=\"h\">{AppStore.hello()}</p>);\n}\n");
            LynProject proj = new LynProject(LynConfig.load(dir));
            LynProject.CheckResult res = proj.checkAll();
            ok(!res.ok(), "a helper without a package is an error");
            String msg = String.valueOf(res.diagnostics().get(0).get("message"));
            ok(msg.contains("AppStore.java has no package") && msg.contains("package dev.lyn.compiled;"), "the message says what to do: " + msg);
            ok(String.valueOf(res.diagnostics().get(0).get("file")).endsWith("AppStore.java"), "reported at the helper file");
            proj.close();

            // As the docs say: package dev.lyn.compiled, no import needed
            Java8.writeString(dir.resolve("src/AppStore.java"), "package dev.lyn.compiled;\n\npublic final class AppStore {\n    public static String hello() { return \"hi\"; }\n}\n");
            LynAppTester t = LynAppTester.fromDir(dir);
            t.get("/").assertOk().assertSee("<p id=\"h\">hi</p>");
            assertions += 2;
            t.app().project().close();
        } finally {
            deleteTree(dir.toFile());
        }
    }

    // -----------------------------------------------------------------------------------------------------------
    // DC-29: Lyn's own JSX checks report the line and column of the attribute, not 1:1

    private static void jsxErrorLines() throws Exception {
        String[][] cases = {
            { "        <div onclick={x}>a</div>", "onclick", "9" },
            { "        <iframe srcdoc={x}></iframe>", "srcdoc", "9" },
            { "        <script>var n = {x};</script>", "script", "9" },
        };
        for (String[] c : cases) {
            Path dir = Files.createTempDirectory("lyn-dc-jsx-");
            try {
                Files.createDirectories(dir.resolve("ui/pages"));
                Java8.writeString(dir.resolve("ui/pages/index.lynj"),
                    "public LynNode Index() {\n    String x = \"a\";\n    return (\n    <main>\n        <p>one</p>\n\n\n\n" + c[0] + "\n    </main>\n    );\n}\n");
                LynProject proj = new LynProject(LynConfig.load(dir));
                LynProject.CheckResult res = proj.checkAll();
                ok(!res.ok(), "unsafe " + c[1] + " is refused");
                Map<String, Object> d = res.diagnostics().get(0);
                ok(String.valueOf(d.get("message")).contains(c[1]), "message names " + c[1] + ": " + d.get("message"));
                eq(c[2], String.valueOf(d.get("line")), "line of " + c[1]);
                ok(((Number) d.get("col")).intValue() > 1, "a column too: " + d.get("col"));
                proj.close();
            } finally {
                deleteTree(dir.toFile());
            }
        }
    }

    // -----------------------------------------------------------------------------------------------------------
    // DC-12, DC-22, DC-23, DC-24: request bodies and arguments

    private static void jsonAndArguments() {
        // LynRequest.json(): malformed or too deep is a 400, never an empty body
        LynRequest bad = new LynRequest("POST", "/x", "", Java8.mapOf("content-type", "application/json"), "{\"doc\": [1,".getBytes(StandardCharsets.UTF_8), null);
        try {
            bad.jsonMap();
            ok(false, "malformed JSON must not read as an empty object");
        } catch (LynErrors.HttpError e) {
            eq(400, e.status, "malformed JSON is a 400");
            eq("Invalid JSON body", e.getMessage(), "message");
        }
        LynRequest arr = new LynRequest("POST", "/x", "", Java8.mapOf("content-type", "application/json"), "[1,2]".getBytes(StandardCharsets.UTF_8), null);
        eq("[1, 2]", String.valueOf(arr.json()), "json() reads any JSON value");
        try {
            arr.jsonMap();
            ok(false, "an array is not an object");
        } catch (LynErrors.HttpError e) {
            eq(400, e.status, "jsonMap() of an array is a 400");
        }
        LynRequest empty = new LynRequest("POST", "/x", "", Java8.mapOf("content-type", "application/json"), new byte[0], null);
        ok(empty.jsonMap().isEmpty() && empty.json() == null, "an empty body is no JSON at all");

        // Integers beyond long are exact (BigInteger); they fit only parameters that can hold them
        Object big = LynJson.parse("[12345678901234567890123]");
        eq("12345678901234567890123", String.valueOf(((List<?>) big).get(0)), "big integer parsed exactly");
        eq("[12345678901234567890123]", LynJson.stringify(big), "and written back exactly");
        try {
            ServerRegistry.coerce(new java.math.BigInteger("9223372036854775808"), long.class, "l");
            ok(false, "past long's range");
        } catch (LynErrors.HttpError e) {
            eq(400, e.status, "a long parameter refuses 2^63");
            ok(e.getMessage().contains("'l'") && e.getMessage().contains(String.valueOf(Long.MAX_VALUE)), "names the parameter and the range: " + e.getMessage());
        }
        try {
            ServerRegistry.coerce(Double.POSITIVE_INFINITY, Object.class, "a");
            ok(false, "Infinity");
        } catch (LynErrors.HttpError e) {
            ok(e.getMessage().contains("finite number"), "1e309 is refused as not finite: " + e.getMessage());
        }
    }

    // -----------------------------------------------------------------------------------------------------------
    // The fixture app over HTTP: DC-05, DC-06, DC-07, DC-10, DC-11, DC-12, DC-13, DC-14, DC-18, DC-21, DC-22, DC-24, DC-28

    private static LynApp fixtureApp() {
        return LynApp.fromDir(Paths.get("test/fixtures/doc-challenge").toAbsolutePath());
    }

    private static void fixtureOverHttp() throws Exception {
        LynApp app = fixtureApp();
        try {
            LynAppTester t = new LynAppTester(app);
            String html = t.get("/").assertOk().body();
            // DC-11: src/AppSetup.configure(app) ran (the middleware it adds marks every response)
            t.get("/").assertHeader("X-App-Setup", "ran");
            // DC-13: the textarea's text is its content; DC-05: rows directly in <table> sit in a <tbody>
            ok(html.contains(">Initial body text</textarea>") && !html.contains("value=\"Initial body text\""), "textarea value as content: " + html);
            ok(html.matches("(?s).*<table id=\"tbl\"[^>]*><tbody>.*</tbody></table>.*"), "rows in a <tbody>: " + html);
            // DC-07: state(...) over two lines is state; DC-04: ids reaches the browser with the island's state
            ok(html.matches("(?s).*<p id=\"count\"><!--pe:t:\\d+-->0<!--.*"), "multi-line state renders as state: " + html);
            ok(html.contains("\"ids\":[\"a\",\"b\",\"c\"]"), "the plain local ids is in the island's state: " + html);
            // Island isolation: each component's code is a script of its own
            String islands = t.get("/islands").assertOk().body();
            String[] scripts = islands.split("<script data-lyn-components>", -1);
            int registers = 0;
            for (int i = 1; i < scripts.length; i++) {
                String js = scripts[i].substring(0, scripts[i].indexOf("</script>"));
                int n = js.split("__lyn\\.register\\(", -1).length - 1;
                ok(n <= 1, "one component per script: " + js);
                registers += n;
            }
            eq(2, registers, "First and Second each in a script of its own");
            // DC-06: children between a component's tags
            ok(islands.contains("<div class=\"wrap\"><p id=\"child\">child</p><p id=\"child2\">second child</p></div>"), "element children: " + islands);
            ok(islands.contains("<div class=\"wrap\">plain text</div>"), "text children");

            // DC-10: the query string on a page, and the request itself
            String req = t.get("/request?q=hello%20there&page=2", Java8.mapOf("Cookie", "theme=dark")).assertOk().body();
            ok(req.contains("<p id=\"q\">hello there</p>"), "Page.query: " + req);
            ok(req.contains("<p id=\"param\"></p>"), "parameters still come from the path only");
            ok(req.contains("<p id=\"cookie\">theme=dark</p>"), "a LynRequest parameter gets the request");
            ok(req.contains("<p id=\"same\">true</p>"), "Page.request() is the same request");

            // DC-14: NaN and Infinity as props render; a route's :id that isn't a number is still a 400
            String nan = t.get("/nan").assertOk().body();
            ok(nan.contains("<span class=\"v\">NaN</span>") && nan.contains("<span class=\"d\">Infinity</span>") && nan.contains("<span class=\"v\">1.5</span>"), "NaN props: " + nan);
            t.get("/items/7").assertOk().assertSee("<p id=\"item\">7</p>");
            t.get("/items/abc").assertStatus(400);
            assertions += 4;

            // DC-12: malformed, too deep or non-object JSON is a 400 on endpoints, as on RPC
            StringBuilder deep = new StringBuilder();
            for (int i = 0; i < 300; i++) deep.append("{\"a\":");
            deep.append("1");
            for (int i = 0; i < 300; i++) deep.append('}');
            String[] badBodies = { "{\"doc\": [1,", "not json", deep.toString() };
            for (String b : badBodies) {
                t.post("/api/json", b.getBytes(StandardCharsets.UTF_8), "application/json").assertStatus(400).assertJsonPath("error", "Invalid JSON body");
                t.post("/api/text", b.getBytes(StandardCharsets.UTF_8), "application/json").assertStatus(400);
                t.request("POST", "/_lyn/rpc", Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1"), b.getBytes(StandardCharsets.UTF_8))
                    .assertStatus(400).assertJsonPath("error", "Invalid JSON body");
                assertions += 3;
            }
            t.post("/api/json", "[1,2,3]".getBytes(StandardCharsets.UTF_8), "application/json").assertStatus(400);
            t.postJson("/api/json", Java8.mapOf("doc", 1)).assertOk().assertJsonPath("keys", Arrays.asList("doc"));
            t.post("/api/text", "{\"text\":\"abc\"}".getBytes(StandardCharsets.UTF_8), "application/json").assertOk().assertJsonPath("len", 3);
            assertions += 3;

            // DC-18: an RPC call fills a LynRequest parameter with the request
            t.rpc("whoCalls", "x").assertOk().assertJsonPath("result.path", "/_lyn/rpc").assertJsonPath("result.label", "x");
            t.rpc("jsonEndpoint").assertStatus(404); // an @Route function is reached at its route only
            assertions += 2;

            // DC-22: numbers that don't fit, named after their parameter
            Map<String, String> rpcHeaders = Java8.mapOf("Content-Type", "application/json", "X-Lyn-Rpc", "1");
            t.request("POST", "/_lyn/rpc", rpcHeaders, "{\"fn\":\"describe\",\"args\":[12345678901234567890123]}".getBytes(StandardCharsets.UTF_8))
                .assertOk().assertJsonPath("result", "BigInteger:12345678901234567890123");
            t.request("POST", "/_lyn/rpc", rpcHeaders, "{\"fn\":\"asLong\",\"args\":[9223372036854775808]}".getBytes(StandardCharsets.UTF_8))
                .assertStatus(400).assertSee("'v'");
            t.request("POST", "/_lyn/rpc", rpcHeaders, "{\"fn\":\"asLong\",\"args\":[9223372036854775807]}".getBytes(StandardCharsets.UTF_8))
                .assertOk().assertSee("9223372036854775807");
            t.request("POST", "/_lyn/rpc", rpcHeaders, "{\"fn\":\"describe\",\"args\":[1e309]}".getBytes(StandardCharsets.UTF_8))
                .assertStatus(400).assertSee("finite");
            assertions += 4;

            // DC-24: args must be a list or an object of named arguments; missing ones get the type's default
            t.request("POST", "/_lyn/rpc", rpcHeaders, "{\"fn\":\"describe\",\"args\":\"x\"}".getBytes(StandardCharsets.UTF_8))
                .assertStatus(400).assertSee("must be a list");
            t.request("POST", "/_lyn/rpc", rpcHeaders, "{\"fn\":\"describe\",\"args\":{\"a\":\"named\"}}".getBytes(StandardCharsets.UTF_8))
                .assertOk().assertJsonPath("result", "String:named");
            t.request("POST", "/_lyn/rpc", rpcHeaders, "{\"fn\":\"addOnServer\",\"args\":[4]}".getBytes(StandardCharsets.UTF_8))
                .assertOk().assertJsonPath("result", 4);
            assertions += 3;

            // DC-21: repeated query keys fill List and Set parameters; a scalar keeps the last value
            t.get("/api/qs?tag=a&tag=b&tag=c&uniq=x&uniq=x&single=1&single=2").assertOk()
                .assertJsonPath("tag", Arrays.asList("a", "b", "c")).assertJsonPath("uniq", Arrays.asList("x")).assertJsonPath("single", "2");
            t.get("/api/qs?tag[]=a&tag[]=b").assertOk().assertJsonPath("tag", Arrays.asList("a", "b"));
            t.post("/api/qs", "tag=p&tag=q".getBytes(StandardCharsets.UTF_8), "application/x-www-form-urlencoded").assertOk()
                .assertJsonPath("tag", Arrays.asList("p", "q"));
            assertions += 3;

            // DC-28: LynResponse.redirectLocal keeps a user-supplied next on this site
            String[][] nexts = {
                { "/dashboard?tab=2", "/dashboard?tab=2" }, { "https://evil.example/phish", "/" }, { "//evil.example/x", "/" },
                { "/\\evil.example", "/" }, { "javascript:alert(1)", "/" },
            };
            for (String[] n : nexts) {
                String body = "next=" + java.net.URLEncoder.encode(n[0], "UTF-8");
                LynAppTester.Result r = t.post("/api/login", body.getBytes(StandardCharsets.UTF_8), "application/x-www-form-urlencoded");
                eq(303, r.status(), "redirect status for " + n[0]);
                eq(n[1], r.header("Location"), "Location for " + n[0]);
            }
        } finally {
            app.project().close();
        }
    }

    // -----------------------------------------------------------------------------------------------------------
    // The fixture app in a (shimmed) browser: DC-01, DC-02, DC-04, DC-05, DC-13, DC-15, DC-16, DC-17, DC-31, isolation

    private static void fixtureInNode() throws Exception {
        LynApp app = fixtureApp();
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            Process proc = new ProcessBuilder("node", Paths.get("test/node_doc_challenge_test.mjs").toAbsolutePath().toString(), srv.baseUrl())
                .redirectErrorStream(true).start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            int code = proc.waitFor();
            ok(code == 0 && output.contains("NODE DOC CHALLENGE E2E PASSED!"), "Node doc-challenge E2E:\n" + output);
        } finally {
            srv.stop();
            app.project().close();
        }
    }

    // -----------------------------------------------------------------------------------------------------------

    private static String runNodeScript(String script) throws Exception {
        Path tmp = Files.createTempFile("lyn-dc-", ".cjs");
        try {
            Java8.writeString(tmp, script);
            Process proc = new ProcessBuilder("node", tmp.toString()).redirectErrorStream(true).start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            int code = proc.waitFor();
            if (code != 0) throw new AssertionError("node exited " + code + ":\n" + output);
            return output;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
