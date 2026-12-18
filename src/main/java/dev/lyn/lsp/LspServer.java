package dev.lyn.lsp;

import dev.lyn.LynConfig;
import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.Analyzer;
import dev.lyn.compiler.Analyzer.*;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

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

    public void runStdio() throws IOException {
        run(System.in, System.out);
    }

    @SuppressWarnings("unchecked")
    public void run(InputStream in, OutputStream out) throws IOException {
        BufferedInputStream bin = new BufferedInputStream(in);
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
            publishDiagnostics(uri, text);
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
                publishDiagnostics(uri, text);
            }
            return null;
        }
        if ("textDocument/didSave".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            String text = params.containsKey("text") ? String.valueOf(params.get("text")) : documents.getOrDefault(uri, "");
            documents.put(uri, text);
            publishDiagnostics(uri, text);
            return null;
        }
        if ("textDocument/didClose".equals(method)) {
            Map<String, Object> td = params.get("textDocument") instanceof Map<?, ?> ? (Map<String, Object>) params.get("textDocument") : Collections.<String, Object>emptyMap();
            String uri = String.valueOf(td.getOrDefault("uri", ""));
            documents.remove(uri);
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

    private void publishDiagnostics(String uri, String text) {
        List<Map<String, Object>> diags = new ArrayList<>();
        try {
            FileCompiler.compileSource(text, uriToPath(uri), "LspCheck");
        } catch (CompileError ce) {
            int ln = Math.max(0, ce.line - 1);
            int col = Math.max(0, ce.col - 1);
            diags.add(Java8.linkedMap(
                "range", Java8.linkedMap(
                    "start", Java8.linkedMap("line", ln, "character", col),
                    "end", Java8.linkedMap("line", ln, "character", col + 1)
                ),
                "severity", 1,
                "source", "lyn-java",
                "message", ce.rawMessage
            ));
        } catch (Exception ex) {
            diags.add(Java8.linkedMap(
                "range", Java8.linkedMap(
                    "start", Java8.linkedMap("line", 0, "character", 0),
                    "end", Java8.linkedMap("line", 0, "character", 1)
                ),
                "severity", 1,
                "source", "lyn-java",
                "message", String.valueOf(ex.getMessage())
            ));
        }
        emitNotification("textDocument/publishDiagnostics", Java8.linkedMap("uri", uri, "diagnostics", diags));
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
            if (uri != null && uri.startsWith("file://")) return new File(URI.create(uri)).getPath();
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

    private static void writeMessage(OutputStream out, Map<String, Object> msg) throws IOException {
        byte[] bytes = LynJson.stringify(msg).getBytes(StandardCharsets.UTF_8);
        String header = "Content-Length: " + bytes.length + "\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }
}
