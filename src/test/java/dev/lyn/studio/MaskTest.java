package dev.lyn.studio;

import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.util.*;

import static dev.lyn.TestKit.*;

/** Passwords in what Studio shows: in an address, in .env's settings, and everywhere in a recorded request. */
public final class MaskTest {
    private MaskTest() {}

    public static int runAll() throws Exception { return run(MaskTest::addresses, MaskTest::settings, MaskTest::recorded, MaskTest::numbers, MaskTest::longStatements); }

    private static final String T = Mask.TEXT;

    private static void addresses() {
        String[][] cases = {
            { "redis://:S3cr/et@1@h is down", "redis://" + T + "@h is down" },
            { "no app:pw@host here", "no " + T + "@host here" },
            { "dsn=':secret@host'", "dsn='" + T + "@host'" },
            { "\":secret@host\"", "\"" + T + "@host\"" },
            { "ann@x.example and http://h:80/a", null },
            { "{\"id\":7,\"to\":\"ann@x.example\"}", null },
            { "{'id':7,'to':'ann@x.example'}", null },
            { "{\"to\":[\"ann@x.example\"]}", null },
            { "\"{\\\"to\\\":\\\"ann@x.example\\\"}\"", null },
            { "{\"id\":7,\"url\":\"app:pw@host\"}", "{\"id\":7,\"url\":\"" + T + "@host\"}" },
            { "password=\"a b\" pwd=c, user=d", "password=" + T + " pwd=" + T + ", user=d" },
        };
        for (String[] c : cases) eq(c[1] == null ? c[0] : c[1], Mask.secrets(c[0]), c[0]);
        eq(null, Mask.secrets(null), "nothing");
    }

    /** The name decides whether a setting is a secret, but the path of the folder everything is in is none. */
    private static void settings() throws Exception {
        Path dir = folder();
        String gone = dir.resolve("gone").toString();
        write(dir, ".env", "KEY_DIR=" + dir + "\nPWD=/no/such/place\nOLDPWD=/nor/this/one\nSSH_AUTH_SOCK=/tmp/agent.77\nSIGN_FILE=" + gone + "\nAPI_KEY=a+b/c=9\nPIN_KEY=123\nNUL_KEY=a\u0000bcd\n");
        LynEnv.load(dir.resolve(".env"));
        eq("in " + dir + "/ui, /no/such/place, /nor/this/one, /tmp/agent.77", Mask.secrets("in " + dir + "/ui, /no/such/place, /nor/this/one, /tmp/agent.77"), "paths stay");
        eq("key " + T + " 123 " + T, Mask.secrets("key a+b/c=9 123 a%2Bb%2Fc%3D9"), "a key goes, as it is and as in an address; a very short one is in every text");
        ok(Mask.secrets("is " + gone).equals("is " + T), "an absolute path where nothing is may be anything");
        eq(T, Mask.secrets("a\u0000bcd"), "what can't be a path isn't one");
        write(dir, ".env", "API_KEY=changed-9\n");
        LynEnv.clear();
        LynEnv.load(dir.resolve(".env"));
        eq("a+b/c=9 " + T, Mask.secrets("a+b/c=9 changed-9"), "another .env, other secrets");
    }

    private static Map<String, Object> last(LynApp app) { return list(studioOk(app, "profiler", null), "entries").get(0); }

    private static void recorded() throws Exception {
        String url = "redis://:S3cr/et@1@host", other = "app:pw@host";
        LynApp app = app("ui/api/all.lynj", String.join("\n",
            "@Route(value = \"/api/fails\", methods = {\"POST\"})", "public String fails() { throw new IllegalStateException(\"" + url + " and " + other + "\"); }",
            "@Route(value = \"/api/json\", methods = {\"POST\"})", "public Map<String, Object> json() { return mapOf(\"address\", \"" + url + "\", \"all\", java.util.Arrays.asList(\"" + other + "\")); }",
            "@Route(value = \"/api/text\", methods = {\"POST\"})", "public LynResponse text() { return LynResponse.text(\"at " + url + " and " + other + "\", 200); }",
            "@Route(value = \"/api/moved\", methods = {\"POST\"})", "public LynResponse moved() { return new LynResponse(302, stringMap(\"Location\", \"" + url + "\", \"X-Other\", \"" + other + "\"), new byte[0]); }",
            "@Route(value = \"/api/sql\", methods = {\"POST\"})", "public String sql() { LynDb.connection().query(\"SELECT '" + url + "' AS a, ? AS note\", java.util.Arrays.<Object>asList(\"" + other + "\")); return \"\"; }"));
        LynDb.connect(folder().resolve("app.sqlite").toString());
        for (String way : new String[] { "fails", "json", "text", "moved", "sql" }) {
            LynResponse[] res = { null };
            stderr(() -> res[0] = send(app, "127.0.0.1", "/api/" + way + "?from=" + url, "note: " + url + ", " + other, "Content-Type", "text/plain", "X-Backend", other, "Referer", "http://x/?a=" + url));
            Map<String, Object> entry = last(app);
            String kept = LynJson.stringify(entry);
            eq("/api/" + way, entry.get("path"), "the request");
            for (String secret : new String[] { "S3cr", "et@1", "app:pw", ":pw@" }) hasNot(kept, secret, way);
            has(kept, "redis://" + T + "@host", way + ": the rest of the address stays");
        }

        // A password that a cut goes through is taken out before it
        String filler = Java8.repeat("x", 1010);
        stderr(() -> send(app, "127.0.0.1", "/api/json", map("note", filler + " " + url, "password", "very-long-pass-word", "said", filler + "a very-long-pass-word")));
        String kept = LynJson.stringify(last(app));
        hasNot(kept, "S3cr", "half an address");
        hasNot(kept, "very-", "half a password of the same request");
    }

    /** A number given as a secret is hidden where the statement binds it as a number. */
    private static void numbers() throws Exception {
        LynApp app = app("ui/api/pin.lynj", "@Route(value = \"/api/pin\", methods = {\"POST\"})\npublic String pin(LynRequest req) {\n"
            + "  LynDb.connection().query(\"SELECT ? AS a, ? AS b, ? AS c\", java.util.Arrays.<Object>asList(req.jsonMap().get(\"token\"), 7, 482913.0));\n  return \"\"; }");
        LynDb.connect(folder().resolve("app.sqlite").toString());
        eq(200, send(app, "127.0.0.1", "/api/pin", map("token", 482913, "count", 7)).status, "the request");
        Map<String, Object> entry = last(app);
        List<Map<String, Object>> queries = list(entry, "queries");
        eq(LynJson.stringify(Arrays.<Object>asList(T, 7, T)), LynJson.stringify(queries.get(queries.size() - 1).get("bindings")), "what the statement was given");
        hasNot(LynJson.stringify(entry), "482913", "nor anywhere else");
    }

    private static void longStatements() {
        Set<String> none = Collections.emptySet();
        String edge = Java8.repeat("x", 99_990) + " redis://:S3cr/et@1@host";
        String shown = Profiler.sql(edge, none);
        hasNot(shown, "S3cr", "cut after the password is out");
        has(shown, "… (cut at 100,000 characters)", "and it says that it was cut");
        eq("SELECT 1", Profiler.sql("SELECT 1", none), "a short one is as it is");
        String wide = Java8.repeat("\uD83D\uDE00", 100_000);
        eq(wide, Profiler.sql(wide, none), "characters are counted, not halves of them");
        ok(Profiler.sql(wide + "x", none).startsWith(wide + "…"), "and none is cut in two");
    }
}
