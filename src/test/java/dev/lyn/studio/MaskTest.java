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

    public static int runAll() throws Exception { return run(MaskTest::addresses, MaskTest::settings, MaskTest::recorded, MaskTest::numbers, MaskTest::longStatements, MaskTest::addressesInAddresses); }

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

    /** An address in an address keeps its secret too, encoded once or several times. */
    private static void addressesInAddresses() throws Exception {
        eq("/a?page=1#token=x", Mask.url("/a?page=1#token=x"), "only a query");
        eq("/a?api_key=" + T + "&x=1&reset%5Ftoken=" + T, Mask.url("/a?api_key=1&x=1&reset%5Ftoken=2"), "names that say it");
        eq("/a?token=&b", Mask.url("/a?token=&b"), "nothing to hide");
        String[] secret = { "/x?token=abc", "%2Fx%3Ftoken%3Dabc", "%252Fx%253Fa%253D1%2526token%253Dabc", "/x?a=1%26token=abc", "%2525252525252Fx" };
        String[] plain = { "/x?page=2", "%2Fx%3Fpage%3D2", "100%25", "a%", "a%zz", "%2Ftoken%3Dabc", "/x?token=", "a+b" };
        for (String next : secret) eq("/login?next=" + T + "&b=2", Mask.url("/login?next=" + next + "&b=2"), next);
        for (String next : plain) eq("/login?next=" + next + "&b=2", Mask.url("/login?next=" + next + "&b=2"), next);

        // In what the profiler keeps: the address, headers, a form's fields, JSON, and an answer
        LynApp app = app("ui/api/in.lynj", "@Route(value = \"/api/in\", methods = {\"GET\", \"POST\"})\npublic LynResponse in(LynRequest req) { return LynResponse.text(\"see /login?next=/reset?token=abc5678 now\", 200); }");
        for (int i = 0; i < 3; i++) {
            String next = new String[] { "/reset?token=abc5678", "%2Freset%3Ftoken%3Dabc5678", "%252Freset%253Ftoken%253Dabc5678" }[i];
            send(app, "127.0.0.1", "/api/in?next=" + next, map("next", next, "in", map("url", "https://x.example/login?next=" + next)), "Referer", "http://localhost/login?next=" + next);
            String kept = LynJson.stringify(last(app));
            hasNot(kept, "abc5678", next);
            has(kept, "/login?next=" + T, "the rest stays");
            send(app, "127.0.0.1", "/api/in", "a=1&next=" + next, "Content-Type", "application/x-www-form-urlencoded");
            hasNot(LynJson.stringify(last(app)), "abc5678", "a form: " + next);
        }
        send(app, "127.0.0.1", "/api/in?next=/shop?page=2", null, "Referer", "http://localhost/shop?next=%2Fshop%3Fpage%3D2");
        has(LynJson.stringify(last(app)), "/shop?page=2", "an address without one stays");
    }
}
