package dev.lyn;

import dev.lyn.cli.LynCli;
import dev.lyn.env.LynEnv;

import java.net.*;
import java.nio.file.*;
import java.util.*;

import static dev.lyn.TestKit.*;

/** lyn.json and .env: which value wins, and what is said about a file that can't be read. */
public final class SettingsTest {
    private SettingsTest() {}

    public static int runAll() throws Exception {
        return run(SettingsTest::theAppsOwnFilesWin, SettingsTest::productionStays, SettingsTest::unknownNames, SettingsTest::whereJsonIsWrong, SettingsTest::host, SettingsTest::appFolder);
    }

    /** .env is read before the app's code runs, as its weakest values. */
    private static void theAppsOwnFilesWin() throws Exception {
        Path dir = project(".env", "MAIL_HOST=env\nMAIL_FROM=env\nAPP_ENV=production\nPATH=env\n", ".env.local", "MAIL_HOST=local\nAPP_ENV=local\nPATH=local\n",
            ".env.more", "MAIL_HOST=more\nMAIL_FROM=more\nMAIL_NEW=more\n");
        LynConfig cfg = LynConfig.load(dir);
        eq("env", LynEnv.get("MAIL_HOST"), "read by itself");
        eq(false, cfg.dev, "APP_ENV of .env counts for lyn.json");
        LynEnv.load(dir.resolve(".env.local"));
        LynEnv.load(dir.resolve(".env"));
        LynEnv.load(dir.resolve(".env.more"));
        eq("local", LynEnv.get("MAIL_HOST"), ".env.local, which the app reads first, wins over .env");
        eq("env", LynEnv.get("MAIL_FROM"), "the first file the app reads that has it, .env here");
        eq("more", LynEnv.get("MAIL_NEW"), "and what only the last one has");
        eq("local", LynEnv.get("APP_ENV"), "APP_ENV too");
        eq(System.getenv("PATH"), LynEnv.get("PATH"), "a variable of the process wins over every file");
        eq(true, LynConfig.load(dir).dev, "reading the project again changes nothing");
        eq("local", LynEnv.get("MAIL_HOST"), "also not a value of the app's");
        LynEnv.clear();
        LynEnv.loadDefaults(dir.resolve(".env"));
        LynEnv.set("MAIL_HOST", "set");
        LynEnv.load(dir.resolve(".env.local"));
        eq("set", LynEnv.get("MAIL_HOST"), "what the code set stays");
        LynEnv.unset("MAIL_HOST");
        LynEnv.load(dir.resolve(".env.local"));
        eq("local", LynEnv.get("MAIL_HOST"), "until it is unset");
        LynEnv.load(dir.resolve(".env.more"), true);
        eq("more", LynEnv.get("MAIL_HOST"), "or a file is loaded over it");
        LynEnv.clear();
    }

    /** A name nobody knows is production, and is named once: the development tools must not open for a typo. */
    private static void unknownNames() throws Exception {
        LynEnv.clear();
        String known = stderr(() -> {
            for (String key : new String[] { "LYN_ENV", "APP_ENV" }) {
                for (String name : new String[] { "development", "Development", "dev", "local", "test", "TESTING", " local ", "", "  " }) {
                    LynEnv.set(key, name);
                    ok(!LynConfig.isProductionEnv(), key + "=<" + name + ">");
                }
                for (String name : new String[] { "production", "Production", " prod " }) {
                    LynEnv.set(key, name);
                    ok(LynConfig.isProductionEnv(), key + "=<" + name + ">");
                }
                LynEnv.unset(key);
            }
        });
        eq("", known, "names that are known need no word");
        String said = stderr(() -> {
            LynEnv.set("APP_ENV", "producton");
            LynEnv.set("LYN_ENV", "Staging\u001b[31m");
            for (int i = 0; i < 3; i++) ok(LynConfig.isProductionEnv(), "a name nobody knows");
        });
        LynEnv.clear();
        eq(2, said.trim().split("\n").length, "each named once: " + said);
        has(said, "LYN_ENV=Staging", "the name");
        hasNot(said, "\u001b", "without control characters");
        has(said, "[lyn] APP_ENV=producton counts as production. Where you develop, write local, development or test", "what to write");
        Path dir = project(".env", "APP_ENV=staging\nAPP_KEY=0123456789abcdef0123456789abcdef\n", "lyn.json", "{\"dev\":true,\"studio\":true}", "ui/pages/index.lynj", "public LynNode Home() { return (<p>home</p>); }");
        stderr(() -> {
            dev.lyn.http.LynApp app = open(dir);
            hasNot(get(app, "/").body(), "lyn-hmr", "no hot reload");
            for (String path : new String[] { "/_lyn/studio", "/_lyn/admin", "/_lyn/hmr" }) eq(404, get(app, path, "Host", "localhost").status, path);
        });
        LynEnv.clear();
    }

    /** However .env is written, APP_ENV=production in it counts; when it can't be read, the app doesn't start in development. */
    private static void productionStays() throws Exception {
        for (String line : new String[] { "APP_ENV=production", "APP_ENV=\"production\"", "APP_ENV=\"production\" # live", "APP_ENV='production'# live", "APP_ENV=production\t# live",
            "\ufeffAPP_ENV=production\r", "LYN_ENV=\nAPP_ENV=production", "NAME=Jos\u00e9\nAPP_ENV=production" }) {
            Path dir = project();
            Files.write(dir.resolve(".env"), (line + "\n").getBytes(line.startsWith("\ufeff") ? "UTF-8" : "ISO-8859-1"));
            LynEnv.clear();
            eq(false, LynConfig.load(dir).dev, line);
        }
        String[][] values = { { "\"a # b\"", "a # b" }, { "\"a\" # \"b\"", "a" }, { "'it''s'", "it''s" }, { "\"say \\\"hi\\\"\" # x", "say \"hi\"" }, { "'a' # it's", "a" },
            { "\"C:\\dir\\\"", "C:\\dir\\" }, { "a#b", "a#b" }, { "a  # b", "a" }, { "\"\"  # none", "" }, { "\"open # b", "\"open" } };
        for (String[] v : values) {
            Path dir = project(".env", "V=" + v[0] + "\n");
            eq(v[1], LynEnv.load(dir.resolve(".env"), true).get("V"), v[0]);
        }
        LynEnv.clear();
        Path dir = project(".env", "APP_ENV=production\n");
        Path env = dir.resolve(".env");
        if (!env.toFile().setReadable(false) || Files.isReadable(env)) return; // (root reads everything)
        for (Work read : new Work[] { () -> LynConfig.load(dir), () -> LynEnv.load(env) }) has(thrown(read).getMessage(), env + " can't be read: ", "not as if it said nothing");
        ok(env.toFile().setReadable(true), "again");
    }

    private static void whereJsonIsWrong() throws Exception {
        String hint = " (comments and trailing commas aren't allowed in JSON)";
        String[][] cases = {
            { "{\n  // the app\n  \"name\": \"Shop\"\n}", "Expected '\"' in line 2, column 3" + hint },
            { "{\n  \"name\": \"Shop\",\n}\n", "Expected '\"' in line 3, column 1" + hint },
            { "{\"a\": 1 \"b\": 2}", "Expected ',' or '}' in line 1, column 9" + hint },
            { "\ufeff{\"a\": tru}", "Expected true in line 1, column 7" + hint },
            { "{\r\n\"name\": \"Shop\"", "Expected ',' or '}' in line 2, column 15" + hint },
            { "{\"name\": \"Shop", "Unterminated JSON string in line 1, column 15" + hint },
            { "{\"a\":\n", "Unexpected end of JSON in line 2, column 1" + hint },
            { "{} x", "Unexpected data after JSON value in line 1, column 4" + hint },
            { "[1]", "it holds no JSON object" },
        };
        for (String[] c : cases) {
            Path dir = project("lyn.json", c[0]);
            eq(dir.resolve("lyn.json") + " can't be read: " + c[1], thrown(() -> LynConfig.load(dir)).getMessage(), c[0]);
        }
        Path dir = project("lyn.json", "");
        Files.write(dir.resolve("lyn.json"), new byte[] { '{', (byte) 0xff });
        has(thrown(() -> LynConfig.load(dir)).getMessage(), "lyn.json can't be read: ", "bytes that are no text");
        has(lynj("check", project("lyn.json", "{\"port\": 1,}").toString()), "in line 1, column 12 (comments", "lynj check says it too");
    }

    /** lyn-java 0.7.2 read "host" and served 127.0.0.1 all the same. */
    private static void host() throws Exception {
        Path dir = project("lyn.json", "{\"host\": \"0.0.0.0\"}", "ui/pages/index.lynj", "public LynNode Home() { return (<h1>Home</h1>); }");
        int port = freePort();
        String said = served("Health:", () -> { }, "serve", dir.toString(), "--port=" + port, "--no-worker");
        has(said, "on non-loopback host 0.0.0.0", "serve listens where lyn.json says, and warns");
        said = served("Health:", () -> { }, "serve", dir.toString(), "--port=" + freePort(), "--host=127.0.0.1", "--no-worker");
        hasNot(said, "0.0.0.0", "--host wins");

        // Another program has the port on all addresses: on some systems both can listen, and the browser reaches the other one
        try (ServerSocket other = new ServerSocket(0)) {
            String warning = LynCli.otherServer("127.0.0.1", other.getLocalPort());
            has(warning, String.valueOf(other.getLocalPort()), "it is found");
            String at = String.valueOf(other.getLocalPort());
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            java.io.PrintStream ps = new java.io.PrintStream(out, true, "UTF-8");
            Thread t = new Thread(() -> LynCli.run(new String[] { "serve", dir.toString(), "--port=" + at, "--host=127.0.0.1", "--no-worker" }, ps, ps));
            t.setDaemon(true); // (when the check fails, the run must still end)
            t.start();
            try {
                until(() -> out.toString().contains(warning), "serve says it: " + warning);
            } finally {
                t.interrupt();
                t.join(20_000);
            }
        }
    }

    private static void appFolder() throws Exception {
        Path dir = project("app/Greeter.java", "package dev.lyn.compiled;\npublic class Greeter { public static String hi() { return \"from app/\"; } }\n",
            "ui/pages/index.lynj", "public LynNode Home() { return (<h1>{Greeter.hi()}</h1>); }");
        has(get(open(dir), "/").body(), "from app/", "app/ compiles with the project");
        Path module = project("app/build.gradle", "", "app/Broken.java", "not Java", "ui/pages/index.lynj", "public LynNode Home() { return (<h1>Home</h1>); }");
        eq(200, get(open(module), "/").status, "but not when it is a module with a build of its own");
        eq(Collections.singletonList(module.resolve("database/migrations")), LynConfig.load(module).javaDirs(), "its folders");
    }
}
