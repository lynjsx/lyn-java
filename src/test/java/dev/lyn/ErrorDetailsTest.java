package dev.lyn;

import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;

import java.util.*;

import static dev.lyn.TestKit.*;

/** What an error tells (class, message, file, line, SQL) reaches a browser only on the developer's computer; passwords never do. */
public final class ErrorDetailsTest {
    private ErrorDetailsTest() {}

    public static int runAll() throws Exception {
        return run(ErrorDetailsTest::everyWay, ErrorDetailsTest::inProduction, ErrorDetailsTest::theAppsOwnErrors, ErrorDetailsTest::thatDoesntCompile,
            ErrorDetailsTest::jobs);
    }

    private static final String DOTS = dev.lyn.studio.Mask.TEXT;
    private static final String BROKEN = "\n  if (true) { throw new IllegalStateException(\"no table orders at redis://:S3cr/et@1@db.example <b>\"); }\n";

    private static LynApp broken() throws Exception {
        return app(
            "ui/pages/index.lynj", "public LynNode Home() {" + BROKEN + "  return (<h1>Home</h1>);\n}",
            "ui/pages/shop.lynj", "public LynNode Shop() { return (<button onClick={() -> { buy(); told(); }}>Buy</button>); }\n"
                + "public String buy() {" + BROKEN + "  return \"bought\";\n}\n"
                + "public String told() { throw new dev.lyn.LynErrors.HttpError(\"Sold out\", 409); }\n",
            "ui/api/orders.lynj", "@Route(\"/api/orders\")\npublic String orders() {" + BROKEN + "  return \"\";\n}\n"
                + "@Admin(group = \"Ops\")\npublic String sweep() {" + BROKEN + "  return \"\";\n}\n");
    }

    private static final class Way {
        final String name, url, file, status;
        final Object body;
        Way(String name, String url, Object body, String file, int status) { this.name = name; this.url = url; this.body = body; this.file = file; this.status = String.valueOf(status); }
    }

    private static final List<Way> WAYS = Arrays.asList(
        new Way("page", "/", null, "ui/pages/index.lynj:2", 500),
        new Way("server function", "/_lyn/rpc", map("fn", "buy", "args", new ArrayList<>()), "ui/pages/shop.lynj:3", 500),
        new Way("batch", "/_lyn/rpc", map("batch", Collections.singletonList(map("fn", "buy", "args", new ArrayList<>()))), "ui/pages/shop.lynj:3", 200),
        new Way("endpoint", "/api/orders", null, "ui/api/orders.lynj:3", 500));

    private static LynResponse from(LynApp app, String peer, Way way, String... more) {
        List<String> headers = new ArrayList<>(Arrays.asList(more));
        headers.addAll(Arrays.asList("X-Lyn-Rpc", "1", "Accept", way.name.equals("endpoint") ? "application/json" : "text/html"));
        return send(app, peer, way.url, way.body, headers.toArray(new String[0]));
    }

    private static void tellsNothing(LynApp app, String peer, Way way, String... headers) throws Exception {
        LynResponse[] res = { null };
        String log = stderr(() -> res[0] = from(app, peer, way, headers)), body = res[0].body(), who = way.name + " for " + peer + Arrays.toString(headers);
        eq(way.status, "" + res[0].status, who);
        for (String detail : new String[] { "no table", "S3cr", "db.example", "IllegalState", ".lynj", "throw new" }) hasNot(body, detail, who);
        ok(body.toLowerCase(Locale.ROOT).contains("internal server error"), who + " says so: " + body);
        has(log, "no table orders", who + ": the terminal has it");
        has(log, way.file, who + ": with its line");
    }

    private static void everyWay() throws Exception {
        LynApp app = broken();
        app.config().trustedProxies = Collections.singletonList("127.0.0.1"); // (which says nothing about who may see errors)
        for (Way way : WAYS) {
            LynResponse[] res = { null };
            String log = stderr(() -> res[0] = from(app, "127.0.0.1", way)), body = res[0].body();
            eq(way.status, "" + res[0].status, way.name);
            has(body, "no table orders at redis://" + DOTS + "@db.example", way.name + " tells the developer");
            has(body, way.file, way.name + " with its line");
            hasNot(body, "S3cr", way.name + " without the password");
            has(log, way.file, way.name + ": the terminal has it too");
            tellsNothing(app, "192.0.2.7", way);
            tellsNothing(app, "127.0.0.1", way, "X-Forwarded-For", "192.0.2.7");
            tellsNothing(app, "192.0.2.7", way, "X-Forwarded-For", "127.0.0.1");
        }
        LynResponse mine = from(app, "127.0.0.1", WAYS.get(0)), other = from(app, "192.0.2.7", WAYS.get(0));
        for (LynResponse page : new LynResponse[] { mine, other }) has(page.body(), "<title>Lyn error</title>", "the page that hot reloading shows over an open one");
        has(mine.body(), "&lt;b&gt;", "escaped");
        has(mine.body(), "\n    at ui/pages/index.lynj:2", "on a line of its own");
        has(other.body(), "The details are in the terminal of the development server, and in a browser on the developer", "where to look");
        ok(other.body().matches("(?s).*\\(ref [0-9a-f]+\\).*"), "and what to look for: " + other.body());

        // The Admin Console, whose guard lets somebody from elsewhere in
        dev.lyn.admin.AdminPanel open = new dev.lyn.admin.AdminPanel(app.project(), new dev.lyn.admin.AdminPanel.Config().guard(req -> true));
        String invoke = LynJson.stringify(map("id", "admin_rpc:sweep", "args", map()));
        for (String peer : new String[] { "127.0.0.1", "192.0.2.7" }) {
            LynResponse[] res = { null };
            String log = stderr(() -> res[0] = open.handle(request(peer, "/_lyn/admin/api/invoke", invoke)));
            eq(500, res[0].status, "admin function for " + peer);
            has(log, "no table orders", "the terminal has it");
            eq(peer.equals("127.0.0.1") ? "no table orders at redis://" + DOTS + "@db.example <b>" : "Internal Server Error", LynJson.parseObject(res[0].body()).get("error"), "admin function for " + peer);
        }
    }

    static dev.lyn.http.LynRequest request(String peer, String path, String body) throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Host", "localhost:8080");
        h.put("Content-Type", "application/json");
        h.put("X-Lyn-Admin", "1");
        return new dev.lyn.http.LynRequest(body == null ? "GET" : "POST", path, "", h, body == null ? null : body.getBytes("UTF-8"), peer);
    }

    private static void inProduction() throws Exception {
        LynApp app = broken();
        dev.lyn.env.LynEnv.set("APP_ENV", "production");
        for (Way way : WAYS) tellsNothing(app, "127.0.0.1", way);
        hasNot(from(app, "127.0.0.1", WAYS.get(0)).body(), "development server", "nothing about one");
        dev.lyn.env.LynEnv.clear();
        app.config().dev = false;
        for (Way way : WAYS) tellsNothing(app, "127.0.0.1", way);
    }

    private static void theAppsOwnErrors() throws Exception {
        LynApp app = broken();
        for (String peer : new String[] { "127.0.0.1", "192.0.2.7" }) {
            LynResponse res = send(app, peer, "/_lyn/rpc", map("fn", "told", "args", new ArrayList<>()), "X-Lyn-Rpc", "1");
            eq("409 Sold out", res.status + " " + LynJson.parseObject(res.body()).get("error"), "for " + peer);
        }
    }

    private static void thatDoesntCompile() throws Exception {
        java.nio.file.Path dir = project("ui/pages/index.lynj", "public LynNode Home() { return (<h1>Home</h1>); }");
        LynApp app = open(dir);
        write(dir, "ui/pages/index.lynj", "public LynNode Home() {\n  int stock = \"many\";\n  return (<h1>Home</h1>);\n}");
        String[] page = new String[2];
        String log = stderr(() -> {
            page[0] = get(app, "/", "Accept", "text/html").body();
            page[1] = send(app, "192.0.2.7", "/", null, "Accept", "text/html").body();
        });
        String mine = page[0], other = page[1];
        has(log, "index.lynj:2", "the terminal has it");
        has(mine, "incompatible types", "the developer sees what is wrong");
        has(mine, "index.lynj", "the developer sees the file");
        hasNot(other, "index.lynj", "nobody else");
        hasNot(other, "stock", "nor the source");
    }

    private static void jobs() throws Exception {
        LynQueue.define("report", 1, (payload, job) -> { throw new IllegalStateException("no table orders at redis://:S3cr/et@1@db.example"); });
        LiveHub hub = LiveHub.global();
        String id = LynQueue.dispatch("report", map());
        String log = stderr(LynQueue::workNext);
        has(log, "job " + id + " (report) failed, attempt 1 of 1\n  java.lang.IllegalStateException: no table orders", "the terminal has it");
        for (Map<String, Object> e : hub.since(0, Collections.singletonList("job:" + id))) {
            hasNot(String.valueOf(e.get("payload")), "no table", "an event that goes to every browser");
        }
        eq("Failed The job failed", LynQueue.progress(id).get("message") + " " + LynQueue.progress(id).get("error"), "without a request, as in a command");
        has(String.valueOf(LynQueue.failedJobs().get(0).get("error")), "no table orders", "the failed jobs have it");
        LynApp app = app("ui/api/job.lynj", "@Route(\"/api/job\")\npublic Map<String, Object> job(String id) { return dev.lyn.queue.LynQueue.progress(id); }\n"
            + "@Route(\"/api/jobs\")\npublic Map<String, Object> jobs() { return dev.lyn.queue.LynQueue.stats(); }\n");
        for (String who : new String[] { "127.0.0.1", "192.0.2.7" }) {
            Map<String, Object> seen = LynJson.parseObject(send(app, who, "/api/job?id=" + id, null).body());
            eq("Failed The job failed", seen.get("message") + " " + seen.get("error"), who);
            hasNot(send(app, who, "/api/jobs", null).body(), "no table", "all jobs: " + who);
        }
        LynQueue.define("polite", 1, (payload, job) -> { throw new LynErrors.HttpError("The file has no rows", 422); });
        LynQueue.define("strict", 1, (payload, job) -> { throw new LynErrors.ValidationError(map("email", "The email is missing")); });
        for (String[] said : new String[][] { { "polite", "The file has no rows" }, { "strict", "The email is missing" } }) {
            String job = LynQueue.dispatch(said[0], map());
            stderr(LynQueue::workNext);
            eq("Failed: " + said[1] + " " + said[1], LynQueue.progress(job).get("message") + " " + LynQueue.progress(job).get("error"), "written for visitors");
        }
        dev.lyn.env.LynEnv.set("APP_ENV", "production");
        eq("The job failed", LynQueue.progress(id).get("error"), "in production");
    }
}
