package dev.lyn.cli;

import dev.lyn.compiler.SourceFile;
import dev.lyn.*;
import dev.lyn.LynProject.*;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.db.LynDb;
import dev.lyn.db.MigrationName;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.lsp.LspServer;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.ServerRegistry;
import dev.lyn.studio.Activity;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.service.LynService;
import dev.lyn.ui.CrudScaffold;
import dev.lyn.ui.RemoteRegistry;
import dev.lyn.ui.UiKit;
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
        Commands.Command command = Commands.find(args[0]);
        if (command == null) {
            err.println(Commands.unknown(args[0]));
            return 1;
        }
        String cmd = command.name;
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        if (rest.length > 0 && (rest[0].equals("--help") || rest[0].equals("-h"))) {
            out.println("Usage: " + command.usage);
            return 0;
        }
        String problem = Commands.problem(command, rest);
        if (problem != null) {
            err.println(problem);
            return 1;
        }
        rest = Commands.joined(command, rest);
        try {
            if (cmd.startsWith("make:") && !cmd.equals("make:crud")) return cmdMake(cmd.substring(5), rest, out, err);
            switch (cmd) {
                case "help": printHelp(out); return 0;
                case "version":
                    out.println("lyn-java " + LynConfig.VERSION + " (Java " + System.getProperty("java.version") + ")");
                    return 0;
                case "new": return cmdNew(rest, out, err);
                case "serve": return cmdServe(rest, out, err);
                case "check": return cmdCheck(rest, out, err);
                case "build": return cmdBuild(rest, out, err);
                case "list": return cmdList(rest, out, err);
                case "compile": return cmdCompile(rest, out, err);
                case "cache": return cmdCache(rest, out, err);
                case "clear": return cmdClear(rest, out, err);
                case "queue:work": return cmdQueueWork(rest, out, err);
                case "queue:failed": return cmdQueueFailed(rest, out, err);
                case "schedule:list": return cmdScheduleList(rest, out, err);
                case "schedule:run": return cmdScheduleRun(rest, out, err);
                case "schedule:work": return cmdScheduleWork(rest, out, err);
                case "split:plan": return cmdSplitPlan(rest, out, err);
                case "make:crud": return cmdUiCrud(rest, out, err);
                case "ui:list": return cmdUiList(rest, out, err);
                case "ui:add": return cmdUiAdd(rest, out, err);
                case "ui:export": return cmdUiExport(rest, out, err);
                case "ui:install": return cmdUiInstall(rest, out, err);
                case "lsp": new LspServer().runStdio(); return 0;
                default: return cmdMigrate(cmd, rest, out, err);
            }
        } catch (Throwable ex) {
            err.println("Error: " + reason(ex));
            return 1;
        }
    }

    /** What went wrong in words: a file system error's own message is only the path. */
    private static String reason(Throwable ex) {
        if (ex instanceof java.nio.file.AccessDeniedException) return "no permission to write " + ex.getMessage();
        if (ex instanceof java.nio.file.FileAlreadyExistsException) return ex.getMessage() + " is a file, not a folder";
        if (ex instanceof java.nio.file.NoSuchFileException) return "no such file: " + ex.getMessage();
        return ex.getMessage() != null ? ex.getMessage() : ex.toString();
    }

    /** The folder of an app: the one named, else this one or the nearest above it with a lyn.json. */
    private static Path appFolder(String named) throws NoApp {
        Path start = Paths.get(named != null ? named : ".").toAbsolutePath().normalize();
        if (isApp(start)) return named != null ? Paths.get(named) : Paths.get(".");
        for (Path p = start.getParent(); named == null && p != null; p = p.getParent()) if (Files.isRegularFile(p.resolve("lyn.json"))) return p;
        throw new NoApp(start, named == null);
    }

    /** An app has a lyn.json; one made before there was any has its pages in ui/. */
    private static boolean isApp(Path dir) { return Files.isRegularFile(dir.resolve("lyn.json")) || Files.isDirectory(LynConfig.load(dir).uiDir); }

    private static final class NoApp extends IllegalStateException {
        NoApp(Path dir, boolean looked) {
            super("There is no lyn.json in " + dir + (looked ? " or above" : "") + ": " + self() + " new my-app makes an app");
        }
    }

    /** The first word that isn't an option: the folder of the app. */
    private static String word(String[] args) {
        for (String a : args) if (!a.startsWith("-")) return a;
        return null;
    }

    /**
     * How to start this program from any folder: lynj, when that is what the PATH has under this name, else its whole
     * path (bin/lynj says where it is), else java with this classpath.
     */
    static String self() { return self(System.getProperty("lyn.command"), System.getenv("PATH")); }

    static String self(String launcher, String path) {
        if (launcher == null || launcher.isEmpty()) {
            List<String> cp = new ArrayList<>();
            for (String p : System.getProperty("java.class.path", "").split(File.pathSeparator)) if (!p.isEmpty()) cp.add(Paths.get(p).toAbsolutePath().normalize().toString());
            return "java -cp " + shellQuoted(String.join(File.pathSeparator, cp)) + " " + LynCli.class.getName();
        }
        Path self = Paths.get(launcher);
        for (String dir : (path == null ? "" : path).split(File.pathSeparator)) {
            if (dir.isEmpty()) continue;
            Path there = Paths.get(dir, "lynj");
            if (!Files.isExecutable(there) || Files.isDirectory(there)) continue;
            try { if (there.toRealPath().equals(self.toRealPath())) return "lynj"; } catch (IOException gone) { /* another one */ }
            break; // the shell would start that one
        }
        return shellQuoted(self.toAbsolutePath().normalize().toString());
    }

    /** A word as a shell reads it back: 'my shop'. */
    static String shellQuoted(String s) { return s.matches("[A-Za-z0-9_@%+=:,./-]+") && !s.startsWith("-") ? s : "'" + s.replace("'", "'\\''") + "'"; }

    private static int cmdNew(String[] args, PrintStream out, PrintStream err) throws IOException {
        String name = null, ext = SourceFile.DEFAULT, preset = "default";
        for (String a : args) {
            if (a.startsWith("--ext=")) ext = a.substring(6);
            else if (a.startsWith("--")) {
                if (!preset.equals("default") && !preset.equals(a.substring(2))) { err.println("lynj new makes one kind of app: --" + preset + " or " + a); return 1; }
                preset = a.substring(2);
            }
            else if (!a.trim().isEmpty()) name = a;
        }
        if (name == null) {
            err.println("Usage: " + Commands.find("new").usage);
            return 1;
        }
        SourceFile.checked(ext);
        Path dir = Paths.get(name).toAbsolutePath().normalize();
        if (Files.isRegularFile(dir)) { err.println(dir + " is a file, not a folder"); return 1; }
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> there = Files.newDirectoryStream(dir)) {
                for (Path p : there) {
                    if (p.getFileName().toString().equals(".git")) continue;
                    err.println("There are files in " + dir + " already (" + p.getFileName() + "): lynj new needs an empty folder. Nothing was written.");
                    return 1;
                }
            }
        }
        for (Map.Entry<String, String> f : Starters.files(preset, LynConfig.titleOf(dir), ext).entrySet()) {
            Path file = dir.resolve(f.getKey());
            Files.createDirectories(file.getParent());
            if (f.getKey().equals(".env")) Java8.writePrivate(file, f.getValue()); // it holds APP_KEY
            else Java8.writeString(file, f.getValue());
        }
        out.println("Created a new Lyn Java app in " + dir);
        out.println();
        out.println("Next:");
        if (!dir.equals(Paths.get("").toAbsolutePath().normalize())) out.println("  cd " + shellQuoted(Paths.get(name).isAbsolute() ? dir.toString() : name.startsWith("-") ? "./" + name : name));
        if (Starters.hasAccounts(preset)) out.println("  " + self() + " migrate");
        out.println("  " + self() + " serve");
        out.println();
        out.println("App:    http://127.0.0.1:8080" + (preset.equals("api") ? "/api/ping" : "/"));
        out.println("Studio: http://127.0.0.1:8080/_lyn/studio");
        if (!LynDb.sqliteAvailable()) out.println("\n" + LynDb.SQLITE_MISSING + (Starters.hasAccounts(preset) ? "" : " This app starts without it, as long as it uses no database."));
        return 0;
    }

    /** Where make:job and make:middleware write: app/, or src/ in a project from before it that has no app/. */
    private static Path codeDir(LynConfig cfg) {
        Path app = cfg.root.resolve("app"), src = cfg.root.resolve("src");
        return cfg.javaDirs().contains(app) && (Files.isDirectory(app) || cfg.oldNamesNotice() == null || !Files.isDirectory(src)) ? app : src;
    }

    /**
     * lynj make:page|component|endpoint|job|middleware|migration NAME [--dir app]: writes one starter file that compiles, and
     * never overwrites one.
     */
    static int cmdMake(String kind, String[] args, PrintStream out, PrintStream err) throws IOException {
        String name = word(args), in = null;
        for (String a : args) if (a.startsWith("--dir=")) in = a.substring(6);
        if (name == null) { err.println("Usage: " + Commands.find("make:" + kind).usage); return 1; }
        Path dir = appFolder(in);
        LynConfig cfg = LynConfig.load(dir.toAbsolutePath().normalize());
        Path ui = cfg.uiDir;
        Path app = codeDir(cfg);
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
                if (cfg.pagesDir() == null) { err.println("lyn.json says \"pages\": false: pages come from @Route here"); return 1; }
                file = SourceFile.target(cfg.pagesDir(), route, cfg.extension);
                content = String.join("\n",
                    "public LynNode " + comp + "(" + sig + ") {",
                    "    Page.title(\"" + comp + "\");",
                    "    return (<section><h1>" + comp + "</h1><p>" + shown.toString().trim() + "</p></section>);",
                    "}", "");
                break;
            }
            case "component": {
                if (!name.matches("[A-Z][A-Za-z0-9]*")) { err.println("make:component takes a name such as UserCard"); return 1; }
                file = SourceFile.target(cfg.componentsDir(), name, cfg.extension);
                content = String.join("\n",
                    "public LynNode " + name + "(String title, LynNode children) {",
                    "    return (<div class=\"" + kebab(name) + "\"><h2>{title}</h2>{children}</div>);",
                    "}", "");
                break;
            }
            case "endpoint": {
                if (!name.matches("[a-z][a-z0-9_\\-]*")) { err.println("make:endpoint takes a name such as reports"); return 1; }
                String fn = camel(name);
                file = SourceFile.target(ui.resolve("api"), name, cfg.extension);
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
                file = app.resolve(name + "Job.java");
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
            case "migration": {
                if (!name.matches("[a-z][a-z0-9_]*")) { err.println("make:migration takes a name such as create_notes or add_done_to_notes"); return 1; }
                String cls = MigrationName.next(cfg.migrationsDir, name);
                file = cfg.migrationsDir.resolve(cls + ".java");
                Matcher cm = Pattern.compile("create_([a-z0-9_]+?)(?:_table)?").matcher(name);
                Matcher am = Pattern.compile("add_([a-z0-9_]+)_to_([a-z0-9_]+)").matcher(name);
                String up, down;
                if (am.matches()) {
                    up = "LynDb.Schema.table(db, \"" + am.group(2) + "\", t -> t.string(\"" + am.group(1) + "\").nullable());";
                    down = "LynDb.Schema.table(db, \"" + am.group(2) + "\", t -> t.dropColumn(\"" + am.group(1) + "\"));";
                } else {
                    String table = cm.matches() ? cm.group(1) : name;
                    up = String.join("\n",
                        "LynDb.Schema.create(db, \"" + table + "\", t -> {",
                        "            t.id();",
                        "            t.string(\"title\");",
                        "            t.timestamps();",
                        "        });");
                    down = "LynDb.Schema.drop(db, \"" + table + "\");";
                }
                content = String.join("\n",
                    "package dev.lyn.compiled;",
                    "",
                    "import dev.lyn.db.LynDb;",
                    "",
                    "public final class " + cls + " implements LynDb.Migration {",
                    "    @Override",
                    "    public void up(LynDb.Conn db) {",
                    "        " + up,
                    "    }",
                    "",
                    "    @Override",
                    "    public void down(LynDb.Conn db) {",
                    "        " + down,
                    "    }",
                    "}", "");
                hint = "Run it with " + inApp(in, "migrate");
                break;
            }
            case "middleware": {
                if (!name.matches("[A-Z][A-Za-z0-9]*")) { err.println("make:middleware takes a class name such as Audit"); return 1; }
                file = app.resolve(name + ".java");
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
            default: throw new IllegalArgumentException("make:" + kind);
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

    /** lynj migrate | migrate:rollback [--step=N] | migrate:status, each [dir] [--connection=name]. */
    static int cmdMigrate(String cmd, String[] args, PrintStream out, PrintStream err) {
        String conn = "default";
        int step = 1;
        for (String a : args) {
            if (a.startsWith("--step=")) step = a.matches("--step=\\d{1,6}") ? Integer.parseInt(a.substring(7)) : 0;
            else if (a.startsWith("--connection=")) conn = a.substring(13);
        }
        if (step < 1) { err.println("--step takes a number from 1"); return 1; }
        LynApp app = new LynApp(LynConfig.load(appFolder(word(args))));
        if (!LynDb.hasConnection(conn)) {
            if (conn.equals("default") && app.config().database != null && !LynDb.sqliteAvailable()) err.println(LynDb.SQLITE_MISSING);
            else err.println("No database connection '" + conn + "': set \"database\" in lyn.json, or call LynDb.connect(...) or LynDb.register(...) in app/AppSetup.java");
            return 1;
        }
        Map<String, LynDb.Migration> all = app.project().migrations();
        String where = app.project().displayPath(app.config().migrationsDir);
        LynDb.Migrator migrator = new LynDb.Migrator(LynDb.connection(conn));
        if ("migrate:status".equals(cmd)) {
            Map<String, String> done = migrator.applied();
            Set<String> names = new TreeSet<>(all.keySet());
            names.addAll(done.keySet());
            for (String n : names) out.println((done.containsKey(n) ? "applied  " : "pending  ") + n + (all.containsKey(n) ? "" : "  (no class in " + where + "/)"));
            if (names.isEmpty()) out.println("No migrations in " + where + "/ (lynj make:migration create_notes writes one)");
            return 0;
        }
        boolean back = "migrate:rollback".equals(cmd);
        List<String> ran = back ? migrator.rollback(all, step) : migrator.migrate(all);
        for (String n : ran) out.println((back ? "Rolled back " : "Migrated ") + n);
        if (ran.isEmpty()) out.println(back ? "Nothing to roll back" : "Nothing to migrate");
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

    private static int portNumber(String text, String from) {
        int port = -1;
        try { port = Integer.parseInt(text.trim()); } catch (NumberFormatException notANumber) { /* below */ }
        if (port < 0 || port > 65535) throw new IllegalArgumentException(from + ": '" + text + "' is not a port (a number up to 65535)");
        return port;
    }

    private static int cmdServe(String[] args, PrintStream out, PrintStream err) throws Exception {
        String in = null;
        String host = null;
        int port = -1;
        boolean forceProd = false;
        boolean serviceOnly = false;
        boolean noWorker = false;
        String splitSpec = null;
        int splitPort = 0;

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--port=")) port = portNumber(a.substring(7), "--port");
            else if (a.startsWith("--host=")) host = a.substring(7);
            else if (a.equals("--prod")) forceProd = true;
            else if (a.equals("--service")) serviceOnly = true;
            else if (a.equals("--no-worker")) noWorker = true;
            else if (a.equals("--split")) {
                boolean spec = i + 1 < args.length && Commands.isService(args[i + 1]);
                splitSpec = spec ? args[++i] : "*";
            }
            else if (a.startsWith("--split-port=")) splitPort = portNumber(a.substring(13), "--split-port");
            else if (a.startsWith("--split=")) splitSpec = a.substring(8);
            else in = a;
        }

        Path dir = appFolder(in);
        if (forceProd) LynConfig.markProduction(); // before load(): --prod means production everywhere (secrets, Studio)
        LynConfig cfg = LynConfig.load(dir);
        if (port < 0) port = portNumber(String.valueOf(cfg.port), "lyn.json \"port\"");
        if (host == null) host = cfg.host;
        if (forceProd) {
            cfg.dev = false;
            cfg.studio = false; // Studio is a development tool: never served by --prod
        }
        if (cfg.isProduction() && !dev.lyn.auth.LynAuth.hasSecret()) {
            err.println("WARNING: neither APP_KEY nor LYN_APP_SECRET is set: signing or reading sessions will fail in production."
                + " Put APP_KEY=<64 random hex digits> in .env, as openssl rand -hex 32 prints them.");
        }
        if (serviceOnly) cfg.serviceOnly = true;
        if (cfg.serviceOnly && LynService.serviceSecret() == null) {
            err.println("A service node (--service / \"service_only\": true) needs LYN_SERVICE_SECRET to verify callers.");
            return 1;
        }

        LynApp app = new LynApp(cfg);
        if (cfg.database != null && !LynDb.hasConnection()) err.println("WARNING: " + LynDb.SQLITE_MISSING);
        // --split=billing=http://...: a service that runs elsewhere. --split=billing, or --split alone (every @Service of
        // the app): started here as child `lynj serve --service` processes, stopped with this one
        final List<Process> children = Collections.synchronizedList(new ArrayList<Process>());
        if (splitSpec != null && !Java8.isBlank(splitSpec)) {
            Set<String> start = new LinkedHashSet<>();
            for (String entry : splitSpec.split(",")) {
                entry = entry.trim();
                int eq = entry.indexOf('=');
                if (eq > 0) LynService.registerService(entry.substring(0, eq).trim(), entry.substring(eq + 1).trim());
                else if (entry.equals("*")) start.addAll(servicesOf(app.project()).keySet());
                else if (!entry.isEmpty()) start.add(entry);
            }
            for (String name : start) {
                if (!servicesOf(app.project()).containsKey(name)) {
                    err.println("--split: no function has @Service(\"" + name + "\"). Services here: " + servicesOf(app.project()).keySet());
                    return 1;
                }
            }
            if (!start.isEmpty()) {
                Thread stop = new Thread(() -> stopAll(children));
                Runtime.getRuntime().addShutdownHook(stop); // also when this process is stopped while they start
                try {
                    startServices(cfg, start, splitPort, forceProd, children, out, err);
                } catch (Exception e) {
                    stopAll(children);
                    err.println("Could not start the split services: " + e.getMessage());
                    return 1;
                }
            } else if (splitSpec.equals("*")) {
                out.println("  --split: the app has no @Service(\"...\") functions, running as one process");
            }
            out.println("  Split services: " + LynService.services());
        }
        if ("1".equals(System.getenv("LYN_SPLIT_CHILD"))) exitWithParent();

        DevServer server = new DevServer(app, host, port, true);
        String other = otherServer(host, port);
        if (other != null) err.println(other);
        try {
            server.start();
        } catch (IOException | RuntimeException e) {
            stopAll(children);
            if (!(e instanceof java.net.BindException)) throw e;
            err.println("Can't listen on " + host + ":" + port + " (" + e.getMessage() + "): another program may have it."
                + " Use --port=" + (port < 65535 ? port + 1 : 8080) + ", or \"port\" in lyn.json.");
            return 1;
        }
        out.println("Lyn Java " + LynConfig.VERSION + " serving " + cfg.root + " (Java " + System.getProperty("java.version") + ")");
        out.println("  App:    " + server.baseUrl() + "/");
        if (cfg.studioEnabled()) {
            out.println("  Studio:        " + server.localUrl() + "/_lyn/studio" + (cfg.studioRemote ? "" : " (loopback clients only)"));
        }
        if (app.adminPanel() != null) {
            out.println("  Lyn Admin UI:  " + server.localUrl() + app.adminPanel().prefix());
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
            stopAll(children);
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

    /** The app's @Service functions per service name. */
    static Map<String, List<String>> servicesOf(LynProject proj) {
        Map<String, List<String>> out = new TreeMap<>();
        for (ServerRegistry.Entry e : proj.serverRegistry().all()) {
            if (e.service() != null) out.computeIfAbsent(e.service(), k -> new ArrayList<>()).add(e.name());
        }
        return out;
    }

    /** lynj split:plan [dir] [--json]: which functions --split moves to which process. */
    private static int cmdSplitPlan(String[] args, PrintStream out, PrintStream err) {
        Path dir = appFolder(word(args));
        boolean json = Arrays.asList(args).contains("--json");
        LynProject proj = LynProject.fromDir(dir);
        Map<String, List<String>> plan = servicesOf(proj);
        if (json) {
            out.println(LynJson.stringify(Java8.linkedMap("services", plan)));
            return 0;
        }
        if (plan.isEmpty()) out.println("No @Service(\"...\") functions: everything runs in one process");
        for (Map.Entry<String, List<String>> e : plan.entrySet()) {
            out.println(e.getKey() + ":");
            for (String fn : e.getValue()) {
                out.println("  " + fn + "()" + (proj.serverRegistry().get(fn).browser() ? "" : "  (LynService.call only)"));
            }
        }
        if (!plan.isEmpty()) out.println("Start them all with lynj serve " + dir + " --split");
        return 0;
    }

    /**
     * Starts `lynj serve --service` for each service on 127.0.0.1 (ports from basePort up, or free ones), gives them
     * each other's address and a shared LYN_SERVICE_SECRET (made up when unset), and registers them with LynService
     * once they answer.
     */
    private static void startServices(LynConfig cfg, Set<String> names, int basePort, boolean prod, List<Process> children,
                                      PrintStream out, PrintStream err) throws Exception {
        String secret = LynService.serviceSecret();
        if (secret == null) {
            byte[] b = new byte[32];
            new java.security.SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            secret = sb.toString();
        }
        Map<String, String> urls = new LinkedHashMap<>();
        int next = basePort;
        for (String name : names) {
            int port = next > 0 ? next++ : 0;
            if (port == 0) {
                try (java.net.ServerSocket s = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) { port = s.getLocalPort(); }
            }
            urls.put(name, "http://127.0.0.1:" + port);
        }
        Map<String, Process> byName = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : urls.entrySet()) {
            List<String> cmd = new ArrayList<>(Arrays.asList(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"),
                "-cp", System.getProperty("java.class.path"), LynCli.class.getName(), "serve", cfg.root.toString(), "--service", "--no-worker", "--host", "127.0.0.1",
                "--port", e.getValue().substring(e.getValue().lastIndexOf(':') + 1)));
            if (prod) cmd.add("--prod");
            List<String> others = new ArrayList<>();
            for (Map.Entry<String, String> o : urls.entrySet()) if (!o.getKey().equals(e.getKey())) others.add(o.getKey() + "=" + o.getValue());
            if (!others.isEmpty()) cmd.add("--split=" + String.join(",", others));
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            pb.environment().put("LYN_SERVICE", e.getKey());
            pb.environment().put("LYN_SERVICE_SECRET", secret);
            pb.environment().put("LYN_SPLIT_CHILD", "1"); // its stdin closes when this process ends, however it ends
            Process p = pb.start();
            children.add(p);
            byName.put(e.getKey(), p);
            Thread log = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                    for (String line; (line = r.readLine()) != null; ) out.println("[" + e.getKey() + "] " + line);
                } catch (IOException closed) { /* the process ended */ }
            }, "lyn-service-" + e.getKey());
            log.setDaemon(true);
            log.start();
        }
        for (Map.Entry<String, String> e : urls.entrySet()) {
            waitUntilUp(e.getValue(), byName.get(e.getKey()));
            LynService.register(e.getKey(), e.getValue(), secret);
            out.println("  Service " + e.getKey() + " -> " + e.getValue());
        }
    }

    private static void waitUntilUp(String url, Process p) throws Exception {
        long until = System.currentTimeMillis() + 120_000L;
        while (System.currentTimeMillis() < until) {
            if (!p.isAlive()) throw new IllegalStateException("the service process at " + url + " exited (" + p.exitValue() + ")");
            try {
                if (Java8.httpRequest("GET", url + "/_lyn/health", Collections.<String, String>emptyMap(), null, 2000, 64 * 1024).status < 500) return;
            } catch (IOException | RuntimeException notYet) { /* still starting */ }
            Thread.sleep(150);
        }
        throw new IllegalStateException("the service at " + url + " did not answer within 120 s");
    }

    private static void stopAll(List<Process> children) {
        synchronized (children) {
            for (Process p : children) p.destroy();
            children.clear();
        }
    }

    /**
     * What to say when another program answers at this port of this computer already. One that listens on all addresses
     * (0.0.0.0) isn't in the way of a server on 127.0.0.1 on macOS and Windows, nor is one on ::1, but "localhost" may lead to it.
     */
    public static String otherServer(String host, int port) {
        if (port <= 0 || !LynApp.isLoopback(host)) return null;
        for (String address : new String[] { "127.0.0.1", "::1" }) {
            try (java.net.Socket s = new java.net.Socket()) {
                s.connect(new java.net.InetSocketAddress(address, port), 300);
                return "WARNING: another program answers at port " + port + " already, and http://localhost:" + port + " may lead to it. Use another --port.";
            } catch (IOException nobodyThere) { /* as it should be */ }
        }
        return null;
    }

    /** A --split child ends with the process that started it, even when that one was killed: its stdin closes. */
    private static void exitWithParent() {
        Thread t = new Thread(() -> {
            try { while (System.in.read() >= 0) { /* nothing is sent */ } } catch (IOException gone) { /* same */ }
            System.exit(0);
        }, "lyn-split-parent");
        t.setDaemon(true);
        t.start();
    }

    private static int cmdCheck(String[] args, PrintStream out, PrintStream err) {
        String format = "text";
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--format=")) format = a.substring(9);
        }
        if (!Arrays.asList("text", "json", "github").contains(format)) { err.println("--format takes text, json or github, not " + format); return 1; }

        LynProject proj = new LynProject(LynConfig.load(appFolder(word(args))));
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
                out.println("OK: " + res.files() + " source files compiled cleanly (" + proj.components().size()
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
        Path dir = appFolder(word(args));
        boolean json = Arrays.asList(args).contains("--json");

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

    /** lynj build: everything compiles, or the errors; and how the app starts where it is served for its visitors. */
    private static int cmdBuild(String[] args, PrintStream out, PrintStream err) {
        String in = word(args);
        LynProject proj = new LynProject(LynConfig.load(appFolder(in)));
        CheckResult res = proj.checkAll();
        if (!res.ok()) {
            for (Map<String, Object> d : res.diagnostics()) err.println(d.get("file") + ":" + d.get("line") + ":" + d.get("col") + ": " + d.get("message"));
            return 1;
        }
        int n = proj.writeCache();
        out.println("Built " + n + " source files (their Java is in " + proj.displayPath(proj.config().cacheDir) + ").");
        out.println("For production, copy the app's folder to the server, with an .env of its own (APP_ENV=production, APP_KEY), and run there:");
        out.println("  " + self() + " migrate");
        out.println("  " + self() + " serve --prod");
        return 0;
    }

    private static int cmdCache(String[] args, PrintStream out, PrintStream err) {
        LynProject proj = LynProject.fromDir(appFolder(word(args)));
        int n = proj.writeCache();
        out.println("Cached " + n + " compiled source files to " + proj.config().cacheDir);
        return 0;
    }

    private static int cmdClear(String[] args, PrintStream out, PrintStream err) {
        Path dir = args.length > 0 ? Paths.get(args[0]) : Paths.get(".");
        LynProject proj = new LynProject(LynConfig.load(dir));
        try {
            proj.clearCache();
        } catch (IllegalStateException e) {
            err.println(e.getMessage());
            return 1;
        }
        boolean more = Files.isDirectory(proj.config().cacheDir) && !Files.isSymbolicLink(proj.config().cacheDir);
        out.println("Cleared cache at " + proj.config().cacheDir + (more ? " (files that aren't Lyn's stay)" : ""));
        return 0;
    }

    /**
     * Loads the project in dir the way `serve` does, so its bootstrap (app/AppSetup.configure) runs: that is where
     * LynQueue.define(...), LynQueue.useDirectory(...) and LynSchedule tasks live. Null when dir holds no project.
     */
    static LynApp loadApp(Path dir, PrintStream err) {
        LynConfig cfg = LynConfig.load(dir);
        if (!Files.isRegularFile(cfg.root.resolve("lyn.json")) && !Files.isDirectory(cfg.uiDir)) {
            err.println("There is no lyn.json in " + cfg.root + ": only jobs and tasks defined in this process run. Pass the app's folder: lynj queue:work <dir>");
            return null;
        }
        return new LynApp(cfg);
    }

    /** As {@link #loadApp}, for a command that sends mail or runs tasks: Studio lists them, where {@link Activity} may keep them. */
    private static void loadWorker(Path dir, PrintStream err) {
        Activity.keepIn(LynConfig.load(dir).cacheDir);
        loadApp(dir, err);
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

    /** The app's folder for a command that also runs without one. */
    private static Path workDir(String[] args) {
        try { return appFolder(word(args)); } catch (NoApp none) { return Paths.get(word(args) != null ? word(args) : "."); }
    }

    private static int cmdQueueFailed(String[] args, PrintStream out, PrintStream err) {
        Path dir = appFolder(word(args)), queue = dir.resolve(".lyn-queue");
        for (String a : args) if (a.startsWith("--dir=")) queue = Paths.get(a.substring(6));
        loadApp(dir, err);
        if (LynQueue.manager().storageDir() == null && Files.isDirectory(queue)) LynQueue.useDirectory(queue);
        List<Map<String, Object>> failed = LynQueue.failedJobs();
        if (failed.isEmpty()) out.println("No failed jobs");
        for (Map<String, Object> j : failed) {
            out.println(j.get("id") + "  " + dev.lyn.util.LogText.line(j.get("name") + "  attempts " + j.get("attempts") + "  " + j.get("error")));
        }
        return 0;
    }

    private static int cmdScheduleList(String[] args, PrintStream out, PrintStream err) {
        loadApp(appFolder(word(args)), err);
        List<LynSchedule.Task> tasks = LynSchedule.tasks();
        if (tasks.isEmpty()) out.println("No scheduled tasks");
        for (LynSchedule.Task t : tasks) {
            java.time.ZonedDateTime next = t.nextRun(java.time.ZonedDateTime.now());
            out.println(String.format("%-16s %s", t.expression(), dev.lyn.util.LogText.line(t.name()))
                + (t.problem() != null ? "  never runs: " + dev.lyn.util.LogText.line(t.problem()) : next == null ? "" : "  next " + next.toLocalDateTime().withNano(0)));
        }
        return 0;
    }

    private static int cmdQueueWork(String[] args, PrintStream out, PrintStream err) {
        String queueDir = null;
        Path dir = workDir(args);
        boolean once = false;
        long sleepMs = 500;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--dir=")) queueDir = a.substring(6);
            else if (a.equals("--once")) once = true;
            else if (a.startsWith("--sleep=")) sleepMs = Math.max(10, Long.parseLong(a.substring(8)));
        }
        loadWorker(dir, err);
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
        Path dir = workDir(args);
        String studio = null;
        for (String a : args) {
            if (a.startsWith("--studio=")) studio = a.substring(9); // Studio's Run now
        }
        if (studio != null) {
            Path app = dir;
            try {
                return dev.lyn.StudioActivity.runOne(Paths.get(studio), LynConfig.load(app).cacheDir, () -> loadWorker(app, err));
            } catch (IOException e) {
                err.println("--studio: " + e);
                return 1;
            }
        }
        loadWorker(dir, err);
        List<String> ran = LynSchedule.runDue();
        out.println("Ran " + ran.size() + " due scheduled task(s)");
        return 0;
    }

    /** Loads the app once, then runs its due tasks at the start of every minute (each minute in its own thread). */
    private static int cmdScheduleWork(String[] args, PrintStream out, PrintStream err) {
        Path dir = workDir(args);
        loadWorker(dir, err);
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

    /** The project in dir, which gets the component: into lyn.json's "components" folder, when it still builds with it. */
    private static LynProject uiProject(String dir) { return new LynProject(LynConfig.load(appFolder(dir))); }

    private static int cmdUiList(String[] args, PrintStream out, PrintStream err) {
        out.println("Pre-built Lyn UI components:");
        out.println();
        for (UiKit.Entry e : UiKit.catalog().values()) {
            out.println(String.format("  %-13s v%-6s %s", e.name, e.version, e.description));
            out.println(String.format("  %-21s Tags: %s", "", String.join(", ", e.tags)));
            out.println();
        }
        out.println("Add one to your project:   lynj ui:add <Component> [dir]   (or --all)");
        out.println("Install one from GitHub:   lynj ui:add owner/repo:path/to/Name.lynj [dir]");
        out.println("Export your own to share:  lynj ui:export <file.lynj> [--out=dist/ui/Name.lyn-ui.json]");
        out.println("Install a shared bundle:   lynj ui:install <bundle.lyn-ui.json> [dir]");
        return 0;
    }

    private static int cmdUiAdd(String[] args, PrintStream out, PrintStream err) {
        List<String> pos = new ArrayList<>();
        Map<String, String> flags = uiFlags(args, pos);
        boolean all = flags.containsKey("all");
        if (pos.isEmpty() && !all) {
            err.println("Usage: lynj ui:add <Component> [dir] [--force]   |   lynj ui:add --all [dir] [--force]   |   lynj ui:add owner/repo:path [dir] [--branch=main] [--force]");
            err.println("Components: " + String.join(", ", UiKit.catalog().keySet()));
            return 1;
        }
        if (!all && pos.get(0).matches("[^/:]+/[^/:]+:.+")) return uiAddRemote(pos, flags, out);
        List<String> names = all ? new ArrayList<>(UiKit.catalog().keySet()) : Collections.singletonList(pos.get(0));
        String dir = all ? (pos.isEmpty() ? null : pos.get(0)) : (pos.size() > 1 ? pos.get(1) : null);
        LynProject project = uiProject(dir);
        for (String n : names) {
            Path p = UiKit.add(n, project.config().componentsDir(), flags.containsKey("force"), project);
            out.println("Added UI component: " + p);
        }
        out.println("Use it from any page, e.g. <" + UiKit.find(names.get(0)).name + " ... />");
        return 0;
    }

    /** lynj ui:add owner/repo:path: the file at the commit --branch points at now, recorded in lyn-ui.lock.json. */
    private static int uiAddRemote(List<String> pos, Map<String, String> flags, PrintStream out) {
        String repo = pos.get(0).substring(0, pos.get(0).indexOf(':')), file = pos.get(0).substring(pos.get(0).indexOf(':') + 1);
        LynProject project = uiProject(pos.size() > 1 ? pos.get(1) : null);
        RemoteRegistry.Installed got = RemoteRegistry.installPinned(file, project.config().componentsDir(), repo,
            flags.containsKey("branch") ? flags.get("branch") : RemoteRegistry.DEFAULT_BRANCH, null, flags.containsKey("force"), project);
        out.println("Added UI component: " + got.path);
        out.println("  From " + got.repo + " at commit " + got.commit + " (recorded in " + got.lockFile + "). It runs in your app: read it first.");
        return 0;
    }

    /** {@code lynj migrate}, as it is written to run from here for the app in the folder {@code in} (null: this one). */
    private static String inApp(String in, String command) { return self() + " " + command + (in == null ? "" : " " + shellQuoted(in)); }

    /** lynj make:crud Book: ui/pages/books.lynj over the table "books". */
    private static int cmdUiCrud(String[] args, PrintStream out, PrintStream err) {
        List<String> pos = new ArrayList<>();
        Map<String, String> flags = uiFlags(args, pos);
        StringBuilder fields = new StringBuilder(flags.containsKey("fields") ? flags.get("fields") : "");
        for (Iterator<String> it = pos.iterator(); it.hasNext(); ) {
            String word = it.next();
            if (!word.matches("[A-Za-z_][A-Za-z0-9_]*:[a-z:]+")) continue;
            fields.append(fields.length() > 0 ? "," : "").append(word); // title:string price:float, without --fields
            it.remove();
        }
        if (pos.isEmpty() || pos.size() > 2) {
            err.println("Usage: " + Commands.find("make:crud").usage);
            return 1;
        }
        if (flags.containsKey("auth") && flags.containsKey("public")) { err.println("--public opens the page to everybody and --auth to people who are signed in: choose one"); return 1; }
        String in = flags.containsKey("dir") ? flags.get("dir") : pos.size() > 1 ? pos.get(1) : null;
        LynApp app = new LynApp(LynConfig.load(appFolder(in))); // its database says which columns there are
        CrudScaffold.Result made = CrudScaffold.generate(app.project(), pos.get(0), CrudScaffold.parseFields(fields.toString()),
            flags.containsKey("virtual"), !flags.containsKey("public"), flags.containsKey("force"));
        List<String> names = new ArrayList<>();
        for (CrudScaffold.Field f : made.fields) names.add(f.name);
        out.println("Created " + made.path);
        out.println("  " + made.route + ": " + made.mode + " over the table \"" + made.table + "\" (" + String.join(", ", names) + ")");
        if (made.migration != null) out.println("Created " + made.migration);
        out.println();
        out.println("Next:");
        if (!made.hasTable) out.println("  " + inApp(in, "migrate"));
        out.println("  " + inApp(in, "serve"));
        out.println("Then open http://127.0.0.1:" + app.config().port + made.route);
        out.println(wayIn(app, made));
        return 0;
    }

    /** Who may open a generated page, and how to become one of them in this app. */
    private static String wayIn(LynApp app, CrudScaffold.Result made) {
        String at = "http://127.0.0.1:" + app.config().port;
        if (made.ability == null) return "Everybody can open it. Careful: with --public everybody who reaches the app can read, change and delete these rows.";
        String login = app.loginPath();
        if (login == null) {
            return "Visitors have to be signed in, and this app has no page /login: write one (docs/auth-and-middleware.md), or make the page\n"
                + "for everybody with --public --force.";
        }
        String account = app.project().hasPage("/register") ? "make an account at " + at + "/register" + (made.ability.isEmpty() ? ", or sign in at " + at + login : "") : "sign in at " + at + login;
        if (made.ability.isEmpty()) return "People who are signed in can open it: " + account + ".";
        if (dev.lyn.auth.LynAuth.hasGate("admin") && made.hasTable && LynDb.columns(made.table).contains("role")) {
            return "Admins can open it: " + account + ", then make it an admin: in Studio's SQL Runner (" + at + "/_lyn/studio)\n"
                + "allow write queries and run   UPDATE " + made.table + " SET role = 'admin' WHERE email = 'you@example.com'";
        }
        return "People with the permission admin can open it: " + account + ", then give the account a role with this permission\n"
            + "in the Admin Console (" + at + "/_lyn/admin#rbac), or say in app/AppSetup.java who is one: LynAuth.defineGate(\"admin\", user -> ...).";
    }

    private static int cmdUiExport(String[] args, PrintStream out, PrintStream err) {
        List<String> pos = new ArrayList<>();
        Map<String, String> flags = uiFlags(args, pos);
        if (pos.isEmpty()) {
            err.println("Usage: lynj ui:export <file.lynj> [--out=path.lyn-ui.json] [--name=..] [--version=1.0.0] [--author=..] [--description=..] [--tags=a,b]");
            return 1;
        }
        Path file = Paths.get(pos.get(0));
        String name = flags.containsKey("name") ? flags.get("name") : SourceFile.withoutExtension(file.getFileName().toString());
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
        LynProject project = uiProject(pos.size() > 1 ? pos.get(1) : null);
        Path p = UiKit.install(pos.get(0), project.config().componentsDir(), flags.containsKey("force"), project);
        out.println("Installed UI component: " + p);
        return 0;
    }

    private static void printHelp(PrintStream out) {
        out.println(String.join("\n",
            "lyn-java (lynj) " + LynConfig.VERSION + " — Zero-dependency full-stack JSX-in-Java 8+ framework",
            "",
            "Usage:",
            "  lynj new <name>                       Make an app with accounts: sign-up, sign-in, a dashboard. Or one of",
            "                                        --minimal (pages only), --api (endpoints only), --saas (projects and",
            "                                        settings too); --ext=ljava names its source files so",
            "  lynj serve [dir] [--port=8080] [--host=127.0.0.1] [--prod] [--service] [--no-worker] [--split=svc=url,...]",
            "                                        Start the app (also: lynj dev)",
            "  lynj check [dir] [--format=text|json|github]",
            "  lynj build [dir]                      Compile everything, and say how to start the app in production",
            "  lynj clear [dir]                      Remove compiled cache",
            "  lynj migrate [dir]                    Run the app's LynDb migrations that haven't run (database/migrations/)",
            "  lynj migrate:rollback [dir] [--step=1] | migrate:status [dir]",
            "  lynj make:page users/[id]             Write a starter file (also make:component, make:endpoint,",
            "                                        make:job, make:middleware, make:migration; --dir=app;",
            "                                        never overwrites)",
            "  lynj make:crud <Model> [dir] [--fields=title:string,price:float] [--virtual] [--auth | --public] [--force]",
            "                                        Write a page that lists, edits and deletes a table's rows, and the",
            "                                        table's migration; for people who are signed in unless --public",
            "  lynj ui:list                          List the pre-built UI components (DataTable, CrudPanel, ...)",
            "  lynj ui:add <Component>|--all [dir] [--force]   Copy one into ui/components/",
            "  lynj ui:add <owner/repo>:<path> [dir] [--branch=main] [--force]   Install one from GitHub, pinned to its commit",
            "  lynj ui:export <file.lynj> [--out=..]  Package a component as a .lyn-ui.json bundle",
            "  lynj ui:install <bundle.lyn-ui.json> [dir] [--force]",
            "  lynj schedule:list [dir]              List the app's scheduled tasks",
            "  lynj schedule:run [dir]               Run the app's due LynSchedule tasks once (loads app/AppSetup)",
            "  lynj schedule:work [dir]              Keep running the app's tasks every minute",
            "  lynj queue:work [dir] [--dir=.lyn-queue] [--once]   Run the app's queued jobs (loads app/AppSetup)",
            "  lynj queue:failed [dir]               List the jobs that failed",
            "  lynj split:plan [dir] [--json]        Show which @Service functions --split moves to which process",
            "  lynj list [dir] [--json]              List pages, endpoints & server RPCs",
            "  lynj compile <file.lynj> [--js]       Print compiled Java SSR or JS island code",
            "  lynj cache [dir]                      Pre-emit compiled Java sources to cacheDir",
            "  lynj lsp                              Start stdio LSP 3.17 language server",
            "  lynj version                          Show lyn-java & JDK versions"
        ));
    }
}
