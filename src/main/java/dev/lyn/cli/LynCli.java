package dev.lyn.cli;

import dev.lyn.ui.UiKit;

import dev.lyn.*;
import dev.lyn.LynProject.*;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.lsp.LspServer;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.ServerRegistry;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.service.LynService;
import dev.lyn.util.Java8;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Full-stack Lyn Java CLI (`lynj`) supporting Java 8 through latest JDK.
 */
public final class LynCli {
    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args == null || args.length == 0) {
            printHelp(out);
            return 0;
        }
        String cmd = args[0];
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        try {
            if ("help".equals(cmd) || "-h".equals(cmd) || "--help".equals(cmd)) { printHelp(out); return 0; }
            if ("version".equals(cmd) || "-v".equals(cmd) || "--version".equals(cmd)) {
                out.println("lyn-java " + LynConfig.VERSION + " (Java " + System.getProperty("java.version") + ")");
                return 0;
            }
            if ("new".equals(cmd)) return cmdNew(rest, out, err);
            if ("serve".equals(cmd) || "dev".equals(cmd)) return cmdServe(rest, out, err);
            if ("check".equals(cmd)) return cmdCheck(rest, out, err);
            if ("list".equals(cmd) || "routes".equals(cmd)) return cmdList(rest, out, err);
            if ("compile".equals(cmd)) return cmdCompile(rest, out, err);
            if ("cache".equals(cmd)) return cmdCache(rest, out, err);
            if ("clear".equals(cmd)) return cmdClear(rest, out, err);
            if ("queue:work".equals(cmd)) return cmdQueueWork(rest, out, err);
            if ("schedule:run".equals(cmd)) return cmdScheduleRun(rest, out, err);
            if ("schedule:work".equals(cmd)) return cmdScheduleWork(rest, out, err);
            if (cmd.startsWith("make:")) return cmdMake(cmd.substring(5), rest, out, err);
            if ("ui:list".equals(cmd)) return cmdUiList(rest, out, err);
            if ("ui:add".equals(cmd)) return cmdUiAdd(rest, out, err);
            if ("ui:export".equals(cmd)) return cmdUiExport(rest, out, err);
            if ("ui:install".equals(cmd)) return cmdUiInstall(rest, out, err);
            if ("lsp".equals(cmd)) { new LspServer().runStdio(); return 0; }
            err.println("Unknown command: " + cmd);
            printHelp(err);
            return 1;
        } catch (Throwable ex) {
            err.println("Error: " + ex.getMessage());
            return 1;
        }
    }

    private static int cmdNew(String[] args, PrintStream out, PrintStream err) throws IOException {
        if (args.length == 0) {
            err.println("Usage: lynj new <app-name>");
            return 1;
        }
        Path dir = Paths.get(args[0]).toAbsolutePath().normalize();
        String appName = dir.getFileName().toString();
        Files.createDirectories(dir.resolve("ui/pages"));
        Files.createDirectories(dir.resolve("ui/api"));
        Files.createDirectories(dir.resolve("public"));

        writeNew(out, dir.resolve("lyn.json"), String.join("\n",
            "{",
            "  \"title\": " + LynJson.quote(appName) + ",",
            "  \"ui\": \"ui\",",
            "  \"public\": \"public\",",
            "  \"cache\": \".lyn-cache\",",
            "  \"navigation\": \"spa\",",
            "  \"dev\": true,",
            "  \"studio\": true",
            "}",
            ""
        ));

        writeNew(out, dir.resolve("public/style.css"), String.join("\n",
            "body { font-family: system-ui, sans-serif; max-width: 720px; margin: 48px auto; padding: 0 20px; color: #0f172a; background: #f8fafc; }",
            "button { padding: 8px 16px; border-radius: 8px; border: 1px solid #cbd5e1; background: #ea580c; color: #fff; font-weight: 600; cursor: pointer; }",
            ".card { background: #fff; border: 1px solid #e2e8f0; border-radius: 12px; padding: 24px; }",
            ""
        ));

        writeNew(out, dir.resolve("ui/pages/layout.lynj"), String.join("\n",
            "public LynNode Layout(Map<String, Object> props) {",
            "    Object children = props.get(\"children\");",
            "    return (",
            "        <html lang=\"en\">",
            "        <head>",
            "            <meta charset=\"utf-8\" />",
            "            <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />",
            "            <link rel=\"stylesheet\" href=\"/style.css\" />",
            "        </head>",
            "        <body>",
            "            <main>{children}</main>",
            "        </body>",
            "        </html>",
            "    );",
            "}",
            ""
        ));

        writeNew(out, dir.resolve("ui/pages/index.lynj"), String.join("\n",
            "public Map<String, Object> greet(String name) {",
            "    return mapOf(\"message\", \"Hello from Java, \" + name + \"!\");",
            "}",
            "",
            "public LynNode Home() {",
            "    int count = state(0);",
            "    String note = state(\"Ready\");",
            "    Page.title(\"Home (\" + count + \")\");",
            "",
            "    return (",
            "        <section class=\"card\">",
            "            <h1>Welcome to " + appName + "</h1>",
            "            <p>Count: <strong>{count}</strong> &middot; {note}</p>",
            "            <button onClick={() -> { count = count + 1; }}>Increment</button>",
            "            <button onClick={() -> {",
            "                Object res = greet(\"Lyn Java\");",
            "                note = str(get(res, \"message\"));",
            "            }}>Call Server</button>",
            "        </section>",
            "    );",
            "}",
            ""
        ));

        out.println("Created Lyn Java app in " + dir);
        out.println("Run: lynj serve " + args[0]);
        return 0;
    }

    /** A scaffolded file, unless the directory already has one: "lynj new ." in an existing app must not replace it. */
    private static void writeNew(PrintStream out, Path file, String content) throws IOException {
        if (Files.exists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            out.println("Kept existing " + file);
            return;
        }
        Java8.writeString(file, content);
    }

    /**
     * lynj make:page|component|endpoint|job|middleware NAME [--dir app]: writes one starter file that compiles, and
     * never overwrites one.
     */
    static int cmdMake(String kind, String[] args, PrintStream out, PrintStream err) throws IOException {
        Path dir = Paths.get(".");
        String name = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--dir") && i + 1 < args.length) dir = Paths.get(args[++i]);
            else if (name == null && !args[i].startsWith("-")) name = args[i];
        }
        String usage = "Usage: lynj make:page|component|endpoint|job|middleware <name> [--dir app]";
        if (name == null) { err.println(usage); return 1; }
        LynConfig cfg = LynConfig.load(dir.toAbsolutePath().normalize());
        Path ui = cfg.uiDir;
        Path src = dir.toAbsolutePath().normalize().resolve("src");
        Path file;
        String content;
        String hint = null;
        switch (kind) {
            case "page": {
                // "users/[id]" -> ui/pages/users/[id].lynj with UsersId(int id)
                String route = name.replaceAll("^/+|/+$", "");
                if (!route.matches("[a-z0-9_\\-\\[\\]/.]+") || route.contains("..") || route.isEmpty()) {
                    err.println("make:page takes a path such as about, users/[id] or blog/[...slug]"); return 1;
                }
                String comp = pascal(route.replaceAll("[\\[\\].]", " "));
                List<String> params = new ArrayList<>();
                Matcher pm = Pattern.compile("\\[(?:\\.\\.\\.)?([a-zA-Z_][a-zA-Z0-9_]*)\\]").matcher(route);
                while (pm.find()) params.add(pm.group(1));
                StringBuilder sig = new StringBuilder();
                StringBuilder shown = new StringBuilder();
                for (String p : params) {
                    if (sig.length() > 0) sig.append(", ");
                    sig.append("String ").append(p);
                    shown.append(" {").append(p).append("}");
                }
                file = ui.resolve("pages").resolve(route + ".lynj");
                content = String.join("\n",
                    "public LynNode " + comp + "(" + sig + ") {",
                    "    Page.title(\"" + comp + "\");",
                    "    return (<section><h1>" + comp + "</h1><p>" + shown.toString().trim() + "</p></section>);",
                    "}", "");
                break;
            }
            case "component": {
                if (!name.matches("[A-Z][A-Za-z0-9]*")) { err.println("make:component takes a name such as UserCard"); return 1; }
                file = ui.resolve("components").resolve(name + ".lynj");
                content = String.join("\n",
                    "public LynNode " + name + "(String title, LynNode children) {",
                    "    return (<div class=\"" + kebab(name) + "\"><h2>{title}</h2>{children}</div>);",
                    "}", "");
                break;
            }
            case "endpoint": {
                if (!name.matches("[a-z][a-z0-9_\\-]*")) { err.println("make:endpoint takes a name such as reports"); return 1; }
                String fn = camel(name);
                file = ui.resolve("api").resolve(name + ".lynj");
                content = String.join("\n",
                    "@Route(\"/api/" + name + "\")",
                    "public Map<String, Object> " + fn + "List() {",
                    "    return mapOf(\"items\", listOf());",
                    "}",
                    "",
                    "@Route(value = \"/api/" + name + "\", methods = {\"POST\"})",
                    "public Map<String, Object> " + fn + "Create(LynRequest req) {",
                    "    Map<String, Object> data = validate(req.jsonMap(), stringMap(\"name\", \"required|max:120\"));",
                    "    return mapOf(\"ok\", true, \"name\", data.get(\"name\"));",
                    "}", "");
                break;
            }
            case "job": {
                if (!name.matches("[A-Z][A-Za-z0-9]*")) { err.println("make:job takes a class name such as SendReport"); return 1; }
                String jobName = kebab(name).replace('-', '.');
                file = src.resolve(name + "Job.java");
                content = String.join("\n",
                    "package dev.lyn.compiled;",
                    "",
                    "import dev.lyn.queue.LynQueue;",
                    "import java.util.Map;",
                    "",
                    "/** Queue job \"" + jobName + "\": LynQueue.dispatch(\"" + jobName + "\", payload). */",
                    "public final class " + name + "Job {",
                    "    public static final String NAME = \"" + jobName + "\";",
                    "",
                    "    /** Call from AppSetup.configure. */",
                    "    public static void register() {",
                    "        LynQueue.define(NAME, 3, (payload, job) -> handle(payload, job));",
                    "    }",
                    "",
                    "    static Object handle(Map<String, Object> payload, LynQueue.JobContext job) {",
                    "        job.progress(100, \"done\");",
                    "        return \"done\";",
                    "    }",
                    "}", "");
                hint = "Add " + name + "Job.register(); to AppSetup.configure(app)";
                break;
            }
            case "middleware": {
                if (!name.matches("[A-Z][A-Za-z0-9]*")) { err.println("make:middleware takes a class name such as Audit"); return 1; }
                file = src.resolve(name + ".java");
                content = String.join("\n",
                    "package dev.lyn.compiled;",
                    "",
                    "import dev.lyn.http.LynApp;",
                    "import dev.lyn.http.LynRequest;",
                    "import dev.lyn.http.LynResponse;",
                    "import java.util.function.Function;",
                    "",
                    "/** Use as @Middleware(" + name + ".class) on a page, layout, endpoint or server function, or app.use(new " + name + "()). */",
                    "public final class " + name + " implements LynApp.Middleware {",
                    "    @Override",
                    "    public LynResponse apply(LynRequest req, Function<LynRequest, LynResponse> next) {",
                    "        return next.apply(req);",
                    "    }",
                    "}", "");
                break;
            }
            default:
                err.println("Unknown generator make:" + kind);
                err.println(usage);
                return 1;
        }
        if (Files.exists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            err.println(file + " already exists: nothing written");
            return 1;
        }
        Files.createDirectories(file.getParent());
        Java8.writeString(file, content);
        out.println("Created " + file);
        if (hint != null) out.println(hint);
        return 0;
    }

    private static String pascal(String s) {
        StringBuilder b = new StringBuilder();
        for (String part : s.split("[^A-Za-z0-9]+")) {
            if (part.isEmpty()) continue;
            b.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        String r = b.length() == 0 ? "Page" : b.toString();
        return Character.isDigit(r.charAt(0)) ? "P" + r : r;
    }

    private static String camel(String s) {
        String p = pascal(s);
        return Character.toLowerCase(p.charAt(0)) + p.substring(1);
    }

    private static String kebab(String s) {
        return s.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }

    private static int cmdServe(String[] args, PrintStream out, PrintStream err) throws Exception {
        Path dir = Paths.get(".");
        String host = "127.0.0.1";
        int port = 8084;
        boolean forceProd = false;
        boolean serviceOnly = false;
        boolean noWorker = false;
        String splitSpec = null;

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--port") && i + 1 < args.length) port = Integer.parseInt(args[++i]);
            else if (a.startsWith("--port=")) port = Integer.parseInt(a.substring(7));
            else if (a.equals("--host") && i + 1 < args.length) host = args[++i];
            else if (a.startsWith("--host=")) host = a.substring(7);
            else if (a.equals("--prod")) forceProd = true;
            else if (a.equals("--service")) serviceOnly = true;
            else if (a.equals("--no-worker")) noWorker = true;
            else if (a.equals("--split") && i + 1 < args.length) splitSpec = args[++i];
            else if (a.startsWith("--split=")) splitSpec = a.substring(8);
            else if (!a.startsWith("-")) dir = Paths.get(a);
        }

        if (forceProd) LynConfig.markProduction(); // before load(): --prod means production everywhere (secrets, Studio)
        LynConfig cfg = LynConfig.load(dir);
        if (forceProd) {
            cfg.dev = false;
            cfg.studio = false; // Studio is a development tool: never served by --prod
            String appSecret = dev.lyn.env.LynEnv.get("LYN_APP_SECRET");
            if (appSecret == null || appSecret.isEmpty()) {
                err.println("WARNING: LYN_APP_SECRET is not set: signing or reading sessions will fail in production.");
            }
        }
        if (serviceOnly) cfg.serviceOnly = true;
        if (cfg.serviceOnly && LynService.serviceSecret() == null) {
            err.println("A service node (--service / \"service_only\": true) needs LYN_SERVICE_SECRET to verify callers.");
            return 1;
        }

        if (splitSpec != null && !Java8.isBlank(splitSpec)) {
            for (String entry : splitSpec.split(",")) {
                int eq = entry.indexOf('=');
                if (eq > 0) {
                    LynService.registerService(entry.substring(0, eq).trim(), entry.substring(eq + 1).trim());
                }
            }
            out.println("  Split services: " + LynService.services());
        }

        LynApp app = new LynApp(cfg);
        DevServer server = new DevServer(app, host, port, true);
        server.start();
        out.println("Lyn Java " + LynConfig.VERSION + " serving " + cfg.root + " (Java " + System.getProperty("java.version") + ")");
        out.println("  App:    " + server.baseUrl() + "/");
        if (cfg.studioEnabled()) {
            out.println("  Studio:        " + server.baseUrl() + "/_lyn/studio" + (cfg.studioRemote ? "" : " (loopback clients only)"));
        }
        if (app.adminPanel() != null) {
            out.println("  Lyn Admin UI:  " + server.baseUrl() + app.adminPanel().prefix());
        }
        if (cfg.hmrEnabled()) {
            out.println("  HMR:           " + server.baseUrl() + "/_lyn/hmr (SSE push + poll fallback)");
        }
        if (cfg.dev && !LynApp.isLoopback(host)) {
            err.println("WARNING: dev mode (hot reload, Studio, detailed errors) on non-loopback host " + host + "; use --prod to deploy.");
        }
        out.println("  Health: " + server.baseUrl() + "/_lyn/health");
        Thread worker = null;
        if (cfg.queueWorker && !noWorker) {
            worker = startQueueWorker(500, err);
            out.println("  Queue:  worker running in this process (" + (LynQueue.manager().storageDir() != null
                ? LynQueue.manager().storageDir() : "in memory") + "; --no-worker to leave it to lynj queue:work)");
        }

        final Thread workerThread = worker;
        Thread hook = new Thread(() -> {
            if (workerThread != null) workerThread.interrupt();
            server.stop();
        });
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            Thread.currentThread().join();
        } catch (InterruptedException stop) {
            // Embedded use (tests, tools): interrupting the thread that runs serve stops the server and its worker
            hook.run();
            try { Runtime.getRuntime().removeShutdownHook(hook); } catch (IllegalStateException ignored) {}
        }
        return 0;
    }

    private static int cmdCheck(String[] args, PrintStream out, PrintStream err) {
        Path dir = Paths.get(".");
        String format = "text";
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--format") && i + 1 < args.length) format = args[++i];
            else if (a.startsWith("--format=")) format = a.substring(9);
            else if (!a.startsWith("-")) dir = Paths.get(a);
        }

        LynProject proj = new LynProject(LynConfig.load(dir));
        CheckResult res = proj.checkAll();

        if ("json".equals(format)) {
            out.println(LynJson.stringify(Java8.linkedMap(
                "ok", res.ok(), "files", res.files(), "diagnostics", res.diagnostics()
            )));
        } else if ("github".equals(format)) {
            for (Map<String, Object> d : res.diagnostics()) {
                out.println("::error file=" + d.get("file") + ",line=" + d.get("line") + ",col=" + d.get("col") + "::" + d.get("message"));
            }
        } else {
            if (res.ok()) {
                out.println("OK: " + res.files() + " .lynj files compiled cleanly (" + proj.components().size()
                    + " components, " + proj.pageRoutes().size() + " pages, " + proj.endpoints().size() + " endpoints)");
            } else {
                for (Map<String, Object> d : res.diagnostics()) {
                    err.println(d.get("file") + ":" + d.get("line") + ":" + d.get("col") + ": " + d.get("message"));
                }
            }
        }
        return res.ok() ? 0 : 1;
    }

    private static int cmdList(String[] args, PrintStream out, PrintStream err) {
        Path dir = Paths.get(".");
        boolean json = false;
        for (String a : args) {
            if (a.equals("--json")) json = true;
            else if (!a.startsWith("-")) dir = Paths.get(a);
        }

        LynProject proj = LynProject.fromDir(dir);
        if (json) {
            List<Map<String, Object>> pages = new ArrayList<>();
            for (PageRoute r : proj.pageRoutes()) {
                pages.add(Java8.linkedMap("pattern", r.pattern(), "component", r.comp(), "file", r.file()));
            }
            List<Map<String, Object>> eps = new ArrayList<>();
            for (EndpointRoute e : proj.endpoints()) {
                eps.add(Java8.linkedMap("methods", e.methods(), "pattern", e.pattern(), "name", e.name()));
            }
            List<String> rpcs = new ArrayList<>();
            List<String> mesh = new ArrayList<>();
            for (ServerRegistry.Entry fn : proj.serverRegistry().all()) (fn.browser() ? rpcs : mesh).add(fn.name());

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("pages", pages);
            data.put("endpoints", eps);
            data.put("components", new ArrayList<>(proj.components().keySet()));
            data.put("serverFunctions", rpcs);
            data.put("meshFunctions", mesh);
            out.println(LynJson.stringify(data));
            return 0;
        }

        out.println("Pages (" + proj.pageRoutes().size() + "):");
        for (PageRoute r : proj.pageRoutes()) out.printf("  GET   %-24s -> %s%n", r.pattern(), r.comp());
        out.println("Endpoints (" + proj.endpoints().size() + "):");
        for (EndpointRoute e : proj.endpoints()) out.printf("  %-5s %-24s -> %s()%n", String.join(",", e.methods()), e.pattern(), e.name());
        List<ServerRegistry.Entry> rpcs = proj.serverRegistry().browserCalled();
        out.println("Server Functions (" + rpcs.size() + "):");
        for (ServerRegistry.Entry fn : rpcs) out.println("  RPC   " + fn.name() + "()");
        List<ServerRegistry.Entry> mesh = new ArrayList<>(proj.serverRegistry().all());
        mesh.removeAll(rpcs);
        if (!mesh.isEmpty()) {
            out.println("Mesh-only functions (" + mesh.size() + ", signed LynService.call only):");
            for (ServerRegistry.Entry fn : mesh) out.println("  MESH  " + fn.name() + "()");
        }
        return 0;
    }

    private static int cmdCompile(String[] args, PrintStream out, PrintStream err) throws IOException {
        Path file = null;
        boolean emitJs = false;
        for (String a : args) {
            if (a.equals("--js")) emitJs = true;
            else if (!a.startsWith("-")) file = Paths.get(a);
        }
        if (file == null) {
            err.println("Usage: lynj compile <file.lynj> [--js]");
            return 1;
        }
        FileCompiler.CompiledFile cf = FileCompiler.compileFile(file, null);
        if (emitJs) {
            for (Map.Entry<String, String> e : cf.jsComponents().entrySet()) {
                out.println("// Component: " + e.getKey());
                out.println(e.getValue());
            }
        } else {
            out.println(cf.javaCode());
        }
        return 0;
    }

    private static int cmdCache(String[] args, PrintStream out, PrintStream err) {
        Path dir = args.length > 0 ? Paths.get(args[0]) : Paths.get(".");
        LynProject proj = LynProject.fromDir(dir);
        int n = proj.writeCache();
        out.println("Cached " + n + " compiled .lynj files to " + proj.config().cacheDir);
        return 0;
    }

    private static int cmdClear(String[] args, PrintStream out, PrintStream err) {
        Path dir = args.length > 0 ? Paths.get(args[0]) : Paths.get(".");
        LynProject proj = new LynProject(LynConfig.load(dir));
        proj.clearCache();
        out.println("Cleared cache at " + proj.config().cacheDir);
        return 0;
    }

    /**
     * Loads the project in dir the way `serve` does, so its bootstrap (src/AppSetup.configure) runs: that is where
     * LynQueue.define(...), LynQueue.useDirectory(...) and LynSchedule tasks live. Null when dir holds no project.
     */
    static LynApp loadApp(Path dir, PrintStream err) {
        LynConfig cfg = LynConfig.load(dir);
        if (!Files.isRegularFile(cfg.root.resolve("lyn.json")) && !Files.isDirectory(cfg.uiDir)) {
            err.println("No Lyn project in " + cfg.root.toAbsolutePath().normalize() + " (no lyn.json or ui/): only jobs and tasks "
                + "defined in this process run. Pass the project folder: lynj queue:work <dir>");
            return null;
        }
        return new LynApp(cfg);
    }

    /** A daemon thread working the queue every pollMs, as `lynj serve` runs it; interrupt it to stop. */
    public static Thread startQueueWorker(long pollMs, PrintStream err) {
        Thread t = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    LynQueue.workOnce();
                } catch (Throwable e) {
                    err.println("[lyn] queue worker: " + dev.lyn.util.LogText.line(String.valueOf(e)));
                }
                try { Thread.sleep(pollMs); } catch (InterruptedException ie) { break; }
            }
        }, "lyn-queue-worker");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static int cmdQueueWork(String[] args, PrintStream out, PrintStream err) {
        String queueDir = null;
        Path dir = Paths.get(".");
        boolean once = false;
        long sleepMs = 500;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--dir") && i + 1 < args.length) queueDir = args[++i];
            else if (a.startsWith("--dir=")) queueDir = a.substring(6);
            else if (a.equals("--once")) once = true;
            else if (a.startsWith("--sleep=")) sleepMs = Math.max(10, Long.parseLong(a.substring(8)));
            else if (!a.startsWith("-")) dir = Paths.get(a);
        }
        loadApp(dir, err);
        if (queueDir != null) LynQueue.useDirectory(Paths.get(queueDir));
        else if (LynQueue.manager().storageDir() == null) LynQueue.useDirectory(Paths.get(".lyn-queue"));
        Path where = LynQueue.manager().storageDir();
        out.println("Working jobs in " + where + " (handlers: " + String.join(", ", LynQueue.manager().handlerNames()) + ")");
        int processed = LynQueue.workOnce();
        out.println("Processed " + processed + " job(s) from " + where);
        if (!once) {
            while (!Thread.currentThread().isInterrupted()) {
                try { Thread.sleep(sleepMs); } catch (InterruptedException ie) { break; }
                int n = LynQueue.workOnce();
                if (n > 0) out.println("Processed " + n + " job(s)");
            }
        }
        return 0;
    }

    private static int cmdScheduleRun(String[] args, PrintStream out, PrintStream err) {
        Path dir = Paths.get(".");
        for (String a : args) if (!a.startsWith("-")) dir = Paths.get(a);
        loadApp(dir, err);
        List<String> ran = LynSchedule.runDue();
        out.println("Ran " + ran.size() + " due scheduled task(s)");
        return 0;
    }

    /** Loads the app once, then runs its due tasks at the start of every minute (each minute in its own thread). */
    private static int cmdScheduleWork(String[] args, PrintStream out, PrintStream err) {
        Path dir = Paths.get(".");
        for (String a : args) if (!a.startsWith("-")) dir = Paths.get(a);
        loadApp(dir, err);
        out.println("Running " + LynSchedule.tasks().size() + " scheduled task(s) every minute (Ctrl+C to stop)");
        while (!Thread.currentThread().isInterrupted()) {
            long now = System.currentTimeMillis();
            try { Thread.sleep(60_000L - now % 60_000L + 50); } catch (InterruptedException ie) { break; }
            java.time.ZonedDateTime tick = java.time.ZonedDateTime.now();
            Thread t = new Thread(() -> {
                try {
                    List<String> ran = LynSchedule.runDue(tick);
                    if (!ran.isEmpty()) out.println("[" + tick.toLocalTime().withNano(0) + "] ran " + String.join(", ", ran));
                } catch (Throwable e) {
                    err.println("[lyn] scheduled task failed: " + dev.lyn.util.LogText.line(String.valueOf(e)));
                }
            }, "lyn-schedule-" + tick.toLocalTime().withNano(0));
            t.setDaemon(true);
            t.start();
        }
        return 0;
    }

    // --- Pre-built UI components (dev.lyn.ui.UiKit) ---

    /** Splits arguments into positionals and --flag / --key=value options. */
    private static Map<String, String> uiFlags(String[] args, List<String> positional) {
        Map<String, String> flags = new LinkedHashMap<>();
        for (String a : args) {
            if (a.startsWith("--")) {
                int eq = a.indexOf('=');
                if (eq > 2) flags.put(a.substring(2, eq), a.substring(eq + 1));
                else flags.put(a.substring(2), "true");
            } else {
                positional.add(a);
            }
        }
        return flags;
    }

    /** ui/components of the project in dir (its lyn.json "ui" setting decides where ui/ is). */
    private static Path uiComponentsDir(String dir) {
        return UiKit.componentsDir(LynConfig.load(Paths.get(dir != null ? dir : ".")).uiDir);
    }

    private static int cmdUiList(String[] args, PrintStream out, PrintStream err) {
        out.println("Pre-built Lyn UI components:");
        out.println();
        for (UiKit.Entry e : UiKit.catalog().values()) {
            out.println(String.format("  %-13s v%-6s %s", e.name, e.version, e.description));
            out.println(String.format("  %-21s Tags: %s", "", String.join(", ", e.tags)));
            out.println();
        }
        out.println("Add one to your project:   lynj ui:add <Component> [dir]   (or --all)");
        out.println("Export your own to share:  lynj ui:export <file.lynj> [--out=dist/ui/Name.lyn-ui.json]");
        out.println("Install a shared bundle:   lynj ui:install <bundle.lyn-ui.json> [dir]");
        return 0;
    }

    private static int cmdUiAdd(String[] args, PrintStream out, PrintStream err) {
        List<String> pos = new ArrayList<>();
        Map<String, String> flags = uiFlags(args, pos);
        boolean all = flags.containsKey("all");
        if (pos.isEmpty() && !all) {
            err.println("Usage: lynj ui:add <Component> [dir] [--force]   |   lynj ui:add --all [dir] [--force]");
            err.println("Components: " + String.join(", ", UiKit.catalog().keySet()));
            return 1;
        }
        List<String> names = all ? new ArrayList<>(UiKit.catalog().keySet()) : Collections.singletonList(pos.get(0));
        String dir = all ? (pos.isEmpty() ? null : pos.get(0)) : (pos.size() > 1 ? pos.get(1) : null);
        Path dest = uiComponentsDir(dir);
        for (String n : names) {
            Path p = UiKit.add(n, dest, flags.containsKey("force"));
            out.println("Added UI component: " + p);
        }
        out.println("Use it from any page, e.g. <" + UiKit.find(names.get(0)).name + " ... />");
        return 0;
    }

    private static int cmdUiExport(String[] args, PrintStream out, PrintStream err) {
        List<String> pos = new ArrayList<>();
        Map<String, String> flags = uiFlags(args, pos);
        if (pos.isEmpty()) {
            err.println("Usage: lynj ui:export <file.lynj> [--out=path.lyn-ui.json] [--name=..] [--version=1.0.0] [--author=..] [--description=..] [--tags=a,b]");
            return 1;
        }
        Path file = Paths.get(pos.get(0));
        String name = flags.containsKey("name") ? flags.get("name") : file.getFileName().toString().replaceFirst("\\.lynj$", "");
        Path outFile = flags.containsKey("out") ? Paths.get(flags.get("out")) : Paths.get("dist", "ui", name + ".lyn-ui.json");
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("name", name);
        for (String k : Arrays.asList("version", "author", "description", "license")) if (flags.containsKey(k)) meta.put(k, flags.get(k));
        if (flags.containsKey("tags")) {
            List<Object> tags = new ArrayList<>();
            for (String t : flags.get("tags").split(",")) if (!t.trim().isEmpty()) tags.add(t.trim());
            meta.put("tags", tags);
        }
        Map<String, Object> bundle = UiKit.export(file, outFile, meta);
        out.println("Exported shareable UI bundle: " + outFile);
        out.println("  Components: " + String.join(", ", (List<String>) castList(bundle.get("components"))));
        return 0;
    }

    @SuppressWarnings("unchecked")
    private static List<String> castList(Object o) { return (List<String>) o; }

    private static int cmdUiInstall(String[] args, PrintStream out, PrintStream err) {
        List<String> pos = new ArrayList<>();
        Map<String, String> flags = uiFlags(args, pos);
        if (pos.isEmpty()) {
            err.println("Usage: lynj ui:install <bundle.lyn-ui.json> [dir] [--force]");
            return 1;
        }
        Path p = UiKit.install(pos.get(0), uiComponentsDir(pos.size() > 1 ? pos.get(1) : null), flags.containsKey("force"));
        out.println("Installed UI component: " + p);
        return 0;
    }

    private static void printHelp(PrintStream out) {
        out.println(String.join("\n",
            "lyn-java (lynj) " + LynConfig.VERSION + " — Zero-dependency full-stack JSX-in-Java 8+ framework",
            "",
            "Usage:",
            "  lynj new <name>                       Scaffold a new .lynj project",
            "  lynj serve [dir] [--port 8084] [--host 127.0.0.1] [--prod] [--service] [--no-worker] [--split=svc=url,...]",
            "  lynj check [dir] [--format text|json|github]",
            "  lynj list [dir] [--json]              List pages, endpoints & server RPCs",
            "  lynj compile <file.lynj> [--js]       Print compiled Java SSR or JS island code",
            "  lynj cache [dir]                      Pre-emit compiled Java sources to cacheDir",
            "  lynj clear [dir]                      Remove compiled cache",
            "  lynj queue:work [dir] [--dir .lyn-queue] [--once]   Run the app's queued jobs (loads src/AppSetup)",
            "  lynj schedule:run [dir]               Run the app's due LynSchedule tasks once (loads src/AppSetup)",
            "  lynj schedule:work [dir]              Keep running the app's tasks every minute",
            "  lynj make:page users/[id]             Write a starter file (also make:component, make:endpoint,",
            "                                        make:job, make:middleware; --dir app; never overwrites)",
            "  lynj ui:list                          List the pre-built UI components",
            "  lynj ui:add <Component>|--all [dir] [--force]   Copy one into ui/components/",
            "  lynj ui:export <file.lynj> [--out=..]  Package a component as a .lyn-ui.json bundle",
            "  lynj ui:install <bundle.lyn-ui.json> [dir] [--force]",
            "  lynj lsp                              Start stdio LSP 3.17 language server",
            "  lynj version                          Show lyn-java & JDK versions"
        ));
    }
}
