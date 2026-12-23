package dev.lyn;

import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.service.LynService;
import dev.lyn.studio.Mask;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.util.*;

import static dev.lyn.TestKit.*;

/** Whom Studio answers, which of several mistakes it names, and what it hides. */
public final class StudioChecksTest {
    private StudioChecksTest() {}

    public static int runAll() throws Exception {
        return run(StudioChecksTest::byIpAddress, StudioChecksTest::whichMistake, StudioChecksTest::mailInProduction, StudioChecksTest::addressesInSettings,
            StudioChecksTest::guardedPages, StudioChecksTest::checkedWithoutHotReload);
    }

    private static final String HOME = "public LynNode Home() { return (<h1>Home</h1>); }";

    /** A name can be pointed at this computer by another site (DNS rebinding); an address can't. */
    private static void byIpAddress() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME);
        for (String host : new String[] { "192.168.1.20:8080", "10.0.0.7", "[fe80::1]:8080", "localhost:8080", "shop.localhost", "127.0.0.1" }) {
            eq(200, get(app, "/_lyn/studio/api/overview", "Host", host).status, host);
            eq(200, get(app, "/_lyn/studio", "Host", host).status, host + ", the page");
        }
        for (String host : new String[] { "shop.example:8080", "1.2.3.4.example", "192.168.1", "fe80.example" }) {
            LynResponse res = get(app, "/_lyn/studio/api/overview", "Host", host);
            eq(403, res.status, host);
            has(res.body(), "only to localhost, *.localhost, an IP address and the names you allow", host);
        }
        eq(403, send(app, "192.168.1.9", "/_lyn/studio/api/overview", null, "Host", "192.168.1.20:8080").status, "but only a visitor at this computer");
    }

    private static void whichMistake() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME);
        for (Object body : new Object[] { map(), map("sql", ""), map("sql", Java8.listOf("x")), map("sql", "DROP TABLE a"), map("sql", "SELECT 1", "allowWrite", "x") }) {
            refused(app, "db/query", body, 400, "Database is not connected");
        }
        refused(app, "db/query", map("connection", "other", "sql", Java8.listOf()), 404, "No connection is called \"other\"");
        LynDb.connect(folder().resolve("app.sqlite").toString());
        refused(app, "db/query", map("sql", Java8.listOf("x")), 422, "\"sql\" must be text");
        for (String queue : new String[] { "", "default", "other" }) {
            refused(app, "queue/work", map("queue", queue, "maxJobs", "many"), 422, "\"maxJobs\" must be a whole number");
            eq(0, studioOk(app, "queue/work", map("queue", queue, "maxJobs", 5)).get("processed"), "queue " + queue);
        }
    }

    private static void mailInProduction() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME).studio(req -> true);
        eq(200, studio(app, "mail", null).status, "in development");
        LynEnv.set("APP_ENV", "production");
        for (Object[] call : new Object[][] { { "mail", null }, { "mail/message?id=1", null }, { "mail/clear", map() } }) refused(app, (String) call[0], call[1], 404, "Unknown studio endpoint");
        hasNot(String.valueOf(studioOk(app, "overview", null).get("features")), "activity.mail", "and the page doesn't offer it");
        eq(200, studio(app, "schedules", null).status, "the rest is there");
        LynEnv.clear();
        app.config().dev = false;
        refused(app, "mail", null, 404, "Unknown studio endpoint");
    }

    /** A password may have a slash or an @ in it, and an address may have no scheme. */
    private static void addressesInSettings() throws Exception {
        Path dir = project(".env", "CACHE_AT=redis://:S3cr/et@1@cache.internal:6379\nBACKEND=app:pw-one@host\nJDBC=jdbc:postgresql://db/x?user=a&password=pw-two\nREGION=eu\nAPI_KEY=eu-west-99\nNOTE=eu-west-99 is ours\n",
            "ui/pages/index.lynj", HOME);
        LynEnv.load(dir.resolve(".env"));
        LynApp app = open(dir);
        LynService.register("billing", "http://app:S3cr/et@1@billing.internal", "x");
        Map<String, Object> env = new HashMap<>();
        for (Map<String, Object> v : list(studioOk(app, "overview", null), "env")) env.put((String) v.get("key"), v.get("value") + " " + v.get("masked"));
        eq("redis://" + Mask.TEXT + "@cache.internal:6379 true", env.get("CACHE_AT"), "with a slash and an @ in it");
        eq(Mask.TEXT + "@host true", env.get("BACKEND"), "without a scheme");
        eq("jdbc:postgresql://db/x?user=a&password=" + Mask.TEXT + " true", env.get("JDBC"), "as a parameter");
        eq("eu false", env.get("REGION"), "nothing to hide");
        eq("eu-west-99 is ours false", env.get("NOTE"), "the value of another setting isn't a password here");
        String services = LynJson.stringify(studioOk(app, "services", null));
        has(services, "http://" + Mask.TEXT + "@billing.internal", "a service's address");
        hasNot(services, "S3cr", "a service's address");
        LynService.reset();
        eq(null, Mask.credentials(null), "nothing");
    }

    private static void guardedPages() throws Exception {
        LynApp app = app("ui/pages/index.lynj", HOME, "ui/pages/open/index.lynj", HOME.replace("Home", "Open"),
            "ui/pages/open/layout.lynj", "public LynNode OpenLayout(LynNode children) { return (<div>{children}</div>); }",
            "ui/pages/mine/index.lynj", HOME.replace("Home", "Mine"), "ui/pages/mine/layout.lynj", "@Auth\npublic LynNode MineLayout(LynNode children) { return (<div>{children}</div>); }",
            "ui/pages/orders/index.lynj", HOME.replace("Home", "Orders"), "ui/pages/orders/layout.lynj", "@Permission(\"orders.view\")\npublic LynNode OrdersLayout(LynNode children) { return (<div>{children}</div>); }",
            "ui/pages/own.lynj", "@Permission(\"own\")\n" + HOME.replace("Home", "Own"));
        Map<String, Object> guarded = new TreeMap<>();
        for (Map<String, Object> r : list(studioOk(app, "middlewares", null), "routes")) guarded.put((String) r.get("target"), r.get("protected"));
        eq("{/=false, /mine=true, /open=false, /orders=true, /own=true}", guarded.toString(), "a layout's guard covers its pages");
    }

    /** With hot reload off the project isn't compiled again by itself, but what Diagnostics says must be about the files as they are. */
    private static void checkedWithoutHotReload() throws Exception {
        Path dir = project("lyn.json", "{\"dev\": false}", "ui/pages/index.lynj", HOME);
        LynApp app = open(dir);
        eq("[]", LynJson.stringify(app.project().check().diagnostics()), "all is well");
        write(dir, "ui/pages/index.lynj", "public LynNode Home() {\n  int stock = \"many\";\n  return (<h1>Home</h1>);\n}");
        List<Map<String, Object>> problems = app.project().check().diagnostics();
        eq("2 error", problems.get(0).get("line") + " " + problems.get(0).get("severity"), "the line of the mistake: " + problems);
        eq(200, get(app, "/").status, "the app goes on with the last good build");
    }
}
