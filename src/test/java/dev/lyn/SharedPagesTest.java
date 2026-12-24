package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.cache.LynCache;
import dev.lyn.runtime.LynContext;
import dev.lyn.db.LynDb;
import dev.lyn.env.LynEnv;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynRequest;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;
import dev.lyn.mail.LynMail;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.service.LynService;
import dev.lyn.studio.Activity;
import dev.lyn.ui.RemoteRegistry;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * The pages of Studio and the Admin Console with what lyn-java really answers, for an app with something in every section
 * and for one with nothing. The scripts in test/pages are lyn-php's, unchanged (its tests/js): smoke.js opens every view,
 * pages.js, access.js and activity.js use them as a person does. They run in the small DOM of dom.js; the cases of
 * activity.js once more in jsdom, which reads and writes HTML as a browser does ({@code npm ci --ignore-scripts}; CI has it).
 */
@SuppressWarnings("unchecked")
public final class SharedPagesTest {
    private static int assertions = 0;
    private static final Path SCRIPTS = Paths.get("test/pages").toAbsolutePath(), PAGES = Paths.get("src/main/resources/dev/lyn/studio/ui").toAbsolutePath();
    private static final String COMMIT = Java8.repeat("a1b2c3d4", 5), BADGE = "components/Feedback/StatusBadge";

    private SharedPagesTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        reset();
        try {
            Path answers = Files.createTempDirectory("lynj-pages-");
            smoke(answers.resolve("nothing.json"), ofNothing(null), 18);
            Path empty = answers.resolve("empty.sqlite");
            Files.createFile(empty);
            smoke(answers.resolve("empty.json"), ofNothing(empty), 18);
            eq(0L, Files.size(empty), "reading everything wrote nothing to the database");
            try (java.util.stream.Stream<Path> all = Files.list(answers)) { eq(3L, all.count(), "nor beside it"); }

            Map<String, Object> full = answers();
            smoke(answers.resolve("answers.json"), full, 60);
            ok(!LynJson.stringify(full).contains("S3cr"), "no answer has the password");
            Path like = answers.resolve("like.json");
            Java8.writeString(like, LynJson.stringify(asPhpHasIt(full)));
            List<String> activity = cases("activity.js"), all = new ArrayList<>(activity);
            all.addAll(cases("pages.js"));
            all.addAll(cases("access.js"));
            pages(like, null, all);
            if (Files.isDirectory(Paths.get("node_modules/jsdom"))) {
                pages(like, "activity", activity);
            } else {
                ok(System.getenv("CI") == null, "CI has jsdom (npm ci --ignore-scripts)");
                System.err.println("[SharedPagesTest] without jsdom: npm ci --ignore-scripts");
            }
            Map<String, Object> broken = (Map<String, Object>) copy(full);
            ((Map<String, Object>) broken.get("studio")).remove("mail");
            Path file = answers.resolve("broken.json");
            Java8.writeString(file, LynJson.stringify(broken));
            String[] said = node(null, "smoke.js", file.toString(), PAGES.toString());
            ok(said[0].equals("1") && said[1].contains("studio activity/mail: there is no answer for mail"), "it does find what is wrong: " + said[1]);
        } finally {
            reset();
        }
        return assertions;
    }

    private static void reset() {
        AdminRegistry.reset();
        AdminGroups.reset();
        Permissions.reset();
        LynAuth.reset();
        LynDb.reset();
        LynCache.reset();
        LynQueue.reset();
        LynService.reset();
        LynMail.reset();
        LiveHub.resetGlobal();
        LynSchedule.reset();
        Activity.keepIn(null);
        LynContext.reset();
        LynEnv.clear();
        RemoteRegistry.setFetcher(null);
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    // ------------------------------------------------------------------------------------------------ The scripts

    private static String[] node(String dom, String script, String... args) throws Exception {
        List<String> command = new ArrayList<>(Arrays.asList("node", SCRIPTS.resolve(script).toString()));
        command.addAll(Arrays.asList(args));
        ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
        if (dom != null) pb.environment().put("LYN_TEST_DOM", dom);
        Process p = pb.start();
        String said = new String(Java8.readAllBytes(p.getInputStream()), StandardCharsets.UTF_8);
        return new String[] { String.valueOf(p.waitFor()), said };
    }

    private static void smoke(Path file, Map<String, Object> answers, int atLeast) throws Exception {
        Java8.writeString(file, LynJson.stringify(answers));
        String[] said = node(null, "smoke.js", file.toString(), PAGES.toString());
        ok(said[0].equals("0") && said[1].contains(" views, nothing wrong"), file.getFileName() + ": " + said[1]);
        ok(Integer.parseInt(said[1].trim().split(" ")[0]) >= atLeast, "it opened them: " + said[1]);
    }

    private static List<String> cases(String script) throws Exception {
        List<String> names = new ArrayList<>();
        Matcher m = Pattern.compile("(?m)^ {2,4}async (\\w+)\\(\\) \\{$").matcher(Java8.readString(SCRIPTS.resolve(script)));
        while (m.find()) names.add(m.group(1));
        ok(names.size() > 10, script + " has cases");
        return names;
    }

    private static void pages(Path answers, String only, List<String> names) throws Exception {
        String[] said = only == null ? node(null, "pages.js", PAGES.toString(), answers.toString()) : node("./jsdom.js", "pages.js", PAGES.toString(), answers.toString(), only);
        Set<String> seen = new TreeSet<>(), wrong = new LinkedHashSet<>();
        for (String line : said[1].trim().split("\n")) {
            Map<String, Object> one;
            try { one = LynJson.parseObject(line); } catch (IllegalArgumentException e) { throw new AssertionError("pages.js: " + said[1]); }
            assertions++;
            seen.add(String.valueOf(one.get("name")));
            if (!Boolean.TRUE.equals(one.get("ok"))) wrong.add(one.get("name") + ": " + one.get("message"));
        }
        ok(wrong.isEmpty(), (only == null ? "in the small DOM" : "in jsdom") + ":\n" + String.join("\n", wrong));
        eq(new TreeSet<>(names), seen, "every case ran");
    }

    // ------------------------------------------------------------------------------------------------ The answers

    private static String signedIn;

    private static Map<String, Object> ask(LynApp app, String side, String action, Object body, String... headers) {
        Map<String, String> h = new LinkedHashMap<>(Java8.stringMap("Host", "localhost:8080", side.equals("studio") ? "X-Lyn-Studio" : "X-Lyn-Admin", "1",
            "Sec-Fetch-Site", "same-origin", "Content-Type", "application/json"));
        for (int i = 0; i < headers.length; i += 2) h.put(headers[i], headers[i + 1]);
        int q = action.indexOf('?');
        LynResponse res = app.handle(new LynRequest(body == null ? "GET" : "POST", "/_lyn/" + side + "/api/" + (q < 0 ? action : action.substring(0, q)), q < 0 ? "" : action.substring(q + 1), h,
            body == null ? null : LynJson.stringify(body).getBytes(StandardCharsets.UTF_8), "127.0.0.1"));
        eq(200, res.status, action + ": " + res.body());
        if (action.equals("dev-login")) signedIn = res.header("Set-Cookie").split(";")[0];
        return LynJson.parseObject(res.body());
    }

    private static Path project(String... files) throws Exception {
        Path dir = Files.createTempDirectory("lynj-pages-app-").toRealPath();
        for (int i = 0; i < files.length; i += 2) {
            Path p = dir.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return dir;
    }

    private static Map<String, Object> ofNothing(Path database) throws Exception {
        reset();
        LynApp app = LynApp.fromDir(project("lyn.json", "{\"name\":\"Empty\",\"sources\":{\"ui\":\"\"}}"));
        if (database != null) LynDb.connect(database.toString());
        RemoteRegistry.setFetcher(url -> url.endsWith("/registry.json") ? new RemoteRegistry.Answer(200, "{\"components\":[]}") : gitHub(url));
        Map<String, Object> studio = new LinkedHashMap<>(), admin = new LinkedHashMap<>();
        for (String a : new String[] { "overview", "routes", "graph", "services", "middlewares", "impersonation", "db/connections", "db/tables", "migrations", "queue", "live", "schedules", "mail", "cache",
            "profiler", "ui/catalog", "ui/remote?repo=lynjsx/java-components&branch=main", "diagnostics" }) studio.put(a, ask(app, "studio", a, null));
        for (String a : new String[] { "schema", "docs", "rbac" }) admin.put(a, ask(app, "admin", a, null));
        app.project().close();
        reset();
        return Java8.linkedMap("studio", studio, "admin", admin);
    }

    /** What GitHub has: a library with one component, its demo, docs and picture. */
    private static RemoteRegistry.Answer gitHub(String url) {
        if (url.startsWith("https://api.github.com/repos/")) return new RemoteRegistry.Answer(200, "{\"sha\":\"" + COMMIT + "\"}");
        String[][] files = {
            { "/registry.json", LynJson.stringify(Java8.linkedMap("components", Java8.listOf(Java8.linkedMap("name", "StatusBadge", "version", "1.1.0", "category", "Feedback", "author", "Jane Dev",
                "website", "https://janedev.example", "contributedAt", "2026-12-10", "description", "A small pill", "tags", Java8.listOf("badge", "status"), "file", BADGE + "/component/StatusBadge.lynj",
                "demo", BADGE + "/demo/Demo.lynj", "docs", BADGE + "/docs/README.md", "faq", BADGE + "/faq/FAQ.md", "image", BADGE + "/preview.png")))) },
            { "/component/StatusBadge.lynj", "public LynNode StatusBadge(String label) { return (<span>{label}</span>); }\n" },
            { "/demo/Demo.lynj", "// (the cases look for this: function Demo)\npublic LynNode Demo() { return (<StatusBadge label=\"Online\" />); }\n" },
            { "/docs/README.md", "# StatusBadge\n\nA **pill**.\n" },
            { "/faq/FAQ.md", "## Why?\n\nBecause.\n" },
        };
        for (String[] f : files) if (url.endsWith(f[0])) return new RemoteRegistry.Answer(200, f[1]);
        return new RemoteRegistry.Answer(404, "404: Not Found");
    }

    private static LynApp shop() throws Exception {
        // A job that waits, one that failed, one that says how far it is
        LynQueue.define("fails", 1, (payload, job) -> { throw new IllegalStateException("No paper"); });
        LynQueue.define("counts", (payload, job) -> { job.progress(50, "Half"); return null; });
        LynQueue.define("waits", (payload, job) -> null);
        LynQueue.dispatch("fails", Java8.<String, Object>linkedMap("n", 1));
        LynQueue.dispatch("counts", Java8.<String, Object>linkedMap("n", 2));
        LynQueue.workAll();
        LynQueue.dispatch("waits", Java8.<String, Object>linkedMap("n", 3), 3600);
        LiveHub.resetGlobal(); // (the app's, which is told of jobs too)

        LynApp app = LynApp.fromDir(project("lyn.json", "{\"name\":\"Shop\",\"sources\":{\"ui\":\"\"},\"navigation\":\"mpa\"}",
            ".env", "APP_NAME=Shop\nAPP_SECRET=0123456789abcdef0123456789abcdef\n",
            "app/AppSetup.java", String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.*; import dev.lyn.http.*; import dev.lyn.util.*;",
                "public class AppSetup {",
                "  public static void configure(LynApp app) {",
                "    AdminGroups.group(\"Cards\", \"tasks\", 1, \"Every card\");",
                "    AdminRegistry.register(AdminRegistry.item(\"rebuild\", args -> Java8.linkedMap(\"ok\", true)).group(\"Maintenance\").title(\"Rebuild the index\"));",
                "    app.use((req, next) -> next.apply(req));",
                "  }",
                "}"),
            "ui/pages/layout.lynj", "public LynNode Layout(LynNode children) { List<String> cart = context(\"cart\", listOf()); return (<main><span>{cart.size()}</span>{children}</main>); }",
            "ui/pages/index.lynj", "public LynNode Index() { List<String> cart = context(\"cart\", listOf()); return (<section><b>{cart.size()}</b><Card title=\"Cart\" count={2}><Add /></Card></section>); }",
            "ui/components/Card.lynj", String.join("\n",
                "public LynNode Card(String title, int count = 0, LynNode children) {",
                "  Object locale = LynContext.get(\"locale\", \"en\");",
                "  return (<div lang={locale} permission=\"cards.view\"><h2>{title}</h2>{children}</div>);",
                "}",
                "public LynNode Add() { return (<button onClick={() -> { save_card(\"x\"); }}>Add</button>); }",
                "@Auth(\"admin\")",
                "@Admin(group = \"Cards\", type = Admin.ACTION, title = \"Save a card\", confirm = \"Sure?\", danger = true)",
                "public String save_card(String title, int copies = 1) { return title + copies; }"),
            "ui/api/cards.lynj", String.join("\n",
                "@Admin(group = \"Cards\", type = Admin.TABLE, title = \"All cards\", columns = {\"title\", \"n\"},",
                "  fields = { @Admin.Field(name = \"status\", label = \"Status\", input = \"select\", options = {\"open=Open\", \"done=Done\"}, help = \"Which ones\", placeholder = \"any\") })",
                "@Route(\"/api/cards\")",
                "@Auth",
                "public Map<String, Object> cards(String status = \"open\", int page = 1) { return mapOf(\"items\", listOf(mapOf(\"id\", 1, \"title\", \"One\", \"n\", 5), mapOf(\"id\", 2, \"title\", \"Two\", \"n\", 7))); }",
                "@Admin(group = \"Cards\", type = Admin.IMPORT, title = \"Import cards\", columns = {\"title\", \"n\"})",
                "@Route(value = \"/api/cards/import\", methods = {\"POST\"})",
                "public Map<String, Object> import_cards(UploadedFile file, boolean dryRun = false) { return mapOf(\"imported\", 0); }",
                "@Admin(group = \"Reports\", type = Admin.STATS, title = \"Numbers\", icon = \"chart\", groupOrder = 3)",
                "public Map<String, Object> card_numbers() { return mapOf(\"cards\", 2, \"open\", true); }"),
            "database/migrations/M001_create_notes.java", String.join("\n",
                "package dev.lyn.compiled;",
                "import dev.lyn.db.LynDb;",
                "public class M001_create_notes implements LynDb.Migration {",
                "  public void up(LynDb.Conn db) { LynDb.Schema.create(db, \"notes\", t -> t.id()); }",
                "  public void down(LynDb.Conn db) { LynDb.Schema.drop(db, \"notes\"); }",
                "}")));
        LynDb.connect(app.config().root.resolve("shop.sqlite").toString());
        LynDb.connection().execute("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT, email TEXT, role TEXT, password TEXT)");
        String[][] people = { { "Ada", "admin" }, { "Bob", "editor" }, { "Cy", "viewer" } };
        for (int i = 0; i < 3; i++) LynDb.table("users").insert(Java8.linkedMap("id", i + 1, "name", people[i][0], "email", people[i][0].toLowerCase(Locale.ROOT) + "@example.com", "role", people[i][1], "password", "x"));
        LynAuth.defineGate("admin", u -> "admin".equals(((Map<String, Object>) u).get("role")));
        LynService.register("billing", "http://127.0.0.1:9", "a secret of more than thirty-two characters");
        LynCache.put("cards.all", Java8.listOf(1, 2), 60);
        LynCache.put("cards.kept", Java8.listOf(1), null);

        // Roles, a group and a permission of its own
        Permissions.saveCustomPermission("cards.print", "Print cards", "Cards", "On paper");
        int role = ((Number) Permissions.createRole("Editors", null, "Who edit", Java8.listOf("cards.view", "cards.print")).get("id")).intValue();
        Permissions.createUserGroup("Desk", null, "The desk", Java8.listOf(role), Java8.listOf("2"));

        // Events, tasks that ran, failed and can't run, and mail
        LiveHub hub = app.project().liveHub();
        hub.allow("orders", "orders:*");
        hub.notify("orders", Java8.linkedMap("id", 1, "note", "</script>"));
        hub.notify("job:17", null);
        new Activity(app.config().cacheDir).renew();
        Activity.keepIn(app.config().cacheDir);
        LynSchedule.cron("clean-up", "0 3 * * *", () -> { });
        LynSchedule.cron("report", "0 0 31 2 *", () -> { throw new IllegalStateException("No space left"); });
        LynSchedule.cron("odd", "not a cron", () -> { });
        for (LynSchedule.Task t : LynSchedule.tasks().subList(0, 2)) {
            try { LynSchedule.runNow(t); } catch (IllegalStateException noted) { /* that is its last run */ }
        }
        LynMail.use(new LynMail.ArrayDriver());
        LynMail.deliver("ann@example.com", "Shop <shop@example.com>", "Your order",
            "<h1>Hello</h1><p><a href=\"https://shop.example/reset?token=abc\">Choose a new password</a></p>", "It is on its way");
        LynMail.use(m -> { throw new IllegalStateException("smtp://app:S3cr/et@1@mail.example.com doesn't answer"); });
        try { LynMail.deliver("eve@example.com", "shop@example.com", "", null, "Hi"); } catch (IllegalStateException noted) { /* kept as failed */ }
        RemoteRegistry.setFetcher(SharedPagesTest::gitHub);

        // Requests for the profiler: a page, a server function and one that is refused
        Map<String, String> h = Java8.stringMap("Host", "localhost:8080", "Content-Type", "application/json", "X-Lyn-Rpc", "1");
        app.handle(new LynRequest("GET", "/", "q=1", h, null, "127.0.0.1"));
        app.handle(new LynRequest("POST", "/_lyn/rpc", "", h, "{\"fn\":\"save_card\",\"args\":[\"x\"]}".getBytes(StandardCharsets.UTF_8), "127.0.0.1"));
        app.handle(new LynRequest("GET", "/api/cards", "", h, null, "127.0.0.1"));
        return app;
    }

    private static Map<String, Object> answers() throws Exception {
        reset();
        LynApp app = shop();
        Path components = app.config().root.resolve("ui/components");
        Map<String, Object> studio = new LinkedHashMap<>(), admin = new LinkedHashMap<>();
        for (String a : new String[] { "overview", "routes", "services", "middlewares", "impersonation", "db/connections", "db/tables", "db/rows?table=users&page=1", "migrations", "queue", "live", "schedules",
            "mail", "cache", "ui/catalog", "ui/remote?repo=lynjsx/php-components&branch=main" }) studio.put(a, ask(app, "studio", a, null));
        for (Map<String, Object> m : (List<Map<String, Object>>) ((Map<String, Object>) studio.get("mail")).get("messages")) {
            studio.put("mail/message?id=" + m.get("id"), ask(app, "studio", "mail/message?id=" + m.get("id"), null));
        }
        // With a file that doesn't compile and one that uses a component there isn't
        Java8.writeString(components.resolve("Broken.lynj"), "public LynNode Broken() { return (<div>); }\n");
        Java8.writeString(components.resolve("Lost.lynj"), "public LynNode Lost() { return (<Missing title=\"x\" />); }\n");
        for (String a : new String[] { "graph", "diagnostics" }) studio.put(a, ask(app, "studio", a, null));
        Files.delete(components.resolve("Broken.lynj"));
        Files.delete(components.resolve("Lost.lynj"));
        for (String file : new String[] { "component/StatusBadge.lynj", "demo/Demo.lynj", "docs/README.md", "faq/FAQ.md" }) {
            String a = "ui/remote/preview?file=" + BADGE + "/" + file + "&repo=lynjsx/php-components&branch=" + COMMIT;
            studio.put(a, ask(app, "studio", a, null));
        }
        studio.put("profiler", ask(app, "studio", "profiler", null)); // before the console's: they are requests too
        admin.put("dev-login", ask(app, "admin", "dev-login", Java8.linkedMap("id", "1")));
        for (String a : new String[] { "schema", "docs", "rbac", "rbac/inspect?userId=2&check=cards.view" }) admin.put(a, ask(app, "admin", a, null, "Cookie", signedIn));
        app.project().close();
        reset();
        return Java8.linkedMap("studio", studio, "admin", admin);
    }

    /** One that can be changed. */
    private static Object copy(Object of) {
        if (of instanceof Map<?, ?>) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) of).entrySet()) out.put(String.valueOf(e.getKey()), copy(e.getValue()));
            return out;
        }
        if (!(of instanceof List<?>)) return of;
        List<Object> out = new ArrayList<>();
        for (Object one : (List<?>) of) out.add(copy(one));
        return out;
    }

    /**
     * What the page can show and lyn-java has no way to say: a channel's {id}, an event's name, a task's description, a
     * mail's copies and attachments. lyn-php's cases look for them, so they are put in, as the API's document has them.
     */
    private static Map<String, Object> asPhpHasIt(Map<String, Object> full) {
        Map<String, Object> all = (Map<String, Object>) copy(full), studio = (Map<String, Object>) all.get("studio"), live = (Map<String, Object>) studio.get("live");
        for (Map<String, Object> c : (List<Map<String, Object>>) live.get("channels")) if ("orders:*".equals(c.get("name"))) c.put("name", "orders:{id}");
        for (Map<String, Object> e : (List<Map<String, Object>>) live.get("events")) if ("job:17".equals(e.get("channel"))) e.put("event", "finished");
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) ((Map<String, Object>) studio.get("schedules")).get("tasks");
        Map<String, Object> first = tasks.get(0);
        tasks.get(2).put("problem", "Invalid cron expression: " + tasks.get(2).get("problem")); // (each port has its own words)
        first.put("description", "Old <files> go");
        first.put("timezone", "Asia/Tokyo");
        for (Map<String, Object> problem : (List<Map<String, Object>>) ((Map<String, Object>) studio.get("diagnostics")).get("problems")) {
            problem.put("message", String.valueOf(problem.get("message")).replace("Unclosed JSX tag <div>", "<div> is never closed"));
        }
        for (Map.Entry<String, Object> a : studio.entrySet()) {
            Map<String, Object> mail = (Map<String, Object>) a.getValue();
            if (!a.getKey().startsWith("mail/message") || mail.get("html") == null) continue;
            mail.put("to", Java8.listOf("Ann <ann@example.com>", "bob@example.com"));
            mail.put("cc", Java8.listOf("cy@example.com"));
            mail.put("bcc", Java8.listOf("di@example.com"));
            mail.put("replyTo", "Desk <desk@example.com>");
            mail.put("headers", Java8.listOf(Java8.linkedMap("name", "X-Order", "value", "7")));
            mail.put("recipients", 4);
            mail.put("attachments", Java8.listOf(Java8.linkedMap("name", "invoice.pdf", "type", "application/pdf", "bytes", 23)));
            for (Map<String, Object> m : (List<Map<String, Object>>) ((Map<String, Object>) studio.get("mail")).get("messages")) {
                if (m.get("id").equals(mail.get("id"))) { m.put("recipients", 4); m.put("to", mail.get("to")); }
            }
        }
        return all;
    }
}
