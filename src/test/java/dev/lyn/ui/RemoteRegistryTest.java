package dev.lyn.ui;

import com.sun.net.httpserver.HttpServer;
import dev.lyn.json.LynJson;
import dev.lyn.testing.LynAppTester;
import dev.lyn.ui.RemoteRegistry.Answer;
import dev.lyn.util.Java8;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** The Online Explorer's repositories: registry.json, the file tree without one, and GitHub down, limiting requests or answering junk. */
@SuppressWarnings("unchecked")
public final class RemoteRegistryTest {
    private static int assertions = 0;
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567", OTHER = "fedcba9876543210fedcba9876543210fedcba98";
    private static final String CARD = "public LynNode Card(String title) { return (<b>{title}</b>); }";

    private RemoteRegistryTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        try {
            registry();
            tree();
            empty();
            unreachable();
            download();
            files();
            installs();
            studio();
        } finally {
            RemoteRegistry.setFetcher(null);
        }
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    private interface Try { void run() throws Exception; }

    private static String error(Try t) throws Exception {
        try { t.run(); } catch (RuntimeException e) { return e.getMessage(); }
        throw new AssertionError("no error");
    }

    /** GitHub with these answers (address ending → answer); 404 for everything else. */
    private static List<String> github(Object... answers) {
        final Map<String, Answer> known = new LinkedHashMap<>();
        for (int i = 0; i < answers.length; i += 2) known.put((String) answers[i], answers[i + 1] instanceof Answer ? (Answer) answers[i + 1] : new Answer(200, String.valueOf(answers[i + 1])));
        final List<String> asked = Collections.synchronizedList(new ArrayList<String>());
        RemoteRegistry.setFetcher(url -> {
            asked.add(url);
            for (Map.Entry<String, Answer> e : known.entrySet()) if (url.endsWith(e.getKey())) return e.getValue();
            return new Answer(404, "404: Not Found");
        });
        return asked;
    }

    private static final String COMMIT_OK = "{\"sha\":\"" + SHA + "\"}";

    private static Map<String, Object> list() { return RemoteRegistry.list("acme/ui", "main", null, false); }

    private static List<Map<String, Object>> items(Map<String, Object> list) { return (List<Map<String, Object>>) list.get("items"); }

    private static Map<String, Object> item(Map<String, Object> list, String name) {
        for (Map<String, Object> i : items(list)) if (name.equals(i.get("name"))) return i;
        throw new AssertionError("no " + name + " in " + list);
    }

    private static void registry() {
        String entries = LynJson.stringify(Java8.listOf(
            Java8.linkedMap("file", "components/Layout/Card/component/Card.lynj"),
            Java8.linkedMap("name", "Pröm</script>\n", "version", 2, "file", "/x/Prom.lyn-ui.json", "category", "Çards", "author", "me", "website", "https://example.com/a?b=c", "tags", Java8.listOf("A", 7, " "),
                "image", "x/p.PNG", "docs", "x/README.md", "demo", "x/not-a-demo.txt", "contributor", Java8.linkedMap("name", "Ana", "date", "2026-01-02")),
            Java8.linkedMap("file", "x/Js.lynj", "website", "javascript:alert(1)"), Java8.linkedMap("file", "x/Data.lynj", "website", "data:text/html,x"),
            Java8.linkedMap("file", "x/Quote.lynj", "website", "https://example.com/\"onclick=\"x"),
            Java8.linkedMap("file", "../../etc/Bad.lynj"), Java8.linkedMap("file", "x\\Bad.lynj"), Java8.linkedMap("file", "x/Bad.exe"), Java8.linkedMap("file", 7), Java8.linkedMap("name", "NoFile"), "text", null, 5));
        for (String body : new String[] { entries, "{\"components\":" + entries + "}" }) { // both forms are read
            github("/commits/main", COMMIT_OK, "/registry.json", body);
            Map<String, Object> list = list();
            eq("registry.json", list.get("source"), "from registry.json");
            eq(SHA, list.get("commit"), "commit");
            eq(5, items(list).size(), "entries without a component's path are left out: " + list);
            Map<String, Object> card = item(list, "Card");
            eq(Java8.listOf("1.0.0", "", "General", "acme", null, "", "lyn", null, null), Java8.listOf(card.get("version"), card.get("description"), card.get("category"), card.get("author"), card.get("website"),
                card.get("contributedAt"), card.get("kind"), card.get("demo"), card.get("image")), "what isn't said");
            Map<String, Object> prom = item(list, "Pröm</script>\n");
            eq(Java8.listOf("2", "Çards", "Ana", "https://example.com/a?b=c", "2026-01-02", "bundle", "x/Prom.lyn-ui.json", "x/README.md", null, "x/p.PNG", Java8.listOf("A", "7")),
                Java8.listOf(prom.get("version"), prom.get("category"), prom.get("author"), prom.get("website"), prom.get("contributedAt"), prom.get("kind"), prom.get("file"), prom.get("docs"), prom.get("demo"),
                    prom.get("image"), prom.get("tags")), "what is said");
            eq("https://raw.githubusercontent.com/acme/ui/" + SHA + "/x/p.PNG", prom.get("imageUrl"), "its picture at that commit");
            for (String unsafe : new String[] { "Js", "Data", "Quote" }) eq(null, item(list, unsafe).get("website"), unsafe + ": only http and https addresses become links");
            eq(Java8.listOf("7", "a"), list.get("tags"), "tags");
        }
        // Values of another type say nothing: the next one that does, or the default, is shown
        List<Object> list = Java8.listOf("x"), none = Collections.emptyList();
        Map<String, Object> odd = Java8.linkedMap("a", 1);
        github("/commits/main", COMMIT_OK, "/registry.json", LynJson.stringify(Java8.listOf(Java8.linkedMap("file", "x/Odd.lynj", "name", list, "version", odd, "description", true, "category", none, "author", odd,
            "website", list, "date", odd, "tags", Java8.listOf(list, odd, null, true, "", "real"), "contributor", Java8.linkedMap("name", list, "website", "https://example.com/", "date", false)))));
        Map<String, Object> shown = item(list(), "Odd");
        eq(Java8.listOf("1.0.0", "", "General", "acme", "https://example.com/", "", Java8.listOf("real")), Java8.listOf(shown.get("version"), shown.get("description"), shown.get("category"), shown.get("author"),
            shown.get("website"), shown.get("contributedAt"), shown.get("tags")), "odd types");
    }

    private static String blob(String path) { return "{\"type\":\"blob\",\"path\":\"" + path + "\"}"; }

    private static void tree() {
        String nodes = String.join(",", blob("components/Data-display/Card/component/Card.lynj"), blob("components/Data-display/Card/demo/Demo.lynj"),
            blob("components/Data-display/Card/docs/README.md"), blob("components/Data-display/Card/faq/FAQ.md"), blob("components/Data-display/Card/preview/shot.png"),
            blob("components/Data-display/Card/component/notes.txt"), blob("components/Data-display/Empty/docs/README.md"), blob("Badge/component/Badge.lyn-ui.json"),
            blob("Loose.lynj"), blob("my_widgets/Clock.lynj"), blob("src/Main.java"), "{\"type\":\"tree\",\"path\":\"x.lynj\"}", "7", "{\"type\":\"blob\"}");
        for (Object registry : new Object[] { new Answer(404, ""), "not json <html>", "{\"components\":\"none\"}", "7" }) {
            github("/commits/main", COMMIT_OK, "/registry.json", registry, "?recursive=1", "{\"tree\":[" + nodes + "]}");
            Map<String, Object> list = list();
            eq("github-tree", list.get("source"), "read from the file tree: " + registry);
            eq(4, items(list).size(), "each folder with a component, and loose files: " + list);
            Map<String, Object> card = item(list, "Card"), badge = item(list, "Badge"), loose = item(list, "Loose"), clock = item(list, "Clock");
            eq(Java8.listOf("Data Display", "components/Data-display/Card/component/Card.lynj", "components/Data-display/Card/demo/Demo.lynj", "components/Data-display/Card/docs/README.md",
                "components/Data-display/Card/faq/FAQ.md", "components/Data-display/Card/preview/shot.png", Java8.listOf("data display", "lyn", "demo", "docs", "faq")),
                Java8.listOf(card.get("category"), card.get("file"), card.get("demo"), card.get("docs"), card.get("faq"), card.get("image"), card.get("tags")), "the folders of a component");
            eq(Java8.listOf("Components", "bundle"), Java8.listOf(badge.get("category"), badge.get("kind")), "without a category");
            eq(Java8.listOf("General", "My Widgets"), Java8.listOf(loose.get("category"), clock.get("category")), "loose files by their folder");
        }
        github("/commits/main", COMMIT_OK, "?recursive=1", "{\"tree\":\"none\"}");
        eq(true, list().get("empty"), "a tree without files");
    }

    private static void empty() {
        for (int status : new int[] { 404, 409, 422 }) {
            github("/commits/main", new Answer(status, "{}"));
            Map<String, Object> list = list();
            ok(Boolean.TRUE.equals(list.get("empty")) && list.get("commit") == null && items(list).isEmpty(), "no such branch, or an empty repository (" + status + ")");
        }
        for (int status : new int[] { 404, 409 }) {
            github("/commits/main", COMMIT_OK, "?recursive=1", new Answer(status, "{}"));
            ok(Boolean.TRUE.equals(list().get("empty")) && SHA.equals(list().get("commit")), "nothing in it (" + status + ")");
        }
    }

    private static void unreachable() throws Exception {
        String limited = ": GitHub limits requests, try again later";
        for (int status : new int[] { 403, 429 }) {
            github("/commits/main", new Answer(status, "{\"message\":\"API rate limit exceeded\"}"));
            eq("Could not find the commit of acme/ui@main (HTTP " + status + limited + ")", error(RemoteRegistryTest::list), "limited at the commit");
            github("/commits/main", COMMIT_OK, "?recursive=1", new Answer(status, "{}"));
            eq("Could not read GitHub repository acme/ui (HTTP " + status + limited + ")", error(RemoteRegistryTest::list), "limited at the tree");
            github("/commits/main", COMMIT_OK, "/Card.lynj", new Answer(status, ""));
            eq("Could not fetch x/Card.lynj from acme/ui (HTTP " + status + limited + ")", error(() -> RemoteRegistry.preview("x/Card.lynj", "acme/ui", "main")), "limited at the file");
        }
        for (String junk : new String[] { "<html>captive portal</html>", "", "null", "[]", "{\"sha\":7}", "{\"sha\":\"main\"}", "{\"sha\":\"" + SHA + "/../../evil\"}" }) {
            github("/commits/main", junk);
            eq("Could not find the commit of acme/ui@main (HTTP 200)", error(RemoteRegistryTest::list), "no commit in: " + junk);
        }
        github("/commits/main", new Answer(301, ""));
        eq("acme/ui has moved on GitHub: use its current owner/name", error(RemoteRegistryTest::list), "moved");
        github("/commits/main", COMMIT_OK, "?recursive=1", "<html>");
        eq("Could not read GitHub repository acme/ui (its answer is not JSON)", error(RemoteRegistryTest::list), "junk for the tree");
        github("/commits/main", COMMIT_OK, "?recursive=1", new Answer(500, ""));
        eq("Could not read GitHub repository acme/ui (HTTP 500)", error(RemoteRegistryTest::list), "a server error");
        for (String repo : new String[] { "acme", "../ui", "acme/..", "acme/ui/x", "a b/c", "acme/ui\n", "", null, "acme/ui?x" }) {
            if ("acme/ui\n".equals(repo)) continue; // trimmed
            ok(error(() -> RemoteRegistry.list(repo, "main", null, false)).startsWith("Invalid GitHub repository"), "repository " + repo);
        }
        for (String branch : new String[] { "a..b", "a b", "?", "", null, "x#y" }) ok(error(() -> RemoteRegistry.list("acme/ui", branch, null, false)).startsWith("Invalid branch name"), "branch " + branch);
    }

    /** The real GET, against a server on this computer. */
    private static void download() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        final int[] busy = { 1 };
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            calls.incrementAndGet();
            String path = ex.getRequestURI().getPath();
            byte[] body = path.equals("/large") ? new byte[5 * 1024 * 1024 + 1] : path.getBytes(StandardCharsets.UTF_8);
            int status = path.equals("/busy") && busy[0]-- > 0 ? 503 : path.equals("/down") ? 502 : path.equals("/moved") ? 302 : path.equals("/none") ? 404 : 200;
            if (status == 302) ex.getResponseHeaders().set("Location", "/elsewhere");
            ex.sendResponseHeaders(status, body.length);
            try { ex.getResponseBody().write(body); } catch (java.io.IOException theReaderStopped) { /* the large one */ }
            ex.close();
        });
        server.start();
        String at = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            Answer a = RemoteRegistry.download(at + "/busy");
            ok(a.status == 200 && a.text().equals("/busy") && calls.getAndSet(0) == 2, "tried again when the server was busy for a moment");
            ok(RemoteRegistry.download(at + "/down").status == 502 && calls.getAndSet(0) == 3, "three times at most");
            ok(RemoteRegistry.download(at + "/none").status == 404 && calls.getAndSet(0) == 1, "a 404 isn't tried again");
            ok(RemoteRegistry.download(at + "/moved").status == 302 && calls.getAndSet(0) == 1, "redirects aren't followed");
            ok(error(() -> RemoteRegistry.download(at + "/large")).endsWith("/large is larger than 5 MB"), "too large");
            Thread.currentThread().interrupt();
            int status;
            try { status = RemoteRegistry.download(at + "/down").status; } catch (IllegalStateException interrupted) { status = 503; }
            ok(status >= 500 && Thread.interrupted(), "an interrupted request stops, and stays interrupted");
        } finally {
            server.stop(0);
        }
        int closed;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { closed = s.getLocalPort(); }
        ok(error(() -> RemoteRegistry.download("http://127.0.0.1:" + closed + "/x")).startsWith("Could not reach GitHub (http://127.0.0.1:" + closed + "/x): "), "no network: says so");
    }

    private static void files() throws Exception {
        String base64 = Base64.getMimeEncoder().encodeToString(CARD.getBytes(StandardCharsets.UTF_8));
        String api = "https://api.github.com/repos/acme/ui/contents/x%20y/Card%23.lynj?ref=" + SHA;
        github("/commits/main", COMMIT_OK, "/Card%23.lynj", new Answer(503, ""), api, LynJson.stringify(Java8.linkedMap("content", base64)));
        eq(CARD, RemoteRegistry.preview("x y/Card#.lynj", "acme/ui", "main").source, "GitHub's file server is down: its API has the file, with the name encoded");
        for (Object junk : new Object[] { "<html>", "{\"content\":7}", "{\"content\":\"*\"}", "[]", new Answer(500, "") }) {
            github("/commits/main", COMMIT_OK, "/Card.lynj", new Answer(503, ""), "?ref=" + SHA, junk);
            String said = "";
            try { said = RemoteRegistry.preview("x/Card.lynj", "acme/ui", "main").source; } catch (IllegalStateException e) { said = e.getMessage(); }
            ok(said.equals("Could not fetch x/Card.lynj from acme/ui (HTTP 503)") || said.isEmpty(), "both down, or junk: " + said);
        }

        String bundle = LynJson.stringify(Java8.linkedMap("schema", UiKit.SCHEMA, "language", UiKit.LANGUAGE, "name", "Card", "source", CARD));
        github("/commits/main", COMMIT_OK, "/Card.lyn-ui.json", bundle, "/Bad.lyn-ui.json", "{", "/README.md", "# Card </script>");
        RemoteRegistry.Preview p = RemoteRegistry.preview("x/Card.lyn-ui.json", "acme/ui", "main");
        ok(p.kind.equals("bundle") && p.source.equals(CARD) && "Card".equals(p.bundle.get("name")), "a bundle shows its source");
        p = RemoteRegistry.preview("x/Bad.lyn-ui.json", "acme/ui", "main");
        ok(p.kind.equals("bundle") && p.source.equals("{") && p.bundle == null, "a broken one is shown as it is");
        eq("markdown", RemoteRegistry.preview("README.md", "acme/ui", "main").kind, "a document");
        for (String bad : new String[] { "../x.lynj", "x.exe", "", null, "a\\b.lynj", "/" }) {
            ok(error(() -> RemoteRegistry.preview(bad, "acme/ui", "main")).startsWith("Invalid remote component file path"), "file " + bad);
        }
        github("/commits/main", new Answer(404, ""));
        eq("acme/ui has no branch or commit 'main'", error(() -> RemoteRegistry.preview("x/Card.lynj", "acme/ui", "main")), "no such branch");
    }

    private static Path project() throws Exception {
        Path dir = Files.createTempDirectory("lynj remote é-"); // a path with a space
        Java8.writeString(dir.resolve("lyn.json"), "{\"name\":\"Shop\"}");
        return dir;
    }

    private static void installs() throws Exception {
        final Path dir = project(), to = dir.resolve("ui/components"), lock = dir.resolve(RemoteRegistry.LOCK_FILE);
        String bundle = LynJson.stringify(Java8.linkedMap("schema", UiKit.SCHEMA, "language", UiKit.LANGUAGE, "name", "Tag", "source", CARD.replace("Card", "Tag")));
        github("/commits/main", COMMIT_OK, "/Card.lynj", CARD, "/Tag.lyn-ui.json", bundle, "/Broken.lynj", "public LynNode Broken() { return (<b>); }", "/None.lynj", "public int none() { return 1; }");

        // Twice at once: one is installed, the other hears that it exists; the lock file has it once
        final Callable<String> install = () -> {
            try { return RemoteRegistry.installPinned("x/Card.lynj", to, "acme/ui", "main", null, false).commit; } catch (IllegalStateException e) { return e.getMessage(); }
        };
        ExecutorService two = Executors.newFixedThreadPool(2);
        List<String> said = new ArrayList<>();
        for (Future<String> f : two.invokeAll(Arrays.asList(install, install))) said.add(f.get());
        two.shutdown();
        Collections.sort(said);
        ok(said.get(0).equals(SHA) && said.get(1).startsWith("Component already exists: "), "installed once: " + said);
        eq(CARD, Java8.readString(to.resolve("Card.lynj")), "the file");
        RemoteRegistry.installPinned("x/Tag.lyn-ui.json", to, "acme/ui", "main", SHA, false);
        Map<String, Object> locked = (Map<String, Object>) LynJson.parseObject(Java8.readString(lock)).get("components");
        eq(new HashSet<>(Arrays.asList("ui/components/Card.lynj", "ui/components/Tag.lynj")), locked.keySet(), "both in the lock file");

        ok(error(() -> RemoteRegistry.installPinned("x/Broken.lynj", to, "acme/ui", "main", null, false)).length() > 0 && !Files.exists(to.resolve("Broken.lynj")), "one that doesn't compile isn't written");
        ok(error(() -> RemoteRegistry.installPinned("x/None.lynj", to, "acme/ui", "main", null, false)).endsWith("defines no component"), "nor a file without a component");
        ok(error(() -> RemoteRegistry.installPinned("README.md", to, "acme/ui", "main", null, false)).startsWith("Only .lynj, .ljava or .lyn-ui.json"), "nor a document");
        ok(error(() -> RemoteRegistry.installPinned("x/Card.lynj", to, "acme/ui", "main", "main", true)).startsWith("Not a commit"), "nor at what isn't a commit");

        // One the project wouldn't build with: neither the file nor an entry in the lock file
        dev.lyn.LynProject project = new dev.lyn.LynProject(dev.lyn.LynConfig.load(dir));
        String before = Java8.readString(lock);
        github("/commits/main", COMMIT_OK, "/Card.lynj", CARD, "/Needs.lynj", "public LynNode Needs() { return (<b><Missing /></b>); }", "/Fits.lynj", "public LynNode Fits() { return (<Card />); }");
        ok(error(() -> RemoteRegistry.installPinned("x/Needs.lynj", to, "acme/ui", "main", null, false, project)).contains("the app would no longer build: ui/components/Needs.lynj:1: Unknown component <Missing>"), "it needs another one");
        ok(!Files.exists(to.resolve("Needs.lynj")) && Java8.readString(lock).equals(before), "nothing was changed");
        RemoteRegistry.installPinned("x/Fits.lynj", to, "acme/ui", "main", null, false, project);
        ok(Java8.readString(lock).contains("ui/components/Fits.lynj"), "one that uses what is there");

        // The same commit with other contents
        github("/commits/main", COMMIT_OK, "/Card.lynj", CARD.replace("<b>", "<i>").replace("</b>", "</i>"));
        String changed = error(() -> RemoteRegistry.installPinned("x/Card.lynj", to, "acme/ui", "main", SHA, true));
        ok(changed.contains("doesn't match the sha256") && Java8.readString(to.resolve("Card.lynj")).equals(CARD), "a changed download is refused: " + changed);
        RemoteRegistry.installPinned("x/Card.lynj", to, "acme/ui", "main", OTHER, true);
        ok(Java8.readString(to.resolve("Card.lynj")).contains("<i>") && Java8.readString(lock).contains(OTHER), "another commit may differ");

        for (String broken : new String[] { "{", "[]", "{\"components\":[]}", "" }) {
            Java8.writeString(lock, broken);
            eq(lock + " is not a Lyn UI lock file", error(() -> RemoteRegistry.installPinned("x/Card.lynj", to, "acme/ui", "main", SHA, true)), "a broken lock file");
            eq(broken, Java8.readString(lock), "isn't written over");
        }
        Java8.writeString(lock, "{\"components\":{\"x\":7}}");
        RemoteRegistry.installPinned("x/Card.lynj", to, "acme/ui", "main", SHA, true);
        ok(Java8.readString(lock).contains(SHA), "an entry of another kind is skipped");

        Path alone = Files.createTempDirectory("lynj-no-project-").resolve("parts");
        ok(RemoteRegistry.installPinned("x/Card.lynj", alone, "acme/ui", "main", SHA, true).lockFile.equals(alone.resolve(RemoteRegistry.LOCK_FILE)), "without a project the lock file is beside the component");

        if (!"root".equals(System.getProperty("user.name")) && !System.getProperty("os.name").startsWith("Windows")) {
            Path fixed = project();
            Files.createDirectories(fixed.resolve("ui/components"));
            fixed.toFile().setWritable(false);
            try {
                ok(error(() -> RemoteRegistry.installPinned("x/Card.lynj", fixed.resolve("ui/components"), "acme/ui", "main", SHA, true)).contains("could not write "), "the lock file can't be written: says that the component was");
            } finally {
                fixed.toFile().setWritable(true);
            }
        }
    }

    private static LynAppTester.Result post(LynAppTester t, String action, Object... body) { return t.studioPost("/_lyn/studio/api/" + action, Java8.linkedMap(body)); }

    /** What Studio's page sees of it. */
    private static void studio() throws Exception {
        Path dir = project();
        LynAppTester t = LynAppTester.fromDir(dir), page = new LynAppTester(t.app()).withHeader("X-Lyn-Studio", "1");
        String remote = "/_lyn/studio/api/ui/remote?repo=acme/ui&refresh=1";
        github("/commits/main", new Answer(403, "{}"));
        ok(String.valueOf(page.get(remote).assertStatus(500).jsonMap().get("error")).contains("GitHub limits requests"), "rate-limited: the page says so");
        github("/commits/main", "<html>");
        page.get(remote).assertStatus(500).assertJsonPath("error", "Could not find the commit of acme/ui@main (HTTP 200)");
        RemoteRegistry.setFetcher(url -> { throw new IllegalStateException("Could not reach GitHub (" + url + "): no route to host"); });
        ok(String.valueOf(page.get(remote).assertStatus(500).jsonMap().get("error")).startsWith("Could not reach GitHub"), "offline: the page says so");
        ok(post(t, "ui/remote/install", "repo", "acme/ui", "file", "x/Card.lynj").assertStatus(500).body().contains("Could not reach GitHub"), "an install too");
        page.get("/_lyn/studio/api/overview").assertOk();

        List<String> asked = github("/commits/main", COMMIT_OK, "/registry.json", LynJson.stringify(Java8.listOf(Java8.linkedMap("name", "../../lyn", "file", "x/A.lynj"), Java8.linkedMap("name", "a\0b\n", "file", "x/B.lynj"),
            Java8.linkedMap("name", "Card", "file", "x/Card.lynj"))));
        Map<String, Object> list = page.get(remote).assertOk().jsonMap();
        eq(3, items(list).size(), "names that no component can have are listed");
        for (Map<String, Object> i : items(list)) eq(false, i.get("installed"), "and never looked up as files: " + i.get("name"));
        int before = asked.size();
        eq(true, page.get(remote.replace("&refresh=1", "")).assertOk().jsonMap().get("cached"), "kept for five minutes");
        eq(before, asked.size(), "without asking GitHub");
        try (java.util.stream.Stream<Path> kept = Files.list(t.app().project().config().cacheDir)) {
            for (Path p : (Iterable<Path>) kept::iterator) if (p.getFileName().toString().startsWith("remote-ui-")) Java8.writeString(p, "{broken");
        }
        eq(false, page.get(remote.replace("&refresh=1", "")).assertOk().jsonMap().get("cached"), "a broken copy is read again");
        t.app().project().close();
    }
}
