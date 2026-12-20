package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.runtime.LiveHub;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** The demo apps in examples/, and what newer Java needs of the framework: records as data, text blocks in server functions. */
public final class JavaVersionsTest {
    private static final int JDK = jdk();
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
