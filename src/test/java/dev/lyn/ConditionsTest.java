package dev.lyn;

import dev.lyn.compiler.FileCompiler;
import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * if/else in a component's body (docs/components.md, "Conditions: if").
 *
 * <ul>
 *   <li>test/fixtures/conditions in Node (test/node_conditions_test.mjs): locals an if assigns, returns it chooses and
 *   Page.title() inside it follow the state, whichever return the server rendered.</li>
 *   <li>The same components over HTTP: a guest's whole page has nothing of the values only an admin's branch reads.</li>
 *   <li>What the browser can't follow is a compile error at its line, and code it needn't follow keeps compiling.</li>
 * </ul>
 */
public final class ConditionsTest {
    private static int assertions = 0;

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("ConditionsTest: " + runAll() + " assertions");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        fixtureOverHttp();
        fixtureInNode();
        compileErrors();
        keepsCompiling();
        computedState();
        return assertions;
    }

    private static LynApp fixtureApp() throws Exception {
        return LynApp.fromDir(Paths.get("test/fixtures/conditions").toAbsolutePath());
    }

    // -----------------------------------------------------------------------------------------------------------

    private static final String[] GUARDED = { "SdGuard", "SdValue", "SdChoice", "SdStateFirst", "SdAdminFirst", "SdOperand", "SdOr", "SdInner",
        "SdMarkup", "SdHandler", "SdPage", "SdState", "SdCall",
        "SeLocal", "SeHide", "SeNot", "SeNested", "SeIf", "SeTernary", "SeInner", "SeShown", "SeBehind",
        "SfEquals", "SfAssign", "SfEager", "SfNull", "SfChosen", "SfParam",
        "SgTwice", "SgElse", "SgValue", "SgNested", "SgLocal", "SgOpposite", "ShState" };

    private static void fixtureOverHttp() throws Exception {
        LynApp app = fixtureApp();
        try {
            LynAppTester t = new LynAppTester(app);
            for (String c : GUARDED) {
                String guest = t.get("/?c=" + c + "&admin=0").assertOk().body();
                ok(!guest.contains("TOPSECRET"), c + ": a guest's page doesn't have the secret: " + guest);
                // (these two show a local that is admin itself when state says so)
                ok(c.equals("SfChosen") || c.equals("SfParam") || !guest.contains("\"admin\"") && !guest.contains("p.admin"), c + ": nor what the server decided from: " + guest);
                ok(guest.contains("data-pe-comp=\"" + c + "\""), c + ": the guest's return is an island");
                String admin = t.get("/?c=" + c + "&admin=1").assertOk().body();
                ok(admin.contains("TOPSECRET"), c + ": an admin's page has it: " + admin);
                ok(admin.contains("data-pe-comp=\"" + c + "\""), c + ": the admin's return is an island");
            }
            // A state condition needs both sides: the browser switches between them without asking the server
            String both = t.get("/?c=ValTernary").assertOk().body();
            ok(both.contains("\"props\":{\"count\":2}"), "a prop that decides a value without calls of its own is sent: " + both);

            // No state: no JavaScript, whichever way the if goes
            for (String who : new String[] { "0", "1" }) {
                String page = t.get("/?c=RetStatic&admin=" + who).assertOk().body();
                ok(page.contains(who.equals("1") ? "<b>hello admin</b>" : "<i>hello guest</i>"), "static: " + page);
                ok(!page.contains("data-pe-id") && !page.contains("__lyn.register(\"RetStatic\""), "an if on props alone adds no JavaScript: " + page);
            }
            // The server chose the return: no block, and the elements are the browser's own from the start
            String prop = t.get("/?c=RetProp&admin=1").assertOk().body();
            ok(!prop.contains("<!--pe:b:") && prop.contains("<p data-pe-id="), "a return props choose is hydrated as any other: " + prop);
        } finally {
            app.project().close();
        }
    }

    private static void fixtureInNode() throws Exception {
        LynApp app = fixtureApp();
        DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            Process proc = new ProcessBuilder("node", Paths.get("test/node_conditions_test.mjs").toAbsolutePath().toString(), srv.baseUrl())
                .redirectErrorStream(true).start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            int code = proc.waitFor();
            ok(code == 0 && output.contains("NODE CONDITIONS E2E PASSED!"), "Node conditions E2E:\n" + output);
        } finally {
            srv.stop();
            app.project().close();
        }
    }

    // -----------------------------------------------------------------------------------------------------------

    private static final String SHOW = "return (<p onClick={() -> { n++; }}>{label} {n}</p>);";

    /** {what it is, line, part of the message, statements of a component with `int n = state(0);` on line 2...} (line 3 is the first). */
    private static final String[][] ERRORS = {
        { "changed in a loop", "4", "a loop (for)", "String label = \"\";", "for (int i = 0; i < n; i++) label += \"x\";", SHOW },
        { "assigned in a switch", "5", "a switch", "String label;", "", "switch (n) { case 0: label = \"a\"; break; default: label = \"b\"; }", SHOW },
        { "assigned in a try", "4", "a try", "String label = \"\";", "try { label = \"n\" + n; } catch (RuntimeException e) { label = \"?\"; }", SHOW },
        { "a list changed", "5", "xs.add", "List<Object> xs = new ArrayList<>();", "String label = \"\";", "if (n > 0) xs.add(n);", "return (<p onClick={() -> { n++; }}>{size(xs)}{label}</p>);" },
        { "return in a loop", "4", "inside a loop (for)", "for (int i = 0; i < 3; i++) {", "if (i == n) return (<b onClick={() -> { n++; }}>{i}</b>);", "}", "return null;" },
        { "return in a switch", "4", "inside a switch", "switch (n) {", "case 0: return (<b onClick={() -> { n++; }}>0</b>);", "default: return (<i>1</i>);", "}" },
        { "return in a try", "4", "inside a try", "try {", "if (n > 0) return (<b>{n}</b>);", "} finally { }", "return (<i onClick={() -> { n++; }}>0</i>);" },
        { "a server function where only state leads", "5", "`label` is computed where the server doesn't always come", "String label = \"\";", "if (n > 0) {", "label = load(1);", "}", SHOW },
        { "computed after a return, read by a later one", "5", "before the first if that reads state", "String label;", "if (n > 1) return (<b onClick={() -> { n = 0; }}>x</b>);", "label = load(2);", SHOW },
        { "a condition the server decides from it", "5", "before the first if that reads state", "String label = \"\";", "if (n > 1) return (<b onClick={() -> { n = 0; }}>x</b>);",
            "int size = len(load(2));", "if (size > 3) return (<u>{n}</u>);", SHOW },
        { "state changed by an if", "4", "state variable \"n\" is computed in the component body and also changed in an event handler", "String label = \"\";", "if (n > 5) { n = 5; }", SHOW },
        { "state changed inside, by a handler", "4", "also changed in an event handler", "List<Object> xs = state(new ArrayList<Object>());", "if (n > 5) xs = listOf(1);", "return (<p onClick={() -> { n++; xs.add(n); }}>{size(xs)}</p>);" },
        { "state changed by a call()", "4", "also changed in an event handler", "String label = state(\"\");", "if (n > 5) label = \"a\";", "var c = call(() -> { label = \"b\"; return load(1); });", SHOW },
        { "a context changed by an if", "4", "is state, and the component's body runs once", "String label = context(\"label\", \"\");", "if (n > 5) { label = \"x\"; }", SHOW },
        { "a handler assigns a computed local", "4", "an event handler can't assign it", "String label = \"a\" + n;", "return (<p onClick={() -> { label = \"b\"; }}>{label}</p>);" },
        { "state() in an if", "3", "top level of a component", "if (n > 0) { int m = state(1); }", "String label = \"\";", SHOW },
        { "children in a return state chooses", "3", "`children` is markup the server rendered", "if (n > 0) return (<div>{children}</div>);", "return (<i onClick={() -> { n++; }}>0</i>);" },
        { "markup of a server function", "3", "`mark` is markup the server rendered", "LynNode mark = rawHtml(load(1));", "if (n > 0) return (<div>{mark}</div>);", "return (<i onClick={() -> { n++; }}>0</i>);" },
        { "Page.title in a loop", "4", "Page.title(...) is called inside a loop", "String label = \"\";", "for (int i = 0; i < n; i++) Page.title(\"t\" + i);", SHOW },
        { "a component in a return state chooses", "3", "<Badge> is inside markup the browser renders", "if (n > 0) return (<div><Badge /></div>);", "return (<i onClick={() -> { n++; }}>0</i>);" },
        { "the document", "3", "<body> is chosen by state", "if (n > 0) return (<body>a</body>);", "return (<body onClick={() -> { n++; }}>b</body>);" },
    };

    private static void compileErrors() throws Exception {
        for (String[] c : ERRORS) {
            LynProject.CheckResult res = check(Arrays.copyOfRange(c, 3, c.length));
            ok(!res.ok(), c[0] + " is refused");
            Map<String, Object> d = res.diagnostics().get(0);
            String msg = String.valueOf(d.get("message"));
            ok(msg.contains(c[2]), c[0] + ": " + msg);
            ok(String.valueOf(d.get("line")).equals(c[1]), c[0] + ": expected line " + c[1] + ", got " + d.get("line") + ": " + msg);
        }
        // Every if doubles what follows it, so many of them in a row stop with a message, not with megabytes
        List<String> many = new ArrayList<>(Arrays.asList("String label = \"\";"));
        for (int i = 0; i < 16; i++) many.add("if (n == " + i + ") { if (n > 3) return (<b>" + i + "</b>); Page.title(\"t" + i + "\"); }");
        many.add(SHOW);
        LynProject.CheckResult res = check(many.toArray(new String[0]));
        ok(!res.ok() && String.valueOf(res.diagnostics().get(0).get("message")).contains("Too many ifs"), "16 ifs with returns: " + res.diagnostics());
        // ... but 60 that only assign one value after another are fine, and so are ten returns with much to send
        many = new ArrayList<>(Arrays.asList("String label = \"\";"));
        for (int i = 0; i < 60; i++) many.add("if (n == " + i + ") { label = label + " + i + "; }");
        many.add(SHOW);
        ok((res = check(many.toArray(new String[0]))).ok(), "60 assignments: " + res.diagnostics());
        // ... nor do 40 booleans made of one another take any time
        many = new ArrayList<>(Arrays.asList("String label = \"\", role = load(1);", "boolean may = role.isEmpty(), b0 = n > 0;"));
        for (int i = 0; i < 40; i++) many.add("boolean b" + (i + 1) + " = b" + i + "; if (b" + i + " | n == " + i + ") { b" + (i + 1) + " ^= !b" + i + " & may; } else { b" + (i + 1) + " = (b" + i + " || may) == false; }");
        many.add("if (b40) label = role;");
        many.add(SHOW);
        long start = System.nanoTime();
        ok((res = check(many.toArray(new String[0]))).ok(), "40 booleans: " + res.diagnostics());
        ok(System.nanoTime() - start < 30_000_000_000L, "40 booleans take " + (System.nanoTime() - start) / 1_000_000 + " ms");
        many = new ArrayList<>(Arrays.asList("String label = \"\";"));
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < 30; i++) { many.add("String v" + i + " = load(" + i + ");"); all.append("{v").append(i).append('}'); }
        for (int i = 0; i < 10; i++) many.add("if (n == " + i + ") return (<b onClick={() -> { n++; }}>" + all + "</b>);");
        many.add(SHOW);
        ok((res = check(many.toArray(new String[0]))).ok(), "ten returns: " + res.diagnostics());
    }

    /** Server code that state doesn't decide, or that browser code doesn't read, is any Java. */
    private static final String[][] FINE = {
        { "for (int i = 0; i < n; i++) System.getProperty(\"x\" + i);", "String label = \"\";", SHOW },
        { "String label = \"\";", "String log = \"\";", "for (int i = 0; i < n; i++) { log += i; }", "System.getProperty(\"x\" + log);", SHOW },
        { "List<String> xs = new ArrayList<>();", "for (int i = 0; i < 3; i++) { if (i == 1) continue; xs.add(load(i)); }", "String label = join(\",\", xs);", SHOW },
        { "String label;", "try { label = load(1); } catch (RuntimeException e) { label = \"failed\"; } finally { System.getProperty(\"x\"); }", SHOW },
        { "String label = \"\";", "if (n < 0) throw new IllegalStateException(\"no\");", SHOW },
        { "String label = \"\";", "{ String inner = load(2); label = inner; }", SHOW },
        { "Comparator<String> by = (a, b) -> { if (a.isEmpty()) return 1; return a.compareTo(b); };", "List<String> xs = new ArrayList<>(Arrays.asList(\"b\", \"a\"));",
            "Collections.sort(xs, by);", "String label = xs.get(0);", SHOW },
        { "class Pair { String a = \"x\"; String get() { return a; } }", "String label = new Pair().get();", SHOW },
        { "Object o = load(1);", "String label = \"\";", "if (o instanceof String) { String t = (String) o; if (t.isEmpty()) return null; label = t; }", SHOW },
        { "String label = load(1);", "if (label.isEmpty()) { return null; }", "switch (len(label)) { case 0: return (<b>none</b>); case 99: { return (<u>{n}</u>); } default: break; }", SHOW },
        { "int k = 0;", "while (true) { k++; if (k > 3) break; }", "String label = \"k\" + k;", SHOW },
        { "String label = \"\", other = load(3);", "/* if (n) { */ // return", "if (n > 0 /* some */) // why", "    label = \"a}\"; // }", "else label = \"{\";", SHOW },
        { "String label = \"\";", "outer:", "for (int i = 0; i < 2; i++) { for (int j = 0; j < 2; j++) { if (j == 1) continue outer; label += load(j); } }", SHOW },
        { "String label = \"\";", "synchronized (this) { label = load(1); }", SHOW },
        { "String label = \"x\";", "label = label.trim();", "final String shown = label;", "return (<p onClick={() -> { n++; }}>{children}{shown}{n}</p>);" },
        { "LynNode mark = rawHtml(load(1));", "return (<p onClick={() -> { n++; }}>{mark}{n}</p>);" },
        { "String label = null;", "if (n > 0) label = \"a\";", "return (<p onClick={() -> { n++; }}>{label == null ? \"-\" : upper(label)}</p>);" },
        { "Map<String, Object> m = new LinkedHashMap<String, Object>(), o = new LinkedHashMap<>();", "m.put(\"a\", load(1));", "int[] xs = {1, 2}, ys[] = {};", "String label = str(get(m, \"a\")) + size(o) + xs.length;", SHOW },
        { "var size = n > 0 ? 1 : 2;", "Boolean some = n > 0 ? null : Boolean.TRUE;", "int mask = n & 3;", "String label = str(size) + mask;", "if (some != null & n < 9) label += \"!\";", SHOW },
        { "boolean first = load(1).isEmpty();", "if (n > 0) { first &= load(2).isEmpty() | n > 3; }", "String label = first ? \"first\" : \"not\";", SHOW },
        { "String label = state(\"a\");", "label = \"b\";", "return (<p onClick={() -> { String label2 = \"label = 1\"; n++; }}>{map(listOf(1, 2), label3 -> (<i onClick={() -> { n = 2; }}>{label}{label3}</i>))}{n}</p>);" },
        { "long total = 0L;", "total += 5;", "double part = 1.5;", "boolean big = total > 3 && n > 0;", "String label = big ? \"big\" + part : \"small\" + total;", SHOW },
    };

    private static void keepsCompiling() throws Exception {
        for (String[] body : FINE) {
            LynProject.CheckResult res = check(body);
            ok(res.ok(), String.join(" ", body) + "\n" + res.diagnostics());
        }
    }

    /** A state() variable that the body assigns compiles to what the plain local compiles to. */
    private static void computedState() {
        String[][] same = {
            { "String level = state(\"low\");", "String level = \"low\";", "if (n > 2) { level = \"high\"; } else { level = \"low\"; }" },
            { "var level = state(\"low\");", "var level = \"low\";", "if (n > 2) level = \"high\";" },
            { "Object level = state();", "Object level = null;", "if (n > 2) level = \"high\";" },
            { "long level = state( /* ( */ (1) );", "long level = (1);", "level += n;" },
            { "int level = state(0); int more = state(0);", "int level = 0; int more = 0;", "level = n * 2; more = level + 1; level = more;" },
            { "List<Object> level = state(new ArrayList<Object>());", "List<Object> level = new ArrayList<Object>();", "if (n > 2) level = listOf(1, 2);" },
        };
        String markup = "\n    return (<p onClick={() -> { n++; }}>{level}{n}</p>);\n}\n";
        for (String[] c : same) {
            String head = "public LynNode A() {\n    int n = state(0);\n    ";
            FileCompiler.CompiledFile state = FileCompiler.compileSource(head + c[0] + "\n    " + c[2] + markup, "a.lynj", "A");
            FileCompiler.CompiledFile plain = FileCompiler.compileSource(head + c[1] + "\n    " + c[2] + markup, "a.lynj", "A");
            ok(state.jsComponents().get("A").equals(plain.jsComponents().get("A")), c[0] + " differs from the plain local:\n" + state.jsComponents().get("A"));
            ok(state.jsComponents().get("A").contains("__pe.d("), c[0] + ": the browser recomputes it:\n" + state.jsComponents().get("A"));
            ok(state.javaCode().replaceAll("\\s+", "").equals(plain.javaCode().replaceAll("\\s+", "")), c[0] + ": the server runs the same:\n" + state.javaCode());
            ok(Arrays.equals(state.lineMap(), plain.lineMap()), c[0] + ": lines stay");
        }
        // Nothing it reads is state: the browser has no code for it
        String js = FileCompiler.compileSource("public LynNode A(boolean admin) {\n    int n = state(0);\n    String level = state(\"user\");\n"
            + "    if (admin) level = \"admin\";" + markup, "a.lynj", "A").jsComponents().get("A");
        ok(!js.contains("__pe.d(") && !js.contains("\"admin\""), "computed once: " + js);
    }

    private static LynProject.CheckResult check(String... body) throws Exception {
        Path dir = Files.createTempDirectory("lyn-if-");
        try {
            Files.createDirectories(dir.resolve("ui/pages"));
            Files.createDirectories(dir.resolve("ui/components"));
            Java8.writeString(dir.resolve("ui/components/a.lynj"), "public LynNode A(LynNode children) {\n    int n = state(0);\n    " + String.join("\n    ", body) + "\n}\n"
                + "private String load(int i) { return \"v\" + i; }\npublic LynNode Badge() { return (<b>badge</b>); }\n");
            Java8.writeString(dir.resolve("ui/pages/index.lynj"), "public LynNode Index() { return (<main><A>hi</A></main>); }\n");
            LynProject proj = new LynProject(LynConfig.load(dir));
            LynProject.CheckResult res = proj.checkAll();
            if (res.ok()) {
                LynApp app = LynApp.fromDir(dir);
                try {
                    new LynAppTester(app).get("/").assertOk();
                } catch (Exception | AssertionError e) {
                    throw new AssertionError("Compiles, but fails: " + String.join(" ", body), e);
                } finally {
                    app.project().close();
                }
            }
            proj.close();
            return res;
        } finally {
            deleteTree(dir.toFile());
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
