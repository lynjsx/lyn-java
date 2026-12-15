package dev.lyn.http;

import dev.lyn.*;
import dev.lyn.LynErrors.*;
import dev.lyn.LynProject.*;
import dev.lyn.auth.LynAuth;
import dev.lyn.compiler.Analyzer.Param;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.*;
import dev.lyn.util.Java8;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.*;

/** Full-stack Lyn Java HTTP Application handling pages, RPCs, live() SSE/ETag, Studio, uploads, and middleware (Java 8+). */
public final class LynApp {
    @FunctionalInterface
    public interface Middleware {
        LynResponse apply(LynRequest req, Function<LynRequest, LynResponse> next);
    }

    private static final Map<String, String> MIME = Java8.stringMap(
        "html", "text/html; charset=utf-8",
        "css", "text/css; charset=utf-8",
        "js", "application/javascript; charset=utf-8",
        "json", "application/json; charset=utf-8",
        "svg", "image/svg+xml",
        "png", "image/png",
        "jpg", "image/jpeg",
        "jpeg", "image/jpeg",
        "gif", "image/gif",
        "webp", "image/webp",
        "ico", "image/x-icon",
        "txt", "text/plain; charset=utf-8",
        "xml", "application/xml; charset=utf-8",
        "woff2", "font/woff2"
    );

    private static final Pattern ASSET_RE = Pattern.compile("\\A/_lyn/assets/([A-Za-z0-9_-]+)\\.js\\z");

    private final LynConfig config;
    private final LynProject project;
    private final LynStudio.RequestProfiler profiler = new LynStudio.RequestProfiler();
    private final LynStudio studio;
    private final List<Middleware> middlewares = new ArrayList<>();

    public LynApp(LynConfig config) {
        this(config, new LynProject(config).load());
    }

    public LynApp(LynConfig config, LynProject project) {
        this.config = config;
        this.project = project;
        this.studio = new LynStudio(project, profiler);
    }

    public static LynApp fromDir(Path dir) {
        return new LynApp(LynConfig.load(dir));
    }

    public LynConfig config() { return config; }
    public LynProject project() { return project; }
    public LynStudio studio() { return studio; }

    public LynApp use(Middleware mw) {
        middlewares.add(mw);
        return this;
    }

    public static Middleware sessionMiddleware(String cookieName) {
        String cn = cookieName == null ? "lyn_session" : cookieName;
        Pattern pat = Pattern.compile("(?:^|;\\s*)" + Pattern.quote(cn) + "=([^;]+)");
        return (req, next) -> {
            String hdr = req.header("cookie");
            if (hdr != null) {
                Matcher m = pat.matcher(hdr);
                if (m.find()) {
                    Map<String, Object> data = LynAuth.decodeSession(m.group(1));
                    if (data != null) req.user = data;
                }
            }
            return next.apply(req);
        };
    }

    public LynResponse handle(LynRequest req) {
        long t0 = System.nanoTime();
        if (config.dev) project.reloadIfChanged();

        Function<LynRequest, LynResponse> chain = this::dispatch;
        for (int i = middlewares.size() - 1; i >= 0; i--) {
            final Middleware mw = middlewares.get(i);
            final Function<LynRequest, LynResponse> nextFn = chain;
            chain = r -> mw.apply(r, nextFn);
        }

        LynResponse res;
        try {
            res = chain.apply(req);
        } catch (Throwable err) {
            res = handleError(err, req);
        }

        double ms = (System.nanoTime() - t0) / 1_000_000.0;
        if (!req.path.startsWith("/_lyn/studio") && !req.path.startsWith("/_lyn/assets") && !req.path.equals("/_lyn/hmr")) {
            profiler.record(req.method, req.path, res.status, ms);
        }
        return res;
    }

    private LynResponse dispatch(LynRequest req) {
        String path = req.path;
        String method = req.method;

        if (path.equals("/_lyn/health")) {
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("ok", true);
            h.put("framework", "lyn-java");
            h.put("version", LynConfig.VERSION);
            h.put("java", System.getProperty("java.version"));
            h.put("hash", project.versionHash());
            return LynResponse.json(h);
        }

        if (config.studio && (path.equals("/_lyn/studio") || path.startsWith("/_lyn/studio/"))) {
            return studio.handle(req);
        }

        Matcher am = ASSET_RE.matcher(path);
        if (method.equals("GET") && am.matches()) {
            String js = BrowserRuntime.assetJs(am.group(1));
            if (js == null || js.isEmpty()) return LynResponse.text("Not found", 404);
            return new LynResponse(200, Java8.mapOf(
                "Content-Type", "application/javascript; charset=utf-8",
                "Cache-Control", config.dev ? "no-cache" : "public, max-age=31536000, immutable"
            ), js.getBytes(StandardCharsets.UTF_8));
        }

        if (path.equals("/_lyn/hmr")) {
            return LynResponse.json(Java8.mapOf("version", project.versionHash()), 200, Java8.mapOf("Cache-Control", "no-store"));
        }

        if (path.equals(config.rpcPath)) {
            if (!method.equals("POST")) return LynResponse.json(Java8.linkedMap("ok", false, "error", "Method not allowed"), 405);
            return handleRpc(req);
        }

        if (path.equals(config.livePath)) {
            return handleLive(req);
        }

        Match<EndpointRoute> epMatch = project.matchEndpoint(method, path);
        if (epMatch != null) {
            req.routeParams = epMatch.params();
            return handleEndpoint(epMatch.route(), epMatch.params(), req);
        }

        if (method.equals("GET") || method.equals("HEAD")) {
            LynResponse staticRes = serveStatic(path);
            if (staticRes != null) return staticRes;
        }

        if (method.equals("GET") || method.equals("HEAD")) {
            Match<PageRoute> pm = project.matchPage(path);
            if (pm != null) {
                RenderResult out = project.renderPage(pm.route(), pm.params(), path, req.query(), req.user);
                if (out.redirectUrl() != null) {
                    return LynResponse.redirect(out.redirectUrl(), out.redirectStatus());
                }
                return LynResponse.html(out.html(), out.status(), out.headers());
            }
        }

        if (project.notFoundRoute() != null) {
            RenderResult out = project.renderPage(project.notFoundRoute(), Java8.mapOf("path", path), path, req.query(), req.user);
            return LynResponse.html(out.html(), 404, out.headers());
        }
        return LynResponse.html("<h1>404 Not Found</h1><p>No route matches <code>" + LynProject.escHtml(path) + "</code></p>", 404, Collections.<String, String>emptyMap());
    }

    @SuppressWarnings("unchecked")
    private LynResponse handleRpc(LynRequest req) {
        Map<String, Object> payload = req.jsonMap();
        if (payload.isEmpty() || (!payload.containsKey("fn") && !(payload.get("batch") instanceof List<?>))) {
            return LynResponse.json(Java8.linkedMap("ok", false, "error", "Invalid JSON body"), 400);
        }

        ComponentContext ctx = new ComponentContext(new ContextStore(), project.liveHub(), req.user);

        if (payload.get("batch") instanceof List<?>) {
            List<?> batch = (List<?>) payload.get("batch");
            List<Map<String, Object>> results = new ArrayList<>();
            for (Object item : batch) {
                if (!(item instanceof Map<?, ?>)) continue;
                Map<?, ?> cm = (Map<?, ?>) item;
                String fn = String.valueOf(cm.get("fn"));
                List<Object> args = cm.get("args") instanceof List<?> ? (List<Object>) cm.get("args") : Collections.<Object>emptyList();
                try {
                    Object res = ComponentContext.withContext(ctx, () ->
                        project.serverRegistry().invoke(fn, args, req.user, req.remoteAddr));
                    Map<String, Object> ok = new LinkedHashMap<>();
                    ok.put("ok", true);
                    ok.put("result", res);
                    results.add(ok);
                } catch (Throwable err) {
                    results.add(Java8.linkedMap("ok", false, "error", String.valueOf(err.getMessage())));
                }
            }
            return LynResponse.json(Java8.linkedMap("ok", true, "results", results));
        }

        String fn = String.valueOf(payload.get("fn"));
        List<Object> args = payload.get("args") instanceof List<?> ? (List<Object>) payload.get("args") : Collections.<Object>emptyList();
        Object result = ComponentContext.withContext(ctx, () ->
            project.serverRegistry().invoke(fn, args, req.user, req.remoteAddr));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("result", result);
        return LynResponse.json(out);
    }

    private LynResponse handleLive(LynRequest req) {
        LiveHub hub = project.liveHub();
        String chRaw = req.query("channels");
        if (chRaw == null) chRaw = req.query("channel");
        List<String> channels = new ArrayList<>();
        if (chRaw != null && !Java8.isBlank(chRaw)) {
            for (String ch : chRaw.split(",")) {
                String t = ch.trim();
                if (t.isEmpty()) continue;
                if (!hub.isAllowed(t)) {
                    return LynResponse.json(Java8.linkedMap("ok", false, "error", "Channel '" + t + "' is not allowed"), 403);
                }
                channels.add(t);
            }
        }

        String curStr = req.query("cursor") != null ? req.query("cursor") : req.query("since");
        long cursor = (curStr != null && !Java8.isBlank(curStr)) ? Long.parseLong(curStr.trim()) : 0L;

        String accept = req.header("accept");
        if ("1".equals(req.query("stream")) || (accept != null && accept.toLowerCase(Locale.ROOT).contains("text/event-stream"))) {
            List<Map<String, Object>> events = hub.since(cursor, channels);
            String data = LynJson.stringify(Java8.linkedMap("cursor", hub.cursor(), "events", events));
            String sse = "event: batch\ndata: " + data + "\n\n";
            return new LynResponse(200, Java8.mapOf(
                "Content-Type", "text/event-stream; charset=utf-8",
                "Cache-Control", "no-cache"
            ), sse.getBytes(StandardCharsets.UTF_8));
        }

        String etag = hub.etagFor(channels);
        String inm = req.header("if-none-match");
        if (etag.equals(inm) && cursor >= hub.cursor()) {
            return new LynResponse(304, Java8.mapOf("ETag", etag, "Cache-Control", "no-cache"), new byte[0]);
        }

        List<Map<String, Object>> events = hub.since(cursor, channels);
        return LynResponse.json(
            Java8.linkedMap("cursor", hub.cursor(), "events", events),
            200,
            Java8.mapOf("ETag", etag, "Cache-Control", "no-cache")
        );
    }

    private LynResponse handleEndpoint(EndpointRoute ep, Map<String, String> params, LynRequest req) {
        if (ep.auth() != null && req.user == null) {
            return LynResponse.json(Java8.linkedMap("ok", false, "error", "Authentication required"), 401);
        }
        ComponentContext ctx = new ComponentContext(new ContextStore(), project.liveHub(), req.user);
        Object res = ComponentContext.withContext(ctx, () -> {
            Class<?>[] pTypes = ep.method().getParameterTypes();
            List<Param> fp = ep.fnParams();
            Object[] callArgs = new Object[pTypes.length];
            for (int i = 0; i < pTypes.length; i++) {
                String pname = i < fp.size() ? fp.get(i).name() : ("arg" + i);
                if (pTypes[i] == LynRequest.class || pname.equals("req") || pname.equals("request")) {
                    callArgs[i] = req;
                } else if (params.containsKey(pname)) {
                    callArgs[i] = ServerRegistry.coerce(params.get(pname), pTypes[i]);
                } else {
                    callArgs[i] = ServerRegistry.coerce(req.param(pname), pTypes[i]);
                }
            }
            try {
                return ep.method().invoke(ep.instance(), callArgs);
            } catch (InvocationTargetException ite) {
                if (ite.getCause() instanceof RuntimeException) throw (RuntimeException) ite.getCause();
                throw new RuntimeException(ite.getCause());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        if (res instanceof LynResponse) return (LynResponse) res;
        return LynResponse.json(res);
    }

    private LynResponse serveStatic(String path) {
        if (!Files.isDirectory(config.publicDir) || path.contains("..")) return null;
        String rel = path.replaceAll("^/+", "");
        if (rel.isEmpty()) return null;
        Path full = config.publicDir.resolve(rel).normalize();
        if (!full.startsWith(config.publicDir) || !Files.isRegularFile(full)) return null;
        try {
            byte[] bytes = Files.readAllBytes(full);
            String fn = full.getFileName().toString();
            int dot = fn.lastIndexOf('.');
            String ext = dot > 0 ? fn.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
            String ct = MIME.getOrDefault(ext, "application/octet-stream");
            return new LynResponse(200, Java8.mapOf(
                "Content-Type", ct,
                "Cache-Control", config.dev ? "no-cache" : "public, max-age=3600"
            ), bytes);
        } catch (IOException e) {
            return null;
        }
    }

    private LynResponse handleError(Throwable err, LynRequest req) {
        if (err instanceof ValidationError) {
            ValidationError ve = (ValidationError) err;
            return LynResponse.json(Java8.linkedMap("ok", false, "error", ve.getMessage(), "errors", ve.errors), 422);
        }
        if (err instanceof HttpError) {
            HttpError he = (HttpError) err;
            return LynResponse.json(Java8.linkedMap("ok", false, "error", he.getMessage()), he.status);
        }
        String msg = err.getMessage() != null ? err.getMessage() : err.toString();
        String accept = req.header("accept");
        boolean isApi = req.path.startsWith("/_lyn/") || (accept != null && accept.toLowerCase(Locale.ROOT).contains("json"));
        if (isApi) {
            return LynResponse.json(Java8.linkedMap("ok", false, "error", config.dev ? msg : "Internal server error"), 500);
        }
        String safe = LynProject.escHtml(config.dev ? msg : "Internal server error");
        return LynResponse.html(
            "<!doctype html><html><body style=\"font-family:system-ui;padding:32px;background:#1e1e1e;color:#f4f4f4\">"
            + "<h1>500 Error</h1><pre style=\"background:#111;padding:16px;border-radius:6px;overflow:auto\">" + safe + "</pre></body></html>",
            500, Collections.<String, String>emptyMap()
        );
    }
}
