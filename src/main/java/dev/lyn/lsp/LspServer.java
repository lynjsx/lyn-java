package dev.lyn.lsp;

import dev.lyn.LynConfig;
import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.Analyzer;
import dev.lyn.compiler.Analyzer.*;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.*;

/**
 * Built-in zero-dependency LSP 3.17 Language Server for .lynj files over stdio (Java 8+).
 */
public final class LspServer {
    private static final List<Map<String, Object>> COMPLETIONS = Java8.listOf(
        comp("state", 3, "state(initial)", "Declare reactive component state synced from SSR to browser."),
        comp("call", 3, "call(url, opts)", "Reactive HTTP/upload wrapper with .data, .status, .error, .loading, .progress, .errorData, .code, and .run()."),
        comp("live", 3, "live(channel, initialData)", "Subscribe to real-time LiveHub updates over SSE/ETag."),
        comp("context", 3, "context(key, defaultValue)", "Read or share reactive context across nested components."),
        comp("navigate", 3, "navigate(url)", "SPA/shallow URL navigation helper."),
        comp("zIndexNext", 3, "zIndexNext(layer)", "Allocate next z-index on a named layer (modal, popover, toast, overlay)."),
        comp("zIndexRelease", 3, "zIndexRelease(layer, z)", "Release a previously allocated z-index."),
        comp("jobProgress", 3, "jobProgress(jobId)", "Read live progress snapshot for a queued LynQueue job."),
        comp("validate", 3, "validate(data, rules)", "Validate a map of values and throw HTTP 422 ValidationError on failure."),
        comp("Page.title", 2, "Page.title(title)", "Set document <title> (supports reactive state updates in browser)."),
        comp("Page.meta", 2, "Page.meta(name, content)", "Set a <meta> tag on the page."),
        comp("Page.status", 2, "Page.status(code)", "Set HTTP status code for the rendered page."),
        comp("Page.redirect", 2, "Page.redirect(url)", "Redirect page render to another URL."),
        comp("@Route", 14, "@Route(\"/path\")", "Register an explicit page or HTTP endpoint route."),
        comp("@Auth", 14, "@Auth", "Require an authenticated session (optional role=\"...\")."),
        comp("@RateLimit", 14, "@RateLimit(max = 60, per = 60)", "Throttle requests per remote address."),
        comp("@Permission", 14, "@Permission(value = \"tasks.edit\", label = \"Edit Tasks\")", "Declare a granular RBAC Permission Object on a component, endpoint, or RPC."),
        comp("@Service", 14, "@Service(\"billing\")", "Run this server function in that service's process under lynj serve --split, or where LynService has its address."),
        comp("@Middleware", 14, "@Middleware(\"audit\")", "Run a middleware registered with app.middleware(name, mw), or a class implementing LynApp.Middleware, on this page, layout, endpoint or server function."),
        comp("@Admin", 14, "@Admin(group = \"Users\", type = Admin.TABLE, title = \"All Users\")", "Register an endpoint or server method in the /_lyn/admin Application Admin Console."),
        comp("isAllowed", 3, "isAllowed(\"permission.key\")", "Check whether the active user holds the specified Permission Object (supports OR `a|b` and wildcards)."),
        comp("is_allowed", 3, "is_allowed(\"permission.key\")", "Snake-case alias for isAllowed(\"permission.key\") synced to browser islands.")
    );

    private static final Map<String, String> HOVER_DOCS = Java8.stringMap(
        "state", "`state(initial)` — Declares a reactive state variable in a `.lynj` component. Serialized from Java SSR and mutated reactively in the browser without writing JS.",
        "call", "`call(url, opts)` — Returns a `LynCall` with `.data`, `.status`, `.error`, `.loading`, `.progress` (0–100 upload %), `.errorData` (a failed response's data, such as a 422's `{\"errors\": {...}}`), `.code` (the last HTTP status), and `.run(body)`.",
        "live", "`live(channel, initial)` — Subscribes the component to real-time `LiveHub` broadcasts (SSE + ETag 304 fallback) and refreshes automatically.",
        "context", "`context(key, defaultValue)` — Shares reactive state across nested `.lynj` components.",
        "navigate", "`navigate(url)` / `navigate(url, mapOf(\"shallow\", true))` — Updates browser URL and SPA view without full reload.",
        "zIndexNext", "`zIndexNext(layer)` — Allocates the next z-index value on `layer` (`modal`, `popover`, `toast`, `overlay`).",
        "Page", "`Page.title(...)`, `Page.meta(...)`, `Page.status(...)`, `Page.redirect(...)` — Reactive page head & HTTP response controls.",
        "validate", "`validate(data, rules)` — Validates fields (`required`, `min:N`, `max:N`, `email`, `in:a,b`) and throws HTTP 422 on failure.",
        "jobProgress", "`jobProgress(jobId)` — Returns live `{id, status, percent, message, attempts}` for a `LynQueue` job.",
        "isAllowed", "`isAllowed(\"key\")` — Checks whether the active user has the granular RBAC Permission Object (supports `a|b` and wildcards `*`, `tasks.*`). Hydrated into browser islands via `<meta name=\"lyn-permissions\">`.",
        "is_allowed", "`is_allowed(\"key\")` — Alias for `isAllowed(\"key\")` in `.lynj` components and Java server methods.",
        "Permission", "`@Permission(value = \"key\", label = \"...\", group = \"...\", fallback = \"...\")` — Repeatable annotation guarding a component, endpoint, or RPC with a granular Permission Object.",
        "Admin", "`@Admin(group = \"...\", type = Admin.TABLE, title = \"...\")` — Registers a `.lynj` endpoint or server method in `/_lyn/admin`."
    );

    private static Map<String, Object> comp(String label, int kind, String detail, String doc) {
        return Java8.linkedMap("label", label, "kind", kind, "detail", detail, "documentation", doc);
    }

    private final Map<String, String> documents = new LinkedHashMap<>();
    private final List<Map<String, Object>> outgoingNotifications = new ArrayList<>();
    private boolean shutdownRequested = false;

    /** After an edit, javac runs once typing pauses this long (didOpen and didSave check at once). */
    static final long CHANGE_DEBOUNCE_MS = 300;
    /** A javac check that takes longer than this is given up: the page then shows Lyn's own findings only. */
    static final long HOST_CHECK_TIMEOUT_MS = 20000;
    /** The timeout in use (tests shorten it). */
    static volatile long hostCheckTimeoutMs = HOST_CHECK_TIMEOUT_MS;

    // While run() serves a stream, javac checks run off the request path and publish when they finish;
    // without it (handleMessage called directly) they run inline, so the result is there on return.
    private volatile OutputStream asyncOut;
    private final Object writeLock = new Object();
    private final Map<String, Long> generations = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingChecks = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;
    private ExecutorService javacRunner;
    private boolean loggedNoJavac;
    private boolean hostChecks = true;

    /** Turns javac checks off (only Lyn's own compiler runs), e.g. for a client that only wants Lyn's errors. */
    public LspServer hostChecks(boolean on) {
        this.hostChecks = on;
        return this;
    }

    public void runStdio() throws IOException {
        run(System.in, System.out);
    }

    @SuppressWarnings("unchecked")
    public void run(InputStream in, OutputStream out) throws IOException {
        BufferedInputStream bin = new BufferedInputStream(in);
        asyncOut = out;
        try {
            serve(bin, out);
        } finally {
            asyncOut = null;
            stopWorkers();
        }
    }

    @SuppressWarnings("unchecked")
    private void serve(BufferedInputStream bin, OutputStream out) throws IOException {
        while (true) {
            String raw = readMessage(bin);
            if (raw == null) break;
            Object parsed = LynJson.parse(raw);
            if (!(parsed instanceof Map<?, ?>)) continue;
            Map<String, Object> msg = (Map<String, Object>) parsed;

            outgoingNotifications.clear();
            Map<String, Object> reply = handleMessage(msg);
            for (Map<String, Object> note : outgoingNotifications) {
                writeMessage(out, note);
            }
            if (reply != null) {
                writeMessage(out, reply);
            }
            if ("exit".equals(msg.get("method"))) break;
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> handleMessage(Map<String, Object> msg) {
        String method = msg.get("method") != null ? String.valueOf(msg.get("method")) : "";
        Object id = msg.get("id");
        Map<String, Object> params = msg.get("params") instanceof Map<?, ?> ? (Map<String, Object>) msg.get("params") : Collections.<String, Object>emptyMap();

        if ("initialize".equals(method)) {
            Map<String, Object> caps = new LinkedHashMap<>();
            caps.put("textDocumentSync", 1);
            caps.put("documentSymbolProvider", true);
            caps.put("hoverProvider", true);
            caps.put("completionProvider", Java8.linkedMap("triggerCharacters", Java8.listOf(".", "@", "<")));
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("capabilities", caps);
            res.put("serverInfo", Java8.linkedMap("name", "lyn-java-lsp", "version", LynConfig.VERSION));
            return okResponse(id, res);
        }
        if ("initialized".equals(method) || "exit".equals(method)) return null;
        if ("shutdown".equals(method)) {
            shutdownRequested = true;
            return okResponse(id, null);
        }
        if ("textDocument/didOpen".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            String text = String.valueOf(td.getOrDefault("text", ""));
            documents.put(uri, text);
            publishDiagnostics(uri, text, 0);
            return null;
        }
        if ("textDocument/didChange".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            List<?> changes = params.get("contentChanges") instanceof List<?> ? (List<?>) params.get("contentChanges") : Collections.emptyList();
            if (!changes.isEmpty() && changes.get(changes.size() - 1) instanceof Map<?, ?>) {
                Map<?, ?> cm = (Map<?, ?>) changes.get(changes.size() - 1);
                String text = String.valueOf(cm.get("text"));
                documents.put(uri, text);
                publishDiagnostics(uri, text, CHANGE_DEBOUNCE_MS);
            }
            return null;
        }
        if ("textDocument/didSave".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            String text = params.containsKey("text") ? String.valueOf(params.get("text")) : documents.getOrDefault(uri, "");
            documents.put(uri, text);
            publishDiagnostics(uri, text, 0);
            return null;
        }
        if ("textDocument/didClose".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            documents.remove(uri);
            generations.merge(uri, 1L, Long::sum);
            ScheduledFuture<?> pending = pendingChecks.remove(uri);
            if (pending != null) pending.cancel(false);
            emitNotification("textDocument/publishDiagnostics", Java8.linkedMap("uri", uri, "diagnostics", Collections.emptyList()));
            return null;
        }
        if ("textDocument/documentSymbol".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            return okResponse(id, symbolsFor(uri, documents.getOrDefault(uri, "")));
        }
        if ("textDocument/completion".equals(method)) {
            return okResponse(id, COMPLETIONS);
        }
        if ("textDocument/hover".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            Map<String, Object> pos = params.get("position") instanceof Map<?, ?> ? (Map<String, Object>) params.get("position") : Collections.<String, Object>emptyMap();
            int line = pos.get("line") instanceof Number ? ((Number) pos.get("line")).intValue() : 0;
            int ch = pos.get("character") instanceof Number ? ((Number) pos.get("character")).intValue() : 0;
            String word = wordAt(documents.getOrDefault(uri, ""), line, ch);
            String doc = HOVER_DOCS.get(word);
            if (doc == null) return okResponse(id, null);
            return okResponse(id, Java8.linkedMap("contents", Java8.linkedMap("kind", "markdown", "value", doc)));
        }
        return id != null ? errorResponse(id, -32601, "Method not found: " + method) : null;
    }

    public List<Map<String, Object>> drainNotifications() {
        List<Map<String, Object>> copy = new ArrayList<>(outgoingNotifications);
        outgoingNotifications.clear();
        return copy;
    }

    public boolean isShutdownRequested() { return shutdownRequested; }

    /**
     * Lyn's own compiler runs at once; when it accepts the page, javac checks the Java it generates (undeclared
     * names, syntax and type errors in the page's Java). The page's diagnostics are published once, with both.
     */
    private void publishDiagnostics(String uri, String text, long delayMs) {
        long gen = generations.merge(uri, 1L, Long::sum);
        ScheduledFuture<?> pending = pendingChecks.remove(uri);
        if (pending != null) pending.cancel(false);

        String path = uriToPath(uri);
        Path file = null;
        try {
            if (uri != null && uri.startsWith("file:")) file = Paths.get(path);
        } catch (RuntimeException ignored) {}
        Path root = file != null ? HostCheck.projectRoot(file) : null;
        List<Map<String, Object>> diags = new ArrayList<>();
        CompiledFile cf = null;
        try {
            if (root != null) {
                Analysis a = FileCompiler.analyze(text, file.toAbsolutePath().normalize().toString());
                cf = FileCompiler.compileAnalyzed(a, HostCheck.CLASS_NAME, HostCheck.projectFns(root, file));
            } else {
                cf = FileCompiler.compileSource(text, path, HostCheck.CLASS_NAME);
            }
        } catch (CompileError ce) {
            int ln = Math.max(0, ce.line - 1);
            int col = Math.max(0, ce.col - 1);
            diags.add(diagnostic(ln, col, col + 1, 1, ce.rawMessage, "lyn-java"));
        } catch (Exception ex) {
            diags.add(diagnostic(0, 0, 1, 1, String.valueOf(ex.getMessage()), "lyn-java"));
        }
        if (cf == null || !hostChecks || !javacAvailable()) {
            emitNotification("textDocument/publishDiagnostics", Java8.linkedMap("uri", uri, "diagnostics", diags));
            return;
        }
        final CompiledFile compiled = cf;
        if (asyncOut == null) {
            emitNotification("textDocument/publishDiagnostics", Java8.linkedMap("uri", uri, "diagnostics", hostDiagnostics(compiled, text, root)));
            return;
        }
        Runnable task = () -> {
            if (!Long.valueOf(gen).equals(generations.get(uri))) return;
            List<Map<String, Object>> found;
            Future<List<Map<String, Object>>> f = javacRunner().submit(() -> hostDiagnostics(compiled, text, root));
            try {
                found = f.get(hostCheckTimeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException te) {
                f.cancel(true);
                System.err.println("lyn-java lsp: javac took over " + hostCheckTimeoutMs + " ms on " + uri + "; showing Lyn's own diagnostics only");
                found = Collections.emptyList();
            } catch (Exception ex) {
                found = Collections.emptyList();
            }
            if (!Long.valueOf(gen).equals(generations.get(uri))) return; // the page changed meanwhile: a newer check follows
            sendAsync(Java8.linkedMap("jsonrpc", "2.0", "method", "textDocument/publishDiagnostics",
                "params", Java8.linkedMap("uri", uri, "diagnostics", found)));
        };
        pendingChecks.put(uri, scheduler().schedule(task, delayMs, TimeUnit.MILLISECONDS));
    }

    /** javac's findings in a compiled page, as LSP diagnostics (empty when javac finds nothing or can't run). */
    static List<Map<String, Object>> hostDiagnostics(CompiledFile cf, String text, Path root) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            for (HostCheck.Problem p : HostCheck.check(cf, text, root)) {
                out.add(diagnostic(p.line - 1, p.col - 1, p.endCol - 1, p.error ? 1 : 2, p.message, "javac"));
            }
        } catch (RuntimeException ex) {
            System.err.println("lyn-java lsp: javac check failed: " + ex);
        }
        return out;
    }

    /**
     * The diagnostics for a page's text, as the language server publishes them (Lyn's compiler, then javac):
     * for tests and tools. {@code path} places the page in its project (helper classes, other pages' functions).
     */
    public static List<Map<String, Object>> diagnosticsFor(String path, String text) {
        LspServer s = new LspServer();
        s.publishDiagnostics(Paths.get(path).toAbsolutePath().normalize().toUri().toString(), text, 0);
        List<Map<String, Object>> n = s.drainNotifications();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> d = (List<Map<String, Object>>) ((Map<String, Object>) n.get(n.size() - 1).get("params")).get("diagnostics");
        return d;
    }

    private boolean javacAvailable() {
        if (HostCheck.compiler() != null) return true;
        if (!loggedNoJavac) {
            loggedNoJavac = true;
            System.err.println("lyn-java lsp: no JDK compiler (javax.tools) in this Java; only Lyn's own errors are reported. Run lynj with a JDK to see javac's.");
        }
        return false;
    }

    private static Map<String, Object> diagnostic(int line, int col, int endCol, int severity, String message, String source) {
        return Java8.linkedMap(
            "range", Java8.linkedMap(
                "start", Java8.linkedMap("line", line, "character", col),
                "end", Java8.linkedMap("line", line, "character", Math.max(endCol, col + 1))
            ),
            "severity", severity,
            "source", source,
            "message", message
        );
    }

    private synchronized ScheduledExecutorService scheduler() {
        if (scheduler == null) scheduler = Executors.newSingleThreadScheduledExecutor(daemon("lyn-lsp-check"));
        return scheduler;
    }

    private synchronized ExecutorService javacRunner() {
        if (javacRunner == null) javacRunner = Executors.newCachedThreadPool(daemon("lyn-lsp-javac"));
        return javacRunner;
    }

    private static ThreadFactory daemon(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    private synchronized void stopWorkers() {
        if (scheduler != null) scheduler.shutdownNow();
        if (javacRunner != null) javacRunner.shutdownNow();
        scheduler = null;
        javacRunner = null;
        pendingChecks.clear();
    }

    private void sendAsync(Map<String, Object> note) {
        OutputStream out = asyncOut;
        if (out == null) return;
        try {
            writeMessage(out, note);
        } catch (IOException ignored) {}
    }

    private List<Map<String, Object>> symbolsFor(String uri, String text) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            Analysis a = new Analyzer(text, uriToPath(uri)).analyze();
            for (CompDef c : a.components()) {
                int ln = Math.max(0, c.line - 1);
                Map<String, Object> rng = Java8.linkedMap(
                    "start", Java8.linkedMap("line", ln, "character", 0),
                    "end", Java8.linkedMap("line", ln, "character", c.name.length())
                );
                out.add(Java8.linkedMap(
                    "name", c.name,
                    "detail", c.route != null ? "@Route(\"" + c.route.path() + "\")" : "Component",
                    "kind", 5,
                    "range", rng,
                    "selectionRange", rng
                ));
            }
            for (FnDef f : a.functions()) {
                int ln = Math.max(0, f.line - 1);
                Map<String, Object> rng = Java8.linkedMap(
                    "start", Java8.linkedMap("line", ln, "character", 0),
                    "end", Java8.linkedMap("line", ln, "character", f.name.length())
                );
                out.add(Java8.linkedMap(
                    "name", f.name,
                    "detail", f.route != null ? "@Route(\"" + f.route.path() + "\")" : "Server Function",
                    "kind", 12,
                    "range", rng,
                    "selectionRange", rng
                ));
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void emitNotification(String method, Map<String, Object> params) {
        outgoingNotifications.add(Java8.linkedMap("jsonrpc", "2.0", "method", method, "params", params));
    }

    private static Map<String, Object> okResponse(Object id, Object result) {
        return Java8.linkedMap("jsonrpc", "2.0", "id", id, "result", result);
    }

    private static Map<String, Object> errorResponse(Object id, int code, String message) {
        return Java8.linkedMap("jsonrpc", "2.0", "id", id, "error", Java8.linkedMap("code", code, "message", message));
    }

    private static String uriToPath(String uri) {
        try {
            if (uri != null && uri.startsWith("file:")) return new File(URI.create(uri)).getPath();
        } catch (Exception ignored) {}
        return uri == null ? "<memory>.lynj" : uri;
    }

    private static String wordAt(String text, int line, int ch) {
        String[] lines = text.split("\n", -1);
        if (line < 0 || line >= lines.length) return "";
        String s = lines[line];
        int c = Math.min(Math.max(0, ch), s.length());
        int start = c;
        while (start > 0 && isIdent(s.charAt(start - 1))) start--;
        int end = c;
        while (end < s.length() && isIdent(s.charAt(end))) end++;
        return s.substring(start, end);
    }

    private static boolean isIdent(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static String readMessage(BufferedInputStream in) throws IOException {
        int contentLength = -1;
        StringBuilder lineBuf = new StringBuilder();
        while (true) {
            int b = in.read();
            if (b == -1) return null;
            if (b == '\r') continue;
            if (b == '\n') {
                String line = lineBuf.toString();
                lineBuf.setLength(0);
                if (line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                    contentLength = Integer.parseInt(line.substring(colon + 1).trim());
                }
            } else {
                lineBuf.append((char) b);
            }
        }
        if (contentLength < 0) return null;
        byte[] body = Java8.readNBytes(in, contentLength);
        return new String(body, StandardCharsets.UTF_8);
    }

    private void writeMessage(OutputStream out, Map<String, Object> msg) throws IOException {
        byte[] bytes = LynJson.stringify(msg).getBytes(StandardCharsets.UTF_8);
        String header = "Content-Length: " + bytes.length + "\r\n\r\n";
        synchronized (writeLock) {
            out.write(header.getBytes(StandardCharsets.US_ASCII));
            out.write(bytes);
            out.flush();
        }
    }
}
