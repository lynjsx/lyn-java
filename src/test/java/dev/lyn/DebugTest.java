package dev.lyn;

import dev.lyn.cli.LynCli;
import dev.lyn.compiler.Analyzer;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Breakpoints in event handlers (source maps of the dev server), lynj serve --reuse and the .vscode files of lynj new. */
public final class DebugTest {
    private static int assertions = 0;

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError(msg);
    }

    public static int runAll() throws Exception {
        assertions = 0;
        sourceMap();
        fixturesHaveMaps();
        onlyForTheLocalDeveloper();
        vsCodeFilesAndReuse();
        return assertions;
    }

    private static final String SOURCE = String.join("\n",
        "public LynNode Listy(String secret) {",
        "    int n = state(0);",
        "    List<Object> xs = state(listOf(1, 2));",
        "    String note = \"SERVERONLY\" + secret;",
        "    return (",
        "        <ul onClick={e -> {",
        "            // COMMENT",
        "            if (n > 1) {",
        "                n = 10;",
        "            } else n = 11;",
        "            switch (n) {",
        "                case 1:",
        "                    n = 13;",
        "                default: n = 14;",
        "            }",
        "            xs.forEach(x -> {",
        "                n = 17;",
        "            });",
        "        }}>",
        "            {map(xs, x -> (<li onClick={() -> n = 20}",
        "                onInput={ev -> {",
        "                    n = 22;",
        "                }}>{x} {n}</li>))}",
        "        </ul>",
        "    );",
        "}",
        "public String hidden() { return \"HIDDEN\"; }", "");

    private static FileCompiler.CompiledFile compile(String source, String file, boolean debug) {
        return FileCompiler.compileAnalyzed(FileCompiler.analyze(source, file), "X", null, debug);
    }

    private static Map<String, Object> map(String js) {
        Matcher m = Pattern.compile("\n//# sourceMappingURL=data:application/json;charset=utf-8;base64,([A-Za-z0-9+/=]+)").matcher(js);
        if (!m.find()) throw new AssertionError("No source map:\n" + js);
        return LynJson.parseObject(new String(Base64.getDecoder().decode(m.group(1)), StandardCharsets.UTF_8));
    }

    /** Source line -> the generated lines that map to it (both from 1). */
    private static Map<Integer, List<Integer>> lines(String js) {
        Map<Integer, List<Integer>> out = new TreeMap<>();
        int src = 0, gen = 0;
        for (String line : String.valueOf(map(js).get("mappings")).split(";", -1)) {
            gen++;
            if (line.isEmpty()) continue;
            int[] f = vlq(line);
            ok(f.length == 4 && f[0] == 0 && f[1] == 0 && f[3] == 0, "One place per line: " + line);
            src += f[2];
            out.computeIfAbsent(src + 1, k -> new ArrayList<>()).add(gen);
        }
        return out;
    }

    private static int[] vlq(String s) {
        List<Integer> out = new ArrayList<>();
        int shift = 0, v = 0;
        for (char c : s.toCharArray()) {
            int d = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".indexOf(c);
            v |= (d & 31) << shift;
            shift += 5;
            if ((d & 32) != 0) continue;
            out.add((v & 1) == 1 ? -(v >> 1) : v >> 1);
            shift = v = 0;
        }
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    private static void sourceMap() {
        FileCompiler.CompiledFile plain = compile(SOURCE, "/app/ui/li st.lynj", false), debug = compile(SOURCE, "/app/ui/li st.lynj", true);
        ok(plain.debugJs().isEmpty() && plain.jsComponents().equals(debug.jsComponents()), "Production code is the same, with no map");
        String js = debug.debugJs().get("Listy");
        ok(js.contains("\n//# sourceURL=lyn:///li_st.lynj.Listy.js\n"), "A script of its own: " + js);
        Map<Integer, List<Integer>> at = lines(js);
        String[] gen = js.split("\n", -1);
        for (int line : new int[] { 9, 13, 14, 17, 20, 22 }) {
            ok(at.containsKey(line) && at.get(line).size() == 1, "Line " + line + " is in the map: " + at);
            String code = gen[at.get(line).get(0) - 1].trim();
            ok(code.startsWith("s.n = " + (line == 9 ? 10 : line)) || line == 17 && code.startsWith("return s.n = 17"),
                "Line " + line + " maps to: " + code);
        }
        ok(at.keySet().equals(new TreeSet<>(Arrays.asList(8, 9, 11, 13, 14, 16, 17, 20, 22))), "Every statement has a line: " + at.keySet());
        for (List<Integer> gs : at.values()) for (int g : gs) {
            String code = gen[g - 1];
            ok(!code.contains("register(") && !code.contains("texts:") && !code.contains("blocks:") && !code.contains("event:") && !code.contains("__pe.h("), "Runs at page load too: " + code);
        }
        // The source in the map is the handlers' code, at its place
        String content = String.valueOf(((List<?>) map(js).get("sourcesContent")).get(0));
        String[] shown = content.split("\n", -1), src = SOURCE.split("\n", -1);
        ok(shown.length == src.length && shown[8].equals(src[8]) && shown[21].equals(src[21]), "Lines stay: " + content);
        ok(!content.contains("SERVERONLY") && !content.contains("HIDDEN") && !content.contains("COMMENT") && !content.contains("secret"), "No server code: " + content);
        ok(String.valueOf(map(js).get("sources")).equals("[file:///app/ui/li%20st.lynj]"), "The file on disk: " + map(js).get("sources"));
    }

    /** Every component with handlers in the examples and fixtures has one, so marking breaks no code. */
    private static void fixturesHaveMaps() throws Exception {
        int n = 0;
        for (String root : new String[] { "examples", "test/fixtures" }) {
            List<Path> files = new ArrayList<>();
            try (java.util.stream.Stream<Path> s = Files.walk(Paths.get(root))) { s.filter(p -> p.toString().endsWith(".lynj")).sorted().forEach(files::add); }
            for (Path p : files) {
                FileCompiler.CompiledFile cf;
                try {
                    cf = compile(Java8.readString(p), p.toAbsolutePath().toString(), true);
                } catch (LynErrors.CompileError refused) { // a fixture of one
                    continue;
                }
                for (Analyzer.CompDef c : cf.analysis().components()) {
                    boolean handlers = cf.jsComponents().get(c.name).contains("(s, p, e) =>");
                    if (handlers) n++;
                    ok(!handlers || cf.debugJs().containsKey(c.name), p + ": <" + c.name + "> has no source map");
                }
            }
        }
        ok(n > 60, "components with handlers: " + n);
    }

    private static String get(String url, String... headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        for (int i = 0; i < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
        InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
        String body = in == null ? "" : new String(Java8.readAllBytes(in), StandardCharsets.UTF_8);
        return c.getResponseCode() + " " + c.getHeaderField("X-Lyn-Project") + "\n" + body;
    }

    private static void onlyForTheLocalDeveloper() throws Exception {
        for (boolean dev : new boolean[] { true, false }) {
            LynConfig cfg = LynConfig.load(Paths.get("examples/taskboard").toAbsolutePath());
            cfg.dev = dev;
            LynApp app = new LynApp(cfg);
            DevServer srv = new DevServer(app, "127.0.0.1", 0, true).start();
            try {
                String page = get(srv.baseUrl() + "/"), proxied = get(srv.baseUrl() + "/", "X-Forwarded-For", "8.8.8.8");
                ok(page.contains("sourceMappingURL=") == dev, "A map in dev only: dev=" + dev);
                ok(!dev || page.contains("<script data-lyn-components>__lyn.register"), "The map's first line is the script's");
                ok(!proxied.contains("sourceMappingURL=") && proxied.contains("__lyn.register("), "None for a visitor through a proxy");
                String hmr = get(srv.baseUrl() + "/_lyn/hmr");
                ok(hmr.startsWith(dev ? "200 " + LynProject.projectId(cfg.root) + "\n" : "404 null\n"), "X-Lyn-Project in dev only: " + hmr);
                ok(get(srv.baseUrl() + "/_lyn/hmr", "X-Forwarded-For", "8.8.8.8").startsWith("404 null\n"), "... and for the local developer only");
            } finally {
                srv.stop();
                app.project().close();
            }
        }
    }

    private static String cli(String... args) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(buf, true, "UTF-8");
        int code = LynCli.run(args, ps, ps);
        return code + ":" + buf.toString("UTF-8");
    }

    @SuppressWarnings("unchecked")
    private static void vsCodeFilesAndReuse() throws Exception {
        Path tmp = Files.createTempDirectory("lynj-debug-"), dir = tmp.resolve("app");
        ok(cli("new", dir.toString()).startsWith("0:"), "lynj new");
        Map<String, Object> launch = LynJson.parseObject(Java8.readString(dir.resolve(".vscode/launch.json")));
        Map<String, Object> tasks = LynJson.parseObject(Java8.readString(dir.resolve(".vscode/tasks.json")));
        ok(Boolean.TRUE.equals(LynJson.parseObject(Java8.readString(dir.resolve(".vscode/settings.json"))).get("debug.allowBreakpointsEverywhere")), "settings.json");
        Map<String, Map<String, Object>> byLabel = new HashMap<>();
        for (Object t : (List<Object>) tasks.get("tasks")) byLabel.put(String.valueOf(((Map<String, Object>) t).get("label")), (Map<String, Object>) t);
        List<Object> configs = (List<Object>) launch.get("configurations");
        ok(configs.size() == 1, "One option");
        Map<String, Object> browser = (Map<String, Object>) configs.get(0);
        ok("Lyn: browser only".equals(browser.get("name")) && "chrome".equals(browser.get("type")) && "http://127.0.0.1:8084".equals(browser.get("url")), "launch.json: " + browser);
        Map<String, Object> task = byLabel.get(String.valueOf(browser.get("preLaunchTask")));
        ok(task != null && "lynj serve --reuse".equals(task.get("command")), "Its task: " + task);
        Pattern ready = Pattern.compile(String.valueOf(((Map<String, Object>) ((Map<String, Object>) task.get("problemMatcher")).get("background")).get("endsPattern")));

        // An existing file stays
        Java8.writeString(dir.resolve(".vscode/launch.json"), "{}");
        ok(cli("new", dir.toString()).contains("Kept existing") && Java8.readString(dir.resolve(".vscode/launch.json")).equals("{}"), "lynj new keeps launch.json");

        String port;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            port = String.valueOf(s.getLocalPort());
            // Another program has the port
            String taken = cli("serve", dir.toString(), "--port", port);
            ok(taken.startsWith("1:") && taken.contains("127.0.0.1:" + port + " is already in use by another server") && !ready.matcher(taken.substring(2)).find(), "Taken: " + taken);
        }
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buf, true, "UTF-8");
        final String at = port;
        Thread serve = new Thread(() -> LynCli.run(new String[] { "serve", dir.toString(), "--reuse", "--no-worker", "--port", at }, out, out));
        serve.setDaemon(true);
        serve.start();
        try {
            long deadline = System.currentTimeMillis() + 30000;
            while (System.currentTimeMillis() < deadline && !buf.toString("UTF-8").contains("Health:")) Thread.sleep(25);
            ok(matches(ready, buf.toString("UTF-8")), "A free port: it serves, and the task sees it: " + buf.toString("UTF-8"));
            ok(get("http://127.0.0.1:" + port + "/").startsWith("200 "), "... and answers");
            String again = cli("serve", dir.toString(), "--reuse", "--port", port);
            ok(again.startsWith("0:") && matches(ready, again.substring(2)), "The same project: " + again);
            ok(cli("serve", dir.toString(), "--port", port).startsWith("1:"), "Without --reuse it is an error");
            Path other = tmp.resolve("other");
            cli("new", other.toString());
            String not = cli("serve", other.toString(), "--reuse", "--port", port);
            ok(not.startsWith("1:") && not.contains("already in use"), "Another project: " + not);
        } finally {
            serve.interrupt();
            serve.join(5000);
        }
        try (java.util.stream.Stream<Path> s = Files.walk(tmp)) { s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
    }

    /** A task's patterns see one line at a time. */
    private static boolean matches(Pattern p, String output) {
        for (String line : output.split("\n")) if (p.matcher(line).find()) return true;
        return false;
    }
}
