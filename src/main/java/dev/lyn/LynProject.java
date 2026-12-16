package dev.lyn;

import dev.lyn.AdminRegistry.AdminMeta;
import dev.lyn.LynErrors.CompileError;
import dev.lyn.LynErrors.HttpError;
import dev.lyn.compiler.Analyzer.*;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.compiler.JsEmitter.CompMeta;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.*;
import dev.lyn.util.Java8;

import javax.tools.*;
import java.io.*;
import java.lang.reflect.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Discovers, compiles (in-process via JDK ToolProvider.getSystemJavaCompiler() — Java 8 through latest!),
 * loads, hot-reloads, and routes all .lynj files in a project.
 */
public final class LynProject {
    private static final ThreadLocal<LynProject> ACTIVE = new ThreadLocal<>();
    private static final AtomicInteger BUILD_SEQ = new AtomicInteger(0);

    public static final class CompEntry {
        private final String name;
        private final Object instance;
        private final Method method;
        private final String js;
        private final CompMeta meta;
        private final String file;
        private final int line;
        private final RouteAnn route;
        private final AuthAnn auth;
        private final List<PermissionAnn> permissions;
        private final List<Param> params;
        private RateLimitAnn rateLimit;

        public CompEntry(String name, Object instance, Method method, String js, CompMeta meta,
                         String file, int line, RouteAnn route, AuthAnn auth, List<Param> params) {
            this(name, instance, method, js, meta, file, line, route, auth, Collections.<PermissionAnn>emptyList(), params);
        }

        public CompEntry(String name, Object instance, Method method, String js, CompMeta meta,
                         String file, int line, RouteAnn route, AuthAnn auth,
                         List<PermissionAnn> permissions, List<Param> params) {
            this.name = name; this.instance = instance; this.method = method; this.js = js; this.meta = meta;
            this.file = file; this.line = line; this.route = route; this.auth = auth;
            this.permissions = permissions != null ? new ArrayList<>(permissions) : Collections.<PermissionAnn>emptyList();
            this.params = params;
        }
        public String name() { return name; }
        public Object instance() { return instance; }
        public Method method() { return method; }
        public String js() { return js; }
        public CompMeta meta() { return meta; }
        public String file() { return file; }
        public int line() { return line; }
        public RouteAnn route() { return route; }
        public AuthAnn auth() { return auth; }
        public List<PermissionAnn> permissions() { return permissions; }
        public List<Param> params() { return params; }
        /** @RateLimit on a page component (null: none); enforced like on RPCs and endpoints. */
        public RateLimitAnn rateLimit() { return rateLimit; }
        public CompEntry rateLimit(RateLimitAnn limit) { this.rateLimit = limit; return this; }
    }

    public static final class PageRoute {
        private final String pattern;
        private final Pattern regex;
        private final List<String> paramNames;
        private final String comp;
        private final List<String> layouts;
        private final String file;
        private final boolean explicit;

        public PageRoute(String pattern, Pattern regex, List<String> paramNames, String comp,
                         List<String> layouts, String file, boolean explicit) {
            this.pattern = pattern; this.regex = regex; this.paramNames = paramNames;
            this.comp = comp; this.layouts = layouts; this.file = file; this.explicit = explicit;
        }
        public String pattern() { return pattern; }
        public Pattern regex() { return regex; }
        public List<String> paramNames() { return paramNames; }
        public String comp() { return comp; }
        public List<String> layouts() { return layouts; }
        public String file() { return file; }
        public boolean explicit() { return explicit; }
    }

    public static final class EndpointRoute {
        private final String pattern;
        private final Pattern regex;
        private final List<String> paramNames;
        private final List<String> methods;
        private final String name;
        private final Object instance;
        private final Method method;
        private final List<Param> fnParams;
        private final AuthAnn auth;
        private final RateLimitAnn rateLimit;
        private final List<PermissionAnn> permissions;
        private final AdminMeta admin;
        private final String docSummary;
        private final String file;
        private final int line;

        public EndpointRoute(String pattern, Pattern regex, List<String> paramNames, List<String> methods,
                             String name, Object instance, Method method, List<Param> fnParams,
                             AuthAnn auth, RateLimitAnn rateLimit, String file, int line) {
            this(pattern, regex, paramNames, methods, name, instance, method, fnParams, auth, rateLimit,
                Collections.<PermissionAnn>emptyList(), null, "", file, line);
        }

        public EndpointRoute(String pattern, Pattern regex, List<String> paramNames, List<String> methods,
                             String name, Object instance, Method method, List<Param> fnParams,
                             AuthAnn auth, RateLimitAnn rateLimit, List<PermissionAnn> permissions,
                             AdminMeta admin, String docSummary, String file, int line) {
            this.pattern = pattern; this.regex = regex; this.paramNames = paramNames; this.methods = methods;
            this.name = name; this.instance = instance; this.method = method; this.fnParams = fnParams;
            this.auth = auth; this.rateLimit = rateLimit;
            this.permissions = permissions != null ? new ArrayList<>(permissions) : Collections.<PermissionAnn>emptyList();
            this.admin = admin;
            this.docSummary = docSummary == null ? "" : docSummary;
            this.file = file; this.line = line;
        }
        public String pattern() { return pattern; }
        public Pattern regex() { return regex; }
        public List<String> paramNames() { return paramNames; }
        public List<String> methods() { return methods; }
        public String name() { return name; }
        public Object instance() { return instance; }
        public Method method() { return method; }
        public List<Param> fnParams() { return fnParams; }
        public AuthAnn auth() { return auth; }
        public RateLimitAnn rateLimit() { return rateLimit; }
        public List<PermissionAnn> permissions() { return permissions; }
        public AdminMeta admin() { return admin; }
        public String docSummary() { return docSummary; }
        public String file() { return file; }
        public int line() { return line; }
    }

    /** Admin-only .lynj function annotated with @Admin (no @Route, never exposed on public /_lyn/rpc). */
    public static final class AdminFnEntry {
        private final String name;
        private final Object instance;
        private final Method method;
        private final List<Param> params;
        private final AuthAnn auth;
        private final RateLimitAnn rateLimit;
        private final List<PermissionAnn> permissions;
        private final AdminMeta admin;
        private final String docSummary;
        private final String file;
        private final int line;

        public AdminFnEntry(String name, Object instance, Method method, List<Param> params,
                            AuthAnn auth, RateLimitAnn rateLimit, List<PermissionAnn> permissions,
                            AdminMeta admin, String docSummary, String file, int line) {
            this.name = name; this.instance = instance; this.method = method; this.params = params;
            this.auth = auth; this.rateLimit = rateLimit;
            this.permissions = permissions != null ? new ArrayList<>(permissions) : Collections.<PermissionAnn>emptyList();
            this.admin = admin; this.docSummary = docSummary == null ? "" : docSummary;
            this.file = file; this.line = line;
        }
        public String name() { return name; }
        public Object instance() { return instance; }
        public Method method() { return method; }
        public List<Param> params() { return params; }
        public AuthAnn auth() { return auth; }
        public RateLimitAnn rateLimit() { return rateLimit; }
        public List<PermissionAnn> permissions() { return permissions; }
        public AdminMeta admin() { return admin; }
        public String docSummary() { return docSummary; }
        public String file() { return file; }
        public int line() { return line; }
    }

    public static final class RenderResult {
        private final String html;
        private final int status;
        private final Map<String, String> headers;
        private final String redirectUrl;
        private final int redirectStatus;
        private final ComponentContext ctx;
        private final boolean redirectExternal;

        public RenderResult(String html, int status, Map<String, String> headers,
                            String redirectUrl, int redirectStatus, ComponentContext ctx) {
            this(html, status, headers, redirectUrl, redirectStatus, ctx, false);
        }

        public RenderResult(String html, int status, Map<String, String> headers,
                            String redirectUrl, int redirectStatus, ComponentContext ctx, boolean redirectExternal) {
            this.html = html; this.status = status; this.headers = headers;
            this.redirectUrl = redirectUrl; this.redirectStatus = redirectStatus; this.ctx = ctx;
            this.redirectExternal = redirectExternal;
        }
        /** True when the page used Page.redirectExternal (an off-site target on purpose). */
        public boolean redirectExternal() { return redirectExternal; }
        public String html() { return html; }
        public int status() { return status; }
        public Map<String, String> headers() { return headers; }
        public String redirectUrl() { return redirectUrl; }
        public int redirectStatus() { return redirectStatus; }
        public ComponentContext ctx() { return ctx; }
    }

    public static final class CheckResult {
        private final int files;
        private final List<Map<String, Object>> diagnostics;
        private final boolean ok;

        public CheckResult(int files, List<Map<String, Object>> diagnostics, boolean ok) {
            this.files = files; this.diagnostics = diagnostics; this.ok = ok;
        }
        public int files() { return files; }
        public List<Map<String, Object>> diagnostics() { return diagnostics; }
        public boolean ok() { return ok; }
    }

    public static final class Match<T> {
        private final T route;
        private final Map<String, String> params;
        public Match(T route, Map<String, String> params) { this.route = route; this.params = params; }
        public T route() { return route; }
        public Map<String, String> params() { return params; }
    }

    public static final class FragmentResult {
        private final String html;
        private final ComponentContext ctx;
        public FragmentResult(String html, ComponentContext ctx) { this.html = html; this.ctx = ctx; }
        public String html() { return html; }
        public ComponentContext ctx() { return ctx; }
    }

    private static final class CompiledPattern {
        final Pattern regex;
        final List<String> names;
        CompiledPattern(Pattern regex, List<String> names) { this.regex = regex; this.names = names; }
    }

    private final LynConfig config;
    private final LiveHub liveHub = LiveHub.global();
    private volatile ServerRegistry serverReg = new ServerRegistry();
    private final Map<Path, Long> fileMtimes = new LinkedHashMap<>();
    private final Map<Path, CompiledFile> compiledFiles = new LinkedHashMap<>();
    /** Generated classes this project registered with LynSourceMap (replaced on every rebuild). */
    private final List<String> sourceMapped = new ArrayList<>();
    private final Map<String, CompEntry> components = new LinkedHashMap<>();
    private final List<PageRoute> pageRoutes = new ArrayList<>();
    private final List<EndpointRoute> endpoints = new ArrayList<>();
    private final List<AdminFnEntry> adminOnlyFunctions = new ArrayList<>();
    private volatile PageRoute notFoundRoute;
    private volatile String versionHash = "";
    private volatile URLClassLoader currentLoader;
    /** The temp directory holding the classes currentLoader serves (deleted when a newer build replaces it). */
    private volatile Path currentWorkDir;

    public LynProject(LynConfig config) {
        this.config = config;
    }

    /**
     * Releases this project's compiled classes and deletes their temp directory. Optional: every build directory
     * still alive is also deleted when the JVM exits. The project must not render or handle requests afterwards.
     */
    public synchronized void close() {
        if (currentLoader != null) {
            try { currentLoader.close(); } catch (IOException ignored) {}
            currentLoader = null;
        }
        Path dir = currentWorkDir;
        currentWorkDir = null;
        if (dir != null) BuildDirs.release(dir);
        for (String fqcn : sourceMapped) LynSourceMap.unregister(fqcn);
        sourceMapped.clear();
    }

    /** The temp directory the live build's classes are loaded from (null before the first build or after close). */
    Path buildDir() { return currentWorkDir; }

    public static LynProject fromDir(Path dir) {
        return new LynProject(LynConfig.load(dir)).load();
    }

    public static LynNode renderActiveComponent(String name, Map<String, Object> props) {
        LynProject proj = ACTIVE.get();
        if (proj == null) throw new IllegalStateException("No active LynProject while rendering <" + name + ">");
        CompEntry entry = proj.components.get(name);
        if (entry == null) throw new HttpError("Unknown component <" + name + ">", 500);
        if (entry.permissions() != null && !entry.permissions().isEmpty()) {
            for (PermissionAnn p : entry.permissions()) {
                if (p.enforce() && !Permissions.allowed(p.key())) {
                    String fb = p.fallback();
                    if (fb != null && !fb.isEmpty() && proj.components.containsKey(fb) && !fb.equals(name)) {
                        return renderActiveComponent(fb, props);
                    }
                    return new LynNode(fb);
                }
            }
        }
        try {
            return (LynNode) entry.method().invoke(entry.instance(), props != null ? props : Collections.emptyMap());
        } catch (InvocationTargetException ite) {
            if (ite.getCause() instanceof RuntimeException) throw (RuntimeException) ite.getCause();
            throw new RuntimeException(ite.getCause());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public LynConfig config() { return config; }
    public LiveHub liveHub() { return liveHub; }
    public ServerRegistry serverRegistry() { return serverReg; }
    public Map<String, CompEntry> components() { return components; }
    public List<PageRoute> pageRoutes() { return pageRoutes; }
    public List<EndpointRoute> endpoints() { return endpoints; }
    public List<AdminFnEntry> adminOnlyFunctions() { return adminOnlyFunctions; }
    public Map<Path, CompiledFile> compiledFiles() { return compiledFiles; }
    public String versionHash() { return versionHash; }

    public synchronized LynProject load() {
        rebuild();
        return this;
    }

    public synchronized boolean reloadIfChanged() {
        if (!config.dev) return false;
        List<Path> found = discoverFiles();
        boolean changed = found.size() != fileMtimes.size();
        if (!changed) {
            for (Path p : found) {
                long mt = mtime(p);
                if (!Objects.equals(fileMtimes.get(p), mt)) { changed = true; break; }
            }
        }
        if (changed) rebuild();
        return changed;
    }

    private List<Path> discoverFiles() {
        if (!Files.isDirectory(config.uiDir)) return Collections.emptyList();
        try (Stream<Path> s = Files.walk(config.uiDir)) {
            return s.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".lynj"))
                    .map(p -> p.toAbsolutePath().normalize())
                    .sorted()
                    .collect(Collectors.toList());
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    private static long mtime(Path p) {
        try { return Files.getLastModifiedTime(p).toMillis(); } catch (IOException e) { return 0L; }
    }

    public synchronized void rebuild() {
        List<Path> paths = discoverFiles();
        for (String fqcn : sourceMapped) LynSourceMap.unregister(fqcn);
        sourceMapped.clear();
        fileMtimes.clear();
        compiledFiles.clear();
        components.clear();
        pageRoutes.clear();
        endpoints.clear();
        adminOnlyFunctions.clear();
        notFoundRoute = null;
        serverReg = new ServerRegistry();

        if (paths.isEmpty()) {
            versionHash = BrowserRuntime.version();
            return;
        }

        int buildId = BUILD_SEQ.incrementAndGet();
        Path workDir = BuildDirs.create(buildId);
        List<String> hashes = new ArrayList<>();
        boolean built = false;
        try {
            List<File> javaFiles = new ArrayList<>();
            int seq = 0;

            for (Path p : paths) {
                long mt = mtime(p);
                fileMtimes.put(p, mt);
                String cls = "F_" + buildId + "_" + (++seq) + "_" + FileCompiler.sha1Hex(p.toString()).substring(0, 8);
                try {
                    CompiledFile cf = FileCompiler.compileFile(p, cls);
                    compiledFiles.put(p, cf);
                    hashes.add(cf.hash());
                    Path srcOut = workDir.resolve("dev/lyn/compiled/" + cls + ".java");
                    Java8.writeString(srcOut, cf.javaCode());
                    javaFiles.add(srcOut.toFile());
                } catch (IOException e) {
                    throw new RuntimeException("Failed reading " + p, e);
                }
            }

            checkComponentReferences();

            Path projSrc = config.root.resolve("src");
            if (Files.isDirectory(projSrc)) {
                try (Stream<Path> s = Files.walk(projSrc)) {
                    s.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                     .forEach(p -> javaFiles.add(p.toFile()));
                } catch (IOException ignored) {}
            }

            Map<String, CompiledFile> byClass = new HashMap<>();
            for (Map.Entry<Path, CompiledFile> e : compiledFiles.entrySet()) {
                CompiledFile cf = e.getValue();
                byClass.put(cf.className(), cf);
                LynSourceMap.register(cf.fqcn(), cf.file(), displayPath(e.getKey()), cf.lineMap());
                sourceMapped.add(cf.fqcn());
            }
            compileJavaBatch(javaFiles, workDir, byClass);

            try {
                if (currentLoader != null) {
                    try { currentLoader.close(); } catch (IOException ignored) {}
                }
                currentLoader = new URLClassLoader(new URL[] { workDir.toUri().toURL() }, LynProject.class.getClassLoader());
                Path previous = currentWorkDir;
                currentWorkDir = workDir;
                built = true;
                if (previous != null && !previous.equals(workDir)) BuildDirs.release(previous);

                for (Map.Entry<Path, CompiledFile> e : compiledFiles.entrySet()) {
                    Path path = e.getKey();
                    CompiledFile cf = e.getValue();
                    Class<?> clazz = currentLoader.loadClass(cf.fqcn());
                    Object instance = clazz.getDeclaredConstructor().newInstance();

                    for (CompDef cd : cf.analysis().components()) {
                        Method m = clazz.getMethod(cd.name, Map.class);
                        components.put(cd.name, new CompEntry(
                            cd.name, instance, m, cf.jsComponents().getOrDefault(cd.name, ""),
                            cf.meta().get(cd.name), path.toString(), cd.line, cd.route, cd.auth, cd.permissions, cd.params
                        ).rateLimit(cd.rateLimit));
                        if (cd.route != null) {
                            CompiledPattern pat = compilePattern(cd.route.path());
                            pageRoutes.add(new PageRoute(
                                cd.route.path(), pat.regex, pat.names, cd.name, layoutsForFile(path), path.toString(), true
                            ));
                        }
                    }

                    for (FnDef fn : cf.analysis().functions()) {
                        Method m = findMethodByName(clazz, fn.name, fn.params.size());
                        if (m == null) continue;
                        if (fn.route != null) {
                            CompiledPattern pat = compilePattern(fn.route.path());
                            endpoints.add(new EndpointRoute(
                                fn.route.path(), pat.regex, pat.names, fn.route.methods(),
                                fn.name, instance, m, fn.params, fn.auth, fn.rateLimit,
                                fn.permissions, fn.admin, fn.docSummary, path.toString(), fn.line
                            ));
                        }
                        // Admin-only @Admin function with no @Route and no browser JSX callers:
                        // keep exclusively on /_lyn/admin/api/invoke (NEVER exposed on public /_lyn/rpc!)
                        if (fn.admin != null && fn.route == null && (!fn.calledFromHandlers || fn.isPrivate)) {
                            adminOnlyFunctions.add(new AdminFnEntry(
                                fn.name, instance, m, fn.params, fn.auth, fn.rateLimit,
                                fn.permissions, fn.admin, fn.docSummary, path.toString(), fn.line
                            ));
                            continue;
                        }
                        // private/protected helpers stay server-only: never reachable through /_lyn/rpc
                        if (fn.isPrivate) continue;
                        serverReg.register(new ServerRegistry.Entry(
                            fn.name, instance, m, path.toString(), fn.line, fn.params, fn.auth, fn.rateLimit,
                            fn.permissions, fn.admin, fn.docSummary
                        ));
                    }
                }
            } catch (RuntimeException re) {
                throw re;
            } catch (Exception ex) {
                throw new RuntimeException("Failed loading compiled .lynj classes: " + ex.getMessage(), ex);
            }
        } finally {
            if (!built) BuildDirs.release(workDir); // a failed build leaves nothing behind
        }

        versionHash = FileCompiler.sha1Hex(String.join(":", hashes) + ":" + BrowserRuntime.version()).substring(0, 12);
        buildFileRoutes(paths);
        pageRoutes.sort(Comparator.comparingInt((PageRoute r) -> routeWeight(r.pattern())).thenComparing(PageRoute::pattern));
        endpoints.sort(Comparator.comparingInt((EndpointRoute r) -> routeWeight(r.pattern())).thenComparing(EndpointRoute::pattern));
    }

    /** A .lynj path as stack traces show it: relative to the project root (ui/api/fns.lynj) when inside it. */
    /**
     * Every {@code <Name ...>} tag must name a component some .lynj file defines. Components are only looked up
     * when a page renders, so without this check a typo or a component never added builds fine and fails later
     * with "Unknown component" on whichever request reaches it first.
     */
    private void checkComponentReferences() {
        Set<String> defined = new HashSet<>();
        for (CompiledFile cf : compiledFiles.values()) for (CompDef cd : cf.analysis().components()) defined.add(cd.name);

        List<CompileError> errors = new ArrayList<>();
        List<Path> files = new ArrayList<>(compiledFiles.keySet());
        Collections.sort(files);
        for (Path p : files) {
            CompiledFile cf = compiledFiles.get(p);
            Map<String, Integer> unknown = new TreeMap<>(); // "line:name" in source order, once each
            for (dev.lyn.compiler.JsxAst.JsxNode n : cf.analysis().jsxNodes()) collectUnknownComponents(n, defined, unknown);
            if (unknown.isEmpty()) continue;
            String[] lines = String.valueOf(cf.analysis().rawSource()).split("\n", -1);
            List<Map.Entry<String, Integer>> sorted = new ArrayList<>(unknown.entrySet());
            sorted.sort(Comparator.comparingInt(Map.Entry::getValue));
            for (Map.Entry<String, Integer> e : sorted) {
                String name = e.getKey().substring(e.getKey().indexOf(':') + 1);
                int line = e.getValue();
                Matcher m = Pattern.compile("<" + Pattern.quote(name) + "(?![\\w$])").matcher(line >= 1 && line <= lines.length ? lines[line - 1] : "");
                errors.add(new CompileError(unknownComponentMessage(name, defined), cf.file(), Math.max(1, line), m.find() ? m.start() + 1 : 1));
            }
        }
        if (!errors.isEmpty()) throw errors.size() == 1 ? errors.get(0) : new LynErrors.CompileErrors(errors);
    }

    private static void collectUnknownComponents(dev.lyn.compiler.JsxAst.JsxNode n, Set<String> defined, Map<String, Integer> out) {
        List<dev.lyn.compiler.JsxAst.JsxNode> kids = Collections.emptyList();
        if (n instanceof dev.lyn.compiler.JsxAst.Component) {
            dev.lyn.compiler.JsxAst.Component c = (dev.lyn.compiler.JsxAst.Component) n;
            if (!defined.contains(c.name())) out.put(c.line() + ":" + c.name(), c.line());
            kids = c.children();
        } else if (n instanceof dev.lyn.compiler.JsxAst.Element) {
            kids = ((dev.lyn.compiler.JsxAst.Element) n).children();
        } else if (n instanceof dev.lyn.compiler.JsxAst.Fragment) {
            kids = ((dev.lyn.compiler.JsxAst.Fragment) n).children();
        }
        for (dev.lyn.compiler.JsxAst.JsxNode k : kids) collectUnknownComponents(k, defined, out);
    }

    static String unknownComponentMessage(String name, Set<String> defined) {
        String msg = "Unknown component <" + name + ">: no .lynj file in this project defines it.";
        for (String d : defined) {
            if (d.equalsIgnoreCase(name)) return msg + " Did you mean <" + d + ">? Component names are case-sensitive.";
        }
        if (dev.lyn.ui.UiKit.find(name) != null) {
            return msg + " It is a built-in UI component: run `lynj ui:add " + name + "` to add it to ui/components/.";
        }
        return msg + " Define it as `public LynNode " + name + "(...)` in a .lynj file under ui/, or check the spelling.";
    }

    public String displayPath(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        return (abs.startsWith(config.root) ? config.root.relativize(abs) : abs).toString().replace('\\', '/');
    }

    private void compileJavaBatch(List<File> files, Path outDir, Map<String, CompiledFile> byClass) {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) {
            throw new IllegalStateException("JDK JavaCompiler unavailable — run lyn-java with a JDK 8+ (not JRE-only)");
        }
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = javac.getStandardFileManager(diags, null, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromFiles(files);
            String cp = System.getProperty("java.class.path", "");
            // Compile for host JDK (supports Java 8 through Java 27+ natively without forcing a single version)
            // -g: local variable names too (javac's default is lines + source only), so debuggers and
            // NullPointerException messages say "s" instead of "<local3>"
            List<String> opts = Arrays.asList("-g", "-d", outDir.toString(), "-classpath", cp);
            boolean ok = Boolean.TRUE.equals(javac.getTask(null, fm, diags, opts, null, units).call());
            if (!ok) {
                // Report each javac error at the .lynj line it came from (generated files are an implementation detail)
                List<CompileError> errors = new ArrayList<>();
                for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
                    if (d.getKind() != Diagnostic.Kind.ERROR) continue;
                    String gen = d.getSource() != null ? d.getSource().getName() : null;
                    String msg = d.getMessage(null);
                    CompiledFile cf = null;
                    if (gen != null) {
                        String base = Paths.get(gen).getFileName().toString();
                        if (base.endsWith(".java")) cf = byClass.get(base.substring(0, base.length() - 5));
                    }
                    int genLine = (int) Math.max(0, d.getLineNumber());
                    if (cf != null) {
                        int src = cf.sourceLine(genLine);
                        errors.add(new CompileError(msg + (src > 0 ? "" : " (in generated code, " + cf.className() + ".java:" + genLine + ")"),
                            cf.file(), src > 0 ? src : 1, 1));
                    } else {
                        errors.add(new CompileError(msg, gen != null ? gen : config.uiDir.toString(), Math.max(1, genLine),
                            (int) Math.max(1, d.getColumnNumber())));
                    }
                }
                if (errors.isEmpty()) errors.add(new CompileError("Java compilation failed", config.uiDir.toString(), 1, 1));
                throw errors.size() == 1 ? errors.get(0) : new LynErrors.CompileErrors(errors);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Method findMethodByName(Class<?> cls, String name, int arity) {
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == arity) return m;
        }
        return null;
    }

    private void buildFileRoutes(List<Path> paths) {
        Path pagesDir = config.uiDir.resolve("pages").normalize();
        if (!Files.isDirectory(pagesDir)) return;

        Set<String> explicitFiles = new HashSet<>();
        for (PageRoute pr : pageRoutes) if (pr.explicit()) explicitFiles.add(pr.file());

        for (Path p : paths) {
            if (!p.startsWith(pagesDir)) continue;
            String fileName = p.getFileName().toString();
            String base = fileName.substring(0, fileName.length() - 5);
            CompiledFile cf = compiledFiles.get(p);
            if (cf == null || cf.analysis().components().isEmpty()) continue;
            CompDef lastComp = cf.analysis().components().get(cf.analysis().components().size() - 1);

            if (base.equals("layout")) continue;
            if (base.equals("not_found")) {
                CompiledPattern pat = compilePattern("/*path");
                notFoundRoute = new PageRoute("/*path", pat.regex, pat.names, lastComp.name, layoutsForFile(p), p.toString(), false);
                continue;
            }
            if (explicitFiles.contains(p.toString())) continue;

            String rel = pagesDir.relativize(p).toString().replace('\\', '/');
            String url = "/" + rel.substring(0, rel.length() - 5);
            if (url.endsWith("/index")) url = url.substring(0, url.length() - 6);
            if (url.isEmpty()) url = "/";
            url = url.replaceAll("\\[\\.\\.\\.([A-Za-z_]\\w*)\\]", "*$1");
            url = url.replaceAll("\\[([A-Za-z_]\\w*)\\]", ":$1");

            CompiledPattern pat = compilePattern(url);
            pageRoutes.add(new PageRoute(url, pat.regex, pat.names, lastComp.name, layoutsForFile(p), p.toString(), false));
        }
    }

    private List<String> layoutsForFile(Path file) {
        Path pagesDir = config.uiDir.resolve("pages").normalize();
        Path dir = file.getParent().normalize();
        List<String> out = new ArrayList<>();
        if (!dir.startsWith(pagesDir)) return out;

        Path rel = pagesDir.relativize(dir);
        Path cur = pagesDir;
        List<Path> checkDirs = new ArrayList<>();
        checkDirs.add(pagesDir);
        if (!rel.toString().isEmpty()) {
            for (Path seg : rel) {
                cur = cur.resolve(seg);
                checkDirs.add(cur);
            }
        }
        for (Path d : checkDirs) {
            Path lf = d.resolve("layout.lynj").normalize();
            CompiledFile cf = compiledFiles.get(lf);
            if (cf != null && !cf.analysis().components().isEmpty()) {
                List<CompDef> cs = cf.analysis().components();
                out.add(cs.get(cs.size() - 1).name);
            }
        }
        return out;
    }

    public Match<PageRoute> matchPage(String path) {
        String p = (path.length() > 1 && path.endsWith("/")) ? path.substring(0, path.length() - 1) : path;
        for (PageRoute r : pageRoutes) {
            Matcher m = r.regex().matcher(p);
            if (m.matches()) {
                Map<String, String> params = new LinkedHashMap<>();
                for (int i = 0; i < r.paramNames().size(); i++) params.put(r.paramNames().get(i), m.group(i + 1));
                return new Match<>(r, params);
            }
        }
        return null;
    }

    public Match<EndpointRoute> matchEndpoint(String method, String path) {
        String mUp = method.toUpperCase(Locale.ROOT);
        String p = (path.length() > 1 && path.endsWith("/")) ? path.substring(0, path.length() - 1) : path;
        for (EndpointRoute ep : endpoints) {
            if (!ep.methods().contains(mUp) && !ep.methods().contains("ANY")) continue;
            Matcher m = ep.regex().matcher(p);
            if (m.matches()) {
                Map<String, String> params = new LinkedHashMap<>();
                for (int i = 0; i < ep.paramNames().size(); i++) params.put(ep.paramNames().get(i), m.group(i + 1));
                return new Match<>(ep, params);
            }
        }
        return null;
    }

    public PageRoute notFoundRoute() { return notFoundRoute; }

    public RenderResult renderPage(PageRoute route, Map<String, String> params, String path,
                                   Map<String, String> query, Object user) {
        LynProject prev = ACTIVE.get();
        ACTIVE.set(this);
        try {
            ComponentContext ctx = new ComponentContext(new ContextStore(), liveHub, user);
            Page.reset(config.title, path, query, params);
            ZIndex.reset();

            String html = ComponentContext.withContext(ctx, () -> {
                Map<String, Object> props = new LinkedHashMap<String, Object>(params);
                LynNode node = renderActiveComponent(route.comp(), props);
                String body = node.html();
                List<String> layouts = route.layouts();
                for (int i = layouts.size() - 1; i >= 0; i--) {
                    String lname = layouts.get(i);
                    LynNode slot = new LynNode("<lyn-slot data-pe-slot=\"" + lname + "\">" + body + "</lyn-slot>");
                    body = renderActiveComponent(lname, Java8.<String, Object>mapOf("children", slot)).html();
                }
                return body;
            });

            Page.State snap = Page.snapshot();
            String finalHtml = injectDocument(html, ctx, snap, route.layouts());
            return new RenderResult(finalHtml, snap.status, snap.headers, snap.redirectUrl, snap.redirectStatus, ctx, snap.redirectExternal);
        } finally {
            if (prev == null) ACTIVE.remove(); else ACTIVE.set(prev);
        }
    }

    public FragmentResult renderFragment(String compName, Map<String, Object> props, ComponentContext ctx) {
        LynProject prev = ACTIVE.get();
        ACTIVE.set(this);
        ComponentContext useCtx = ctx != null ? ctx : new ComponentContext(new ContextStore(), liveHub, null);
        try {
            String html = ComponentContext.withContext(useCtx, () -> renderActiveComponent(compName, props).html());
            return new FragmentResult(html, useCtx);
        } finally {
            if (prev == null) ACTIVE.remove(); else ACTIVE.set(prev);
        }
    }

    public String runtimeScriptsForCtx(ComponentContext ctx, Boolean spaOverride, Boolean devOverride) {
        StringBuilder compJs = new StringBuilder();
        for (String cname : ctx.usedComponents()) {
            CompEntry c = components.get(cname);
            if (c != null) compJs.append(c.js());
        }
        boolean dev = devOverride != null ? devOverride : config.dev;
        boolean spa = spaOverride != null ? spaOverride : "spa".equals(config.navigation);
        return BrowserRuntime.runtimeTags(
            ctx.usedModules(), ctx.usedJv(), compJs.toString(),
            "/_lyn/assets", dev, spa, ctx.hasIslands(), ctx.renderStateScripts()
        );
    }

    private String injectDocument(String html, ComponentContext ctx, Page.State snap, List<String> layouts) {
        boolean isFullDoc = Pattern.compile("<html\\b", Pattern.CASE_INSENSITIVE).matcher(html).find();
        boolean spa = "spa".equals(config.navigation);

        List<String> metas = new ArrayList<>();
        metas.add("<meta name=\"lyn-version\" content=\"" + escHtml(versionHash) + "\">");
        if (spa) metas.add("<meta name=\"lyn-navigation\" content=\"spa\">");
        metas.add("<meta name=\"lyn-rpc\" content=\"" + escHtml(config.rpcPath) + "\">");
        if (!layouts.isEmpty()) metas.add("<meta name=\"lyn-layouts\" content=\"" + escHtml(String.join(",", layouts)) + "\">");
        if (Permissions.isActive() || ctx.user() != null) {
            List<String> effPerms = Permissions.effectivePermissions(ctx.user());
            if (Permissions.isActive() || !effPerms.isEmpty()) {
                metas.add("<meta name=\"lyn-permissions\" content=\"" + escHtml(LynJson.stringify(effPerms)) + "\">");
            }
        }
        metas.addAll(snap.head);
        String metaHtml = String.join("\n    ", metas);
        String scripts = runtimeScriptsForCtx(ctx, null, null);

        if (!isFullDoc) {
            String t = escHtml(snap.title != null ? snap.title : config.title);
            return "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n"
                + "    <meta charset=\"utf-8\">\n"
                + "    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "    <title>" + t + "</title>\n    " + metaHtml + "\n</head>\n<body>\n"
                + html + "\n" + scripts + "</body>\n</html>\n";
        }

        if (snap.title != null) {
            String t = escHtml(snap.title);
            if (Pattern.compile("<title>.*?</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html).find()) {
                html = html.replaceFirst("(?is)<title>.*?</title>", Matcher.quoteReplacement("<title>" + t + "</title>"));
            } else {
                metaHtml = "<title>" + t + "</title>\n    " + metaHtml;
            }
        }
        html = html.replaceFirst("(?i)</head>", Matcher.quoteReplacement(metaHtml + "\n</head>"));
        if (!scripts.isEmpty()) {
            if (Pattern.compile("</body>", Pattern.CASE_INSENSITIVE).matcher(html).find()) {
                html = html.replaceFirst("(?i)</body>", Matcher.quoteReplacement(scripts + "</body>"));
            } else {
                html += "\n" + scripts;
            }
        }
        return html;
    }

    public int writeCache() {
        try {
            Files.createDirectories(config.cacheDir);
            int n = 0;
            for (CompiledFile cf : compiledFiles.values()) {
                Java8.writeString(config.cacheDir.resolve(cf.className() + ".java"), cf.javaCode());
                n++;
            }
            return n;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void clearCache() {
        if (!Files.exists(config.cacheDir)) return;
        try (Stream<Path> s = Files.walk(config.cacheDir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    public CheckResult checkAll() {
        List<Path> paths = discoverFiles();
        List<Map<String, Object>> diags = new ArrayList<>();
        try {
            rebuild();
        } catch (CompileError ce) {
            List<CompileError> all = ce instanceof LynErrors.CompileErrors ? ((LynErrors.CompileErrors) ce).errors : Collections.singletonList(ce);
            for (CompileError e : all) {
                diags.add(Java8.linkedMap("file", e.file, "line", e.line, "col", e.col, "severity", "error", "message", e.rawMessage));
            }
        } catch (Exception ex) {
            diags.add(Java8.linkedMap("file", config.uiDir.toString(), "line", 1, "col", 1, "severity", "error", "message", String.valueOf(ex.getMessage())));
        }
        return new CheckResult(paths.size(), diags, diags.isEmpty());
    }

    private static CompiledPattern compilePattern(String pat) {
        String p = (pat == null || pat.isEmpty()) ? "/" : pat;
        if (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        if (p.equals("/")) return new CompiledPattern(Pattern.compile("\\A/\\z"), Collections.<String>emptyList());

        String[] segs = p.substring(1).split("/", -1);
        List<String> rx = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String seg : segs) {
            if (seg.startsWith("*")) {
                names.add(seg.substring(1));
                rx.add("(.+)");
            } else if (seg.startsWith(":")) {
                names.add(seg.substring(1));
                rx.add("([^/]+)");
            } else if (seg.startsWith("{") && seg.endsWith("}") && seg.length() > 2) {
                names.add(seg.substring(1, seg.length() - 1));
                rx.add("([^/]+)");
            } else {
                rx.add(Pattern.quote(seg));
            }
        }
        return new CompiledPattern(Pattern.compile("\\A/" + String.join("/", rx) + "\\z"), names);
    }

    private static int routeWeight(String pat) {
        if ("/".equals(pat)) return 0;
        if (pat.contains("*")) return 300;
        if (pat.contains(":")) return 200;
        return 100 - (int) pat.chars().filter(c -> c == '/').count();
    }

    public static String escHtml(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
