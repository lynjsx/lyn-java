package dev.lyn;

import dev.lyn.http.LynApp;
import dev.lyn.json.LynJson;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * The component graph Lyn Studio draws (GET /_lyn/studio/api/graph): props with types and defaults, what renders what
 * (with the props passed, tags inside {...} included), pages and their layouts, context() written by a handler and read
 * elsewhere, LynContext request values, and a file that doesn't parse reported while the rest is still drawn.
 */
public final class ComponentGraphTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("ComponentGraphTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        graphOfAProject();
        studioServesTheGraph();
        return assertions;
    }

    static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("ComponentGraphTest assertion failed: " + msg);
    }

    static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("ComponentGraphTest: " + msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    /** Compared as JSON: numbers that went through JSON come back as another Number type. */
    static void eqJson(Object expected, Object actual, String msg) {
        eq(LynJson.stringify(expected), LynJson.stringify(actual), msg);
    }

    private static Path project(String... files) throws IOException {
        Path tmp = Files.createTempDirectory("lynj-graph-");
        Java8.writeString(tmp.resolve("lyn.json"), "{\"navigation\":\"mpa\",\"dev\":true,\"studio\":true}");
        for (int i = 0; i + 1 < files.length; i += 2) {
            Path p = tmp.resolve(files[i]);
            Files.createDirectories(p.getParent());
            Java8.writeString(p, files[i + 1]);
        }
        return tmp;
    }

    private static final String[] FILES = {
        "ui/components/Card.lynj",
        "public LynNode Card(String title, int count = 0, Object children = null) {\n"
            + "    Object locale = LynContext.get(\"locale\", \"en\");\n"
            + "    return (\n"
            + "        <div><h2>{title}</h2>{children}</div>\n"
            + "    );\n"
            + "}\n"
            + "\n"
            + "public LynNode Unused() {\n"
            + "    return (<p>x</p>);\n"
            + "}\n",
        "ui/pages/layout.lynj",
        "public LynNode Layout(Object children = null) {\n"
            + "    int cart = context(\"cart\", 0);\n"
            + "    return (<main><span>{cart}</span>{children}</main>);\n"
            + "}\n",
        "ui/pages/index.lynj",
        "public LynNode Index() {\n"
            + "    int cart = context(\"cart\", 0);\n"
            + "    return (\n"
            + "        <section>\n"
            + "            <Card title=\"Cart\" count={cart}>\n"
            + "                <button onClick={() -> { cart = cart + 1; }}>Add</button>\n"
            + "            </Card>\n"
            + "            {map(listOf(\"a\", \"b\"), i -> (<Card title={i} />))}\n"
            + "        </section>\n"
            + "    );\n"
            + "}\n",
        "src/AppSetup.java",
        "package dev.lyn.compiled;\n\nimport dev.lyn.runtime.LynContext;\n\npublic final class AppSetup {\n"
            + "    public static void configure(dev.lyn.http.LynApp app) {\n        LynContext.define(\"locale\", () -> \"en\");\n    }\n}\n",
    };

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> byId(List<Object> list) {
        Map<String, Map<String, Object>> out = new TreeMap<>();
        for (Object o : list) out.put((String) ((Map<String, Object>) o).get("id"), (Map<String, Object>) o);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void graphOfAProject() throws Exception {
        Path dir = project(FILES);
        LynProject project = new LynProject(LynConfig.load(dir));
        // Through JSON, as Studio answers it
        Map<String, Object> graph = (Map<String, Object>) LynJson.parse(LynJson.stringify(project.graph()));
        eq(Collections.emptyList(), graph.get("problems"), "no problems");
        Map<String, Map<String, Object>> comps = byId((List<Object>) graph.get("components"));
        eq(new HashSet<>(Arrays.asList("Card", "Unused", "Index", "Layout")), comps.keySet(), "every component, by name");

        List<Object> order = new ArrayList<>();
        for (Object c : (List<Object>) graph.get("components")) order.add(((Map<String, Object>) c).get("id"));
        eq(Arrays.asList("Card", "Unused", "Index", "Layout"), order, "sorted by file, then line");

        Map<String, Object> card = comps.get("Card");
        eq("component", card.get("kind"), "Card is a component");
        eq("ui/components/Card.lynj", card.get("file"), "file relative to the app root");
        eq(1, ((Number) card.get("line")).intValue(), "declaration line");
        eq(8, ((Number) comps.get("Unused").get("line")).intValue(), "second component's line");
        eq(Arrays.asList(
            Java8.linkedMap("name", "title", "type", "String", "required", true, "default", null),
            Java8.linkedMap("name", "count", "type", "int", "required", false, "default", "0"),
            Java8.linkedMap("name", "children", "type", "Object", "required", false, "default", "null")
        ), card.get("props"), "props with types and defaults, in order");
        eq(Collections.singletonList(Java8.linkedMap("id", "server:locale", "key", "locale", "kind", "server", "access", "read")),
            card.get("contexts"), "LynContext.get is a read");

        Map<String, Object> index = comps.get("Index");
        eq("page", index.get("kind"), "index.lynj is a page");
        eq("/", index.get("route"), "at /");
        eq(Collections.singletonList("Layout"), index.get("layouts"), "inside ui/pages/layout.lynj");
        eqJson(Arrays.asList(
            Java8.linkedMap("component", "Card", "tag", "Card", "props", Arrays.asList("title", "count", "children"), "line", 5),
            Java8.linkedMap("component", "Card", "tag", "Card", "props", Collections.singletonList("title"), "line", 8)
        ), index.get("renders"), "tags inside {...} count too, with the props passed");
        eq(Collections.singletonList(Java8.linkedMap("id", "client:cart", "key", "cart", "kind", "client", "access", "write", "variable", "cart")),
            index.get("contexts"), "a handler assigns to it");

        Map<String, Object> layout = comps.get("Layout");
        eq("layout", layout.get("kind"), "layout.lynj is a layout");
        eq(null, layout.get("route"), "a layout has no route");
        eq("read", ((Map<String, Object>) ((List<Object>) layout.get("contexts")).get(0)).get("access"), "the layout only reads the cart");
        eq(Collections.emptyList(), comps.get("Unused").get("renders"), "renders nothing");

        Map<String, Map<String, Object>> ctx = byId((List<Object>) graph.get("contexts"));
        eq(Arrays.asList("client:cart", "server:locale"), new ArrayList<>(ctx.keySet()), "contexts by id");
        eq("0", ctx.get("client:cart").get("default"), "default as written");
        eq(Collections.singletonList("Index"), ctx.get("client:cart").get("writers"), "who writes the cart");
        eq(Arrays.asList("Index", "Layout"), ctx.get("client:cart").get("readers"), "who reads the cart");
        eq(Collections.singletonList("src/AppSetup.java"), ctx.get("server:locale").get("writers"), "AppSetup defines it");
        eq(Collections.singletonList("Card"), ctx.get("server:locale").get("readers"), "Card reads it");

        // An unknown tag doesn't resolve; a file that doesn't parse is reported and the rest is still drawn
        Java8.writeString(dir.resolve("ui/components/Broken.lynj"), "public LynNode Broken() {\n    return (<div>);\n}\n");
        Java8.writeString(dir.resolve("ui/components/Other.lynj"), "public LynNode Other() {\n    return (<Missing size=\"2\" />);\n}\n");
        graph = (Map<String, Object>) LynJson.parse(LynJson.stringify(project.graph()));
        List<Object> problems = (List<Object>) graph.get("problems");
        eq(1, problems.size(), "one problem");
        eq("ui/components/Broken.lynj", ((Map<String, Object>) problems.get(0)).get("file"), "the broken file");
        ok(!String.valueOf(((Map<String, Object>) problems.get(0)).get("message")).isEmpty(), "with the compiler's message");
        comps = byId((List<Object>) graph.get("components"));
        eq(5, comps.size(), "the rest is still drawn");
        eqJson(Collections.singletonList(Java8.linkedMap("component", null, "tag", "Missing", "props", Collections.singletonList("size"), "line", 2)),
            comps.get("Other").get("renders"), "an unknown tag has no component");
    }

    /** The Components tab and the shared view are in the Studio page, and the endpoint answers the scaffolded app. */
    @SuppressWarnings("unchecked")
    private static void studioServesTheGraph() throws Exception {
        Path dir = project(FILES);
        LynConfig cfg = LynConfig.load(dir);
        cfg.dev = true;
        cfg.studio = true;
        LynApp app = new LynApp(cfg);
        try {
            LynAppTester t = new LynAppTester(app);
            LynAppTester.Result page = t.get("/_lyn/studio").assertOk();
            ok(page.body().contains("data-tab=\"graph\""), "Studio has the Components tab");
            ok(page.body().contains("window.LynGraph = { mount, layout };"), "Studio page carries the shared graph view");
            ok(page.body().contains("LynGraph.mount(box, data)"), "the tab draws it");
            LynAppTester.Result res = t.get("/_lyn/studio/api/graph").assertOk();
            Map<String, Object> graph = res.jsonMap();
            int pages = 0;
            for (Object c : (List<Object>) graph.get("components")) if ("page".equals(((Map<String, Object>) c).get("kind"))) pages++;
            eq(1, pages, "the page");
            eq(2, ((List<Object>) graph.get("contexts")).size(), "both contexts");
            eq(Collections.emptyList(), graph.get("problems"), "no problems");
            t.fromIp("192.168.1.20").get("/_lyn/studio/api/graph").assertStatus(404);
        } finally {
            app.project().close();
        }
    }
}
