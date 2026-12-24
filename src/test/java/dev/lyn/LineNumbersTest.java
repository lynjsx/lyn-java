package dev.lyn;

import dev.lyn.compiler.*;
import dev.lyn.http.LynApp;
import dev.lyn.runtime.LynSourceMap;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

import static dev.lyn.TestKit.*;

/** An error names the source file and the line of the statement in it, wherever that is. */
public final class LineNumbersTest {
    private LineNumbersTest() {}

    public static int runAll() throws Exception {
        return run(LineNumbersTest::everyStatement, LineNumbersTest::wherePagesFail, LineNumbersTest::behindALink);
    }

    /** Each line of the examples that the generated Java has unchanged, where both have it once, comes from its line. */
    private static void everyStatement() throws Exception {
        int seen = 0;
        List<Path> files = new ArrayList<>();
        for (String dir : new String[] { "examples", "test/fixtures", "src/main/resources" }) {
            try (Stream<Path> s = Files.walk(Paths.get(dir))) { s.filter(SourceFile::isSource).sorted().forEach(files::add); }
        }
        for (Path p : files) {
            String text = Java8.readString(p);
            FileCompiler.CompiledFile cf = FileCompiler.compileSource(text, p.toString(), "F_Lines");
            Map<String, Integer> at = new HashMap<>();
            String[] lines = text.split("\n", -1);
            for (int i = 0; i < lines.length; i++) at.merge(lines[i].trim(), i + 1, (a, b) -> -1);
            String[] made = cf.javaCode().split("\n", -1);
            for (int i = 0; i < made.length; i++) {
                Integer want = at.get(made[i].trim());
                if (want == null || want < 0 || !once(text, made[i].trim()) || !once(cf.javaCode(), made[i].trim()) || made[i].trim().length() < 8 || !made[i].trim().endsWith(";") || made[i].trim().startsWith("import ")) continue;
                eq(want, cf.lineMap()[i + 1], p + ": " + made[i].trim());
                seen++;
            }
        }
        ok(files.size() > 20 && seen > 250, files.size() + " files, " + seen + " statements");
    }

    private static boolean once(String text, String part) { return text.indexOf(part) == text.lastIndexOf(part); }

    /** {n} marks a place that fails for ?at=n: in a page, a component before and after another, in and after markup of several lines, a loop, a condition, a lambda, a helper. */
    private static final String PAGE = String.join("\n",
        "package app.ui.pages;",
        "",
        "private String bad(String at, String here) {",
        "    if (at.equals(here)) {",
        "        throw new IllegalStateException(\"failed at \" + here);",
        "    }",
        "    return here;",
        "}",
        "",
        "public LynNode First(String at) {",
        "    int n = state(0);",
        "    String a = bad(at, \"1\");",
        "    return (",
        "        <p",
        "            class=\"x\"",
        "            title={bad(at, \"2\")}",
        "        >",
        "            {a}",
        "            {bad(at, \"3\")}",
        "            <b onClick={() -> {",
        "                n++;",
        "            }}>{n}</b>",
        "            {bad(at, \"4\")}",
        "        </p>",
        "    );",
        "}",
        "",
        "public LynNode Second(String at) {",
        "    String many = \"a\"",
        "        + bad(at, \"5\")",
        "        + \"b\";",
        "    if (many.length() > 1) {",
        "        many = bad(at, \"6\");",
        "    }",
        "    LynNode some = (",
        "        <i>",
        "            text",
        "        </i>",
        "    );",
        "    many = bad(at, \"7\");",
        "    return (",
        "        <div>",
        "            {some}",
        "            {map(listOf(\"r\"), r -> (",
        "                <li>",
        "                    {bad(at, \"8\")}",
        "                </li>",
        "            ))}",
        "            {many.isEmpty() ? null : (",
        "                <u>",
        "                    {bad(at, \"9\")}",
        "                </u>",
        "            )}",
        "        </div>",
        "    );",
        "}",
        "",
        "public LynNode Home(LynRequest req) {",
        "    String at = String.valueOf(req.query(\"at\"));",
        "    return (",
        "        <main>",
        "            <First at={at}/>",
        "            <Second",
        "                at={bad(at, \"10\")}",
        "            />",
        "            <Second at={at}/>",
        "            <button onClick={() -> { last(at); }}>x</button>",
        "        </main>",
        "    );",
        "}",
        "",
        "public String last(String at) {",
        "    List<String> all = listOf(\"x\");",
        "    all.forEach(x -> {",
        "        bad(at, \"11\");",
        "    });",
        "    return bad(at, \"12\");",
        "}",
        "");

    private static int lineOf(String place) {
        String[] lines = PAGE.split("\n");
        for (int i = 0; i < lines.length; i++) if (lines[i].contains("\"" + place + "\")")) return i + 1;
        throw new AssertionError(place);
    }

    private static void wherePagesFail() throws Exception { fails(open(project("ui/pages/index.lynj", PAGE)), "ui/pages/index.lynj"); }

    private static void fails(LynApp app, String file) throws Exception {
        eq(200, get(app, "/?at=0").status, "nothing fails");
        for (int i = 1; i <= 10; i++) {
            String place = String.valueOf(i);
            String[] page = new String[1];
            String said = stderr(() -> page[0] = get(app, "/?at=" + place).body());
            check(page[0], said, file, place);
        }
        for (String place : new String[] { "11", "12" }) {
            String[] answer = new String[1];
            String said = stderr(() -> answer[0] = send(app, "127.0.0.1", "/_lyn/rpc", map("fn", "last", "args", Java8.listOf(place)), "X-Lyn-Rpc", "1").body());
            check(answer[0], said, file, place);
        }
    }

    /** The page tells where bad() throws; the first two lines of the file in the terminal are that one and where it was called. */
    private static void check(String shown, String said, String file, String place) {
        has(shown, "failed at " + place, "the page");
        has(shown, file + ":5 in bad()", "the page");
        has(said, "failed at " + place, "the terminal");
        Matcher m = Pattern.compile("\\(" + Pattern.quote(file) + ":(\\d+)\\)").matcher(said);
        List<String> lines = new ArrayList<>();
        while (m.find()) if (lines.isEmpty() || !lines.get(lines.size() - 1).equals(m.group(1))) lines.add(m.group(1));
        ok(lines.size() > 1, "place " + place + ": the stack names the file: " + said);
        eq("5 " + lineOf(place), lines.get(0) + " " + lines.get(1), "place " + place + ": " + said);
        ok(!shown.contains("F_1") && !Pattern.compile("\\(F_\\w+\\.java").matcher(said).find(), "place " + place + ": no compiled file: " + said);
    }

    /** macOS's /var and a cache that releases share are links: what javac and the class loader name is then another path. */
    private static void behindALink() throws Exception {
        Path real = project("lyn.json", "{\"cache\":\"linked/cache\"}", "ui/pages/index.lynj", PAGE), links = folder(), cache = folder();
        Files.createSymbolicLink(real.resolve("linked"), cache);
        Path app = links.resolve("app");
        Files.createSymbolicLink(app, real);
        fails(open(app), "ui/pages/index.lynj");
        String was = System.getProperty("java.io.tmpdir");
        Path tmp = links.resolve("tmp");
        Files.createSymbolicLink(tmp, folder());
        System.setProperty("java.io.tmpdir", tmp.toString());
        try {
            fails(open(real), "ui/pages/index.lynj");
        } finally {
            System.setProperty("java.io.tmpdir", was);
        }
    }
}
