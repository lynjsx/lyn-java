package dev.lyn;

import dev.lyn.compiler.SourceFile;
import dev.lyn.db.LynDb;
import dev.lyn.http.LynApp;
import dev.lyn.json.LynJson;
import dev.lyn.studio.PortInfo;
import dev.lyn.ui.*;
import dev.lyn.util.*;

import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

import static dev.lyn.TestKit.*;

/** Source files end in .lynj or .ljava: both are read, side by side, and lyn.json says which one the generators write. */
public final class SourceExtensionTest {
    private SourceExtensionTest() {}

    public static int runAll() throws Exception {
        return run(SourceExtensionTest::names, SourceExtensionTest::aProjectOfBoth, SourceExtensionTest::aComponentInTwoFiles, SourceExtensionTest::setting,
            SourceExtensionTest::generators, SourceExtensionTest::newApps, SourceExtensionTest::fromARepository, SourceExtensionTest::reloading, SourceExtensionTest::errors, SourceExtensionTest::inStudio, SourceExtensionTest::inTheEditor);
    }

    private static void names() {
        String[][] sources = { { "ui/pages/index.lynj", "ui/pages/index" }, { "Card.ljava", "Card" }, { "/a.lynj/B.ljava", "/a.lynj/B" }, { "Two.lynj.ljava", "Two.lynj" }, { "C:\\ui\\Käse.ljava", "C:\\ui\\Käse" } };
        for (String[] s : sources) {
            ok(SourceFile.isSource(s[0]), s[0]);
            eq(s[1], SourceFile.withoutExtension(s[0]), s[0]);
        }
        for (String none : new String[] { "Card.java", "Card.lynj.bak", "Card.ljava~", "Card.ljava.txt", "Card.lyn-ui.json", "Card.LJAVA", "ljava", ".ljava", "ui/.lynj", "Cardljava", "" }) {
            ok(!SourceFile.isSource(none), none);
            eq(none, SourceFile.withoutExtension(none), none);
        }
        for (String wrong : new String[] { "java", ".ljava", "", "../x", "LJAVA", "ljava\n" }) {
            has(thrown(() -> SourceFile.checked(wrong)).getMessage(), "Lyn's source files end in .lynj or .ljava", wrong);
        }
    }

    private static String page(String name, String body) { return "public LynNode " + name + "() { return (" + body + "); }"; }

    private static void aProjectOfBoth() throws Exception {
        Path dir = project(
            "ui/pages/layout.ljava", "public LynNode Layout(LynNode children) { return (<main id=\"own\">{children}</main>); }",
            "ui/pages/index.lynj", page("Home", "<New text=\"from lynj\"/>"),
            "ui/pages/blog/layout.lynj", "public LynNode BlogLayout(LynNode children) { return (<article>{children}</article>); }",
            "ui/pages/blog/[slug].ljava", "public LynNode Post(String slug) { return (<Old text={slug}/>); }",
            "ui/pages/not_found.ljava", "public LynNode Missing(String path) { Page.status(404); return (<p>nothing here</p>); }",
            "ui/api/cards.ljava", "@Route(\"/api/cards\")\npublic Map<String, Object> cards() { return mapOf(\"n\", 3); }\npublic String shout(String s) { return s + \"!\"; }",
            "ui/components/New.ljava", "public LynNode New(String text) { String said = state(\"\"); return (<b onClick={() -> { said = shout(\"hi\"); }}>New: {text} {said}</b>); }",
            "ui/components/Old.lynj", "public LynNode Old(String text) { return (<b>Old: {text}</b>); }",
            "ui/components/notes.ljava.txt", "not a source");
        LynApp app = open(dir);
        eq(8, app.project().files().size(), "all of its sources");
        String home = get(app, "/").body();
        has(home, "<main id=\"own\">", "a .ljava layout around a .lynj page");
        has(home, "New: ", "a .ljava component in it");
        String post = get(app, "/blog/hello").body();
        ok(post.contains("<main id=\"own\">") && post.contains("<article>") && post.contains("Old: hello"), "both layouts, and a .lynj component in a .ljava page: " + post);
        dev.lyn.http.LynResponse missing = get(app, "/nope");
        eq(404, missing.status, "the 404 page");
        has(missing.body(), "nothing here", "of its .ljava file");
        eq("{\"n\":3}", get(app, "/api/cards").body(), "an endpoint");
        has(send(app, "127.0.0.1", "/_lyn/rpc", map("fn", "shout", "args", Java8.listOf("a")), "X-Lyn-Rpc", "1").body(), "a!", "a server function another file defines");
        eq("0", lynj("check", dir.toString()).substring(0, 1), "lynj check");

        // A rename changes no address and leaves nothing of the old file
        Files.move(dir.resolve("ui/components/Old.lynj"), dir.resolve("ui/components/Old.ljava"));
        Files.move(dir.resolve("ui/pages/blog/[slug].ljava"), dir.resolve("ui/pages/blog/[slug].lynj"));
        Files.move(dir.resolve("ui/pages/blog/layout.lynj"), dir.resolve("ui/pages/blog/layout.ljava"));
        eq(post.replaceAll("\"/_lyn/[^\"]*\"|[0-9a-f]{12,}", ""), get(app, "/blog/hello").body().replaceAll("\"/_lyn/[^\"]*\"|[0-9a-f]{12,}", ""), "the running app after a rename");
        has(get(open(dir), "/blog/hi").body(), "Old: hi", "and one that starts after it");
        List<Map<String, Object>> graph = list(LynJson.parseObject(studio(app, "components/graph", null).body()), "components");
        ok(graph == null || !graph.isEmpty(), "Studio's graph");
    }

    private static String problem(String... files) throws Exception {
        Path dir = project(files);
        String said = lynj("check", dir.toString());
        eq("1", said.substring(0, 1), "lynj check: " + said);
        return said;
    }

    private static void aComponentInTwoFiles() throws Exception {
        String[][] two = {
            { "ui/pages/about", "About", "About" }, { "ui/pages/about", "About", "Other" }, { "ui/pages/layout", "Layout", "Frame" }, { "ui/pages/not_found", "Missing", "Lost" }, { "ui/components/Card", "Card", "Card" } };
        for (String[] t : two) {
            String param = t[0].endsWith("layout") ? "LynNode children" : "";
            String said = problem("ui/pages/index.lynj", page("Home", "<p>x</p>"), t[0] + ".lynj", "public LynNode " + t[1] + "(" + param + ") { return (<p>1</p>); }",
                t[0] + ".ljava", "public LynNode " + t[2] + "(" + param + ") { return (<p>2</p>); }");
            has(said, t[0] + ".ljava and " + t[0] + ".lynj differ only in their extension", t[0]);
        }
        String said = problem("ui/pages/index.lynj", page("Home", "<p>x</p>"), "ui/components/A.lynj", page("Card", "<p>1</p>"), "ui/components/B.ljava", "\n" + page("Card", "<p>2</p>"));
        ok(said.contains("<Card> is also defined at ui/components/A.lynj:1") && said.contains("B.ljava"), "in files of other names: " + said);
        said = problem("ui/pages/index.lynj", page("Home", "<p>x</p>"), "ui/components/A.lynj", "@Permission(\"x\")\n" + page("Card", "<p>1</p>"), "ui/components/B.ljava", page("Card", "<p>2</p>"));
        ok(said.contains("ui/components/A.lynj:") && said.contains("B.ljava"), "with different guards: " + said);
    }

    private static LynConfig config(String json) throws Exception { return LynConfig.load(project("lyn.json", json, "ui/pages/index.lynj", page("Home", "<p>x</p>"))); }

    private static void setting() throws Exception {
        String[][] right = { { "{}", "lynj" }, { "{\"extension\":\"lynj\"}", "lynj" }, { "{\"extension\":\"ljava\"}", "ljava" }, { "{\"extension\":null}", "lynj" } };
        for (String[] r : right) {
            LynConfig cfg = config(r[0]);
            eq(r[1], cfg.extension, r[0]);
            eq("." + r[1], PortInfo.framework(cfg).get("fileExt"), r[0]);
        }
        for (String wrong : new String[] { "\"java\"", "\".ljava\"", "\"LJAVA\"", "7", "[\"ljava\"]", "\"\"", "\"../ljava\"" }) {
            String[] ext = new String[1];
            String said = stderr(() -> ext[0] = config("{\"extension\":" + wrong + "}").extension);
            eq("lynj", ext[0], wrong);
            has(said, "\"extension\" must be \"lynj\" or \"ljava\"", wrong);
        }
    }

    private static List<String> sources(Path dir, String ext) throws Exception {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(ext)).map(p -> dir.relativize(p).toString().replace('\\', '/')).sorted().collect(Collectors.toList());
        }
    }

    private static void did(String said, String part) { ok(said.startsWith("0:") && said.contains(part), part + ": " + said); }

    private static void refusedWith(String said, String part) { ok(said.startsWith("1:") && said.contains(part), part + ": " + said); }

    private static void generators() throws Exception {
        for (String ext : SourceFile.EXTENSIONS) {
            String other = ext.equals("lynj") ? "ljava" : "lynj";
            Path dir = project("lyn.json", "{\"extension\":\"" + ext + "\"}", "app/AppSetup.java", "package dev.lyn.compiled;\npublic final class AppSetup { public static void configure(dev.lyn.http.LynApp app) {} }\n");
            String at = dir.toString();
            did(lynj("make:page", "users/[id]", "--dir", at), "users/[id]." + ext);
            did(lynj("make:component", "Badge", "--dir", at), "Badge." + ext);
            did(lynj("make:endpoint", "reports", "--dir", at), "reports." + ext);
            did(lynj("ui:add", "DataTable", at), "DataTable." + ext);
            did(lynj("ui:add", "Pagination", at), "Pagination." + ext);
            did(lynj("ui:add", "VirtualList", at), "VirtualList." + ext);
            did(lynj("ui:export", dir.resolve("ui/components/Badge." + ext).toString(), "--out=" + dir.resolve("b.lyn-ui.json")), "b.lyn-ui.json");
            eq("Badge", LynJson.parseObject(Java8.readString(dir.resolve("b.lyn-ui.json"))).get("name"), "the bundle's name");
            did(lynj("ui:crud", "Gadget", at, "--fields=name:string"), "gadgets." + ext);
            eq(Collections.emptyList(), sources(dir, "." + other), "nothing with the other extension");
            did(lynj("check", at), "OK");

            // What is there with the other extension is refused, or replaced where it is: never a second file
            write(dir, "lyn.json", "{\"extension\":\"" + other + "\"}");
            List<String> before = sources(dir, "." + ext);
            refusedWith(lynj("make:page", "users/[id]", "--dir", at), "users/[id]." + ext + " already exists");
            refusedWith(lynj("make:component", "Badge", "--dir", at), "Badge." + ext + " already exists");
            refusedWith(lynj("make:endpoint", "reports", "--dir", at), "reports." + ext + " already exists");
            refusedWith(lynj("ui:add", "DataTable", at), "DataTable." + ext);
            refusedWith(lynj("ui:install", dir.resolve("b.lyn-ui.json").toString(), at), "Badge." + ext);
            refusedWith(lynj("ui:crud", "Gadget", at, "--fields=name:string"), "gadgets." + ext);
            did(lynj("ui:add", "DataTable", at, "--force"), "DataTable." + ext);
            did(lynj("ui:install", dir.resolve("b.lyn-ui.json").toString(), at, "--force"), "Badge." + ext);
            did(lynj("ui:crud", "Gadget", at, "--fields=name:string", "--force"), "gadgets." + ext);
            eq(before, sources(dir, "." + ext), "the same files");
            eq(Collections.emptyList(), sources(dir, "." + other), "and no other");
            LynDb.reset();
        }
    }

    private static void newApps() throws Exception {
        Path root = folder();
        did(lynj("new", root.resolve("usual").toString()), "Created");
        eq("lynj", LynJson.parseObject(Java8.readString(root.resolve("usual/lyn.json"))).get("extension"), "the usual one is in lyn.json too");
        String[][] ways = { { "one", "--ext=ljava" }, { "--ext", "ljava", "two" } };
        for (String[] w : ways) {
            String name = w[0].startsWith("--") ? w[2] : w[0];
            String[] args = new String[w.length + 1];
            args[0] = "new";
            for (int i = 0; i < w.length; i++) args[i + 1] = w[i].equals(name) ? root.resolve(name).toString() : w[i];
            args = Arrays.copyOf(args, args.length + 1);
            args[args.length - 1] = "--minimal";
            did(lynj(args), "Created");
            Path dir = root.resolve(name);
            eq("ljava", LynConfig.load(dir).extension, name);
            eq(Java8.listOf("ui/components/Counter.ljava", "ui/pages/index.ljava", "ui/pages/layout.ljava", "ui/pages/not_found.ljava"), sources(dir, ".ljava"), name);
            eq(Collections.emptyList(), sources(dir, ".lynj"), name);
            has(get(open(dir), "/").body(), "ui/pages/index.ljava", "the page names its file");
            reset();
        }
        // In a folder with an app: nothing is written beside its files
        refusedWith(lynj("new", root.resolve("usual").toString(), "--ext=ljava"), "There are files in " + root.resolve("usual") + " already");
        eq(Collections.emptyList(), sources(root.resolve("usual"), ".ljava"), "none beside them");
        did(lynj("new", root.resolve("whole").toString(), "--saas", "--ext=ljava"), "Created");
        eq(Collections.emptyList(), sources(root.resolve("whole"), ".lynj"), "every starter follows --ext");
        did(lynj("check", root.resolve("whole").toString()), "compiled cleanly");
        for (String wrong : new String[] { "java", ".ljava", "", "../x" }) {
            refusedWith(lynj("new", root.resolve("wrong").toString(), "--ext=" + wrong), "Unknown extension '" + wrong + "': Lyn's source files end in .lynj or .ljava");
        }
        refusedWith(lynj("new", root.resolve("wrong").toString(), "--extension=ljava"), "Unknown option --extension=ljava");
        ok(!Files.exists(root.resolve("wrong")), "nothing is written before that");
    }

    private static void fromARepository() throws Exception {
        String sha = Java8.repeat("a", 40), chip = "public LynNode Chip(String text) { return (<i>{text}</i>); }";
        RemoteRegistry.setFetcher(url -> new RemoteRegistry.Answer(200, url.contains("/commits/") ? "{\"sha\":\"" + sha + "\"}" : chip));
        try {
            for (String ext : SourceFile.EXTENSIONS) for (String file : new String[] { "components/Chip.lynj", "components/Chip/component/Chip.ljava" }) {
                LynApp app = app("lyn.json", "{\"extension\":\"" + ext + "\"}", "ui/pages/index.lynj", page("Home", "<p>x</p>"));
                Path dir = app.project().config().componentsDir();
                Path got = RemoteRegistry.installPinned(file, dir, "someone/components", "main", null, false, app.project()).path;
                eq(dir.resolve("Chip." + ext), got, "the project's extension counts, not the repository's");
                has(Java8.readString(dir.getParent().getParent().resolve("lyn-ui.lock.json")), "ui/components/Chip." + ext, "in the lock file");
                has(thrown(() -> RemoteRegistry.installPinned(file, dir, "someone/components", "main", null, false, app.project())).getMessage(), "already exists", "a second time");
            }
            // The record of a component follows a rename of its file
            LynApp app = app("lyn.json", "{}", "ui/pages/index.lynj", page("Home", "<p>x</p>"));
            Path root = app.project().config().root, dir = app.project().config().componentsDir();
            RemoteRegistry.installPinned("components/Chip.lynj", dir, "someone/components", "main", null, false, null);
            Files.move(dir.resolve("Chip.lynj"), dir.resolve("Chip.ljava"));
            RemoteRegistry.installPinned("components/Chip.lynj", dir, "someone/components", "main", null, true, null);
            eq("[ui/components/Chip.ljava]", in(LynJson.parseObject(Java8.readString(root.resolve("lyn-ui.lock.json"))), "components").keySet().toString(), "one record, of the file that is there");
            for (String wrong : new String[] { "components/Chip.java", "components/../Chip.ljava", "Chip.ljava.java", "x/.ljava" }) {
                has(thrown(() -> RemoteRegistry.installPinned(wrong, folder(), "someone/components", "main", null, false, null)).getMessage(), "component files can be installed", wrong);
            }
        } finally {
            RemoteRegistry.setFetcher(null);
        }
    }

    private static void reloading() throws Exception {
        LynApp app = app("ui/pages/index.ljava", page("Home", "<p>one</p>"), "ui/pages/notes.txt", "a");
        Path dir = app.project().config().root;
        String before = app.project().hmrFingerprint().get("code");
        write(dir, "ui/pages/notes.txt", "bb");
        eq(before, app.project().hmrFingerprint().get("code"), "not a source");
        write(dir, "ui/pages/index.ljava", page("Home", "<p>two!</p>"));
        String changed = app.project().hmrFingerprint().get("code");
        ok(!before.equals(changed), "a save is seen");
        has(get(app, "/").body(), "<p>two!</p>", "and shown");
        write(dir, "ui/pages/more.ljava", page("More", "<p>more</p>"));
        ok(!changed.equals(app.project().hmrFingerprint().get("code")), "a new file is seen");
        has(get(app, "/more").body(), "<p>more</p>", "and served");
    }

    private static void errors() throws Exception {
        LynApp app = app("ui/pages/index.ljava", "public LynNode Home() {\n    String s = null;\n    return (<p>{s.length()}</p>);\n}\n");
        String[] page = new String[1];
        String said = stderr(() -> page[0] = get(app, "/").body());
        has(page[0], "ui/pages/index.ljava:3", "the error page names the file as it is called");
        has(said, "ui/pages/index.ljava:3", "the terminal too");
        has(problem("ui/pages/index.ljava", "public LynNode Home() {\n    return (<p>x</b>);\n}\n"), "index.ljava:2", "a mistake that doesn't compile");
    }

    private static void inStudio() throws Exception {
        LynApp app = app("lyn.json", "{\"extension\":\"ljava\"}", "ui/pages/index.lynj", page("Home", "<Tag/>"), "ui/components/Tag.ljava", page("Tag", "<i>x</i>"));
        Map<String, Object> bundle = in(studioOk(app, "ui/export", map("file", "ui/components/Tag.ljava")), "bundle");
        eq("Tag", bundle.get("name"), "an export");
        eq("ui/components/DataTable.ljava", studioOk(app, "ui/add", map("name", "DataTable")).get("path"), "the UI kit");
        boolean installed = false;
        for (Map<String, Object> c : list(LynJson.parseObject(studio(app, "ui/catalog", null).body()), "catalog")) if ("DataTable".equals(c.get("name"))) installed = Boolean.TRUE.equals(c.get("installed"));
        ok(installed, "is shown as installed");
        eq(".ljava", in(LynJson.parseObject(studio(app, "overview", null).body()), "framework").get("fileExt"), "Studio's extension");
        eq(400, studio(app, "ui/export", map("file", "../x.ljava")).status, "outside");
        eq(404, studio(app, "ui/export", map("file", "ui/components/Tag.lynj")).status, "the other extension isn't that file");
    }

    private static void inTheEditor() throws Exception {
        String home = page("Home", "<p>x</p>").replace("{ return", "{\n    String said = state(\"\");\n    return").replace("<p>x</p>", "<button onClick={() -> { said = shout(\"a\"); }}>{said}</button>");
        for (String[] ext : new String[][] { { "lynj", "ljava" }, { "ljava", "lynj" } }) {
            Path dir = project("lyn.json", "{}", "ui/pages/index." + ext[0], home, "ui/api/words." + ext[1], "public String shout(String s) { return s; }");
            String path = dir.resolve("ui/pages/index." + ext[0]).toString();
            eq(Collections.emptyList(), dev.lyn.lsp.LspServer.diagnosticsFor(path, home), "the other file's function is known: ." + ext[1]);
            eq(1, dev.lyn.lsp.LspServer.diagnosticsFor(path, home.replace("{said}", "{sadi}")).size(), "a mistake in a ." + ext[0] + " file is shown");
        }
    }
}
