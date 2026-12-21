package dev.lyn;

import dev.lyn.LynProject.*;
import dev.lyn.compiler.Analyzer;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.compiler.JsEmitter.CompMeta;
import dev.lyn.env.LynEnv;
import dev.lyn.http.*;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.LiveHub;
import dev.lyn.runtime.ServerRegistry;
import dev.lyn.util.Java8;

import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Built-in Developer Management UI at `/_lyn/studio` matching the unified Lyn Studio layout
 * across Lyn PHP, Lyn Ruby, Lyn Go, Lyn Perl, and Lyn Java (Java 8+).
 */
public final class LynStudio {
    private static final Pattern SECRET_RE = Pattern.compile(
        "(?:SECRET|TOKEN|PASS|PWD|KEY|CREDENTIAL|AUTH|PRIVATE|DSN|DATABASE_URL|SALT|SIGN|COOKIE|SESSION|CERT)", Pattern.CASE_INSENSITIVE);
    /** scheme://user:password@host: credentials embedded in any URL-shaped value. */
    private static final Pattern URL_CREDENTIALS = Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)[^/\\s@]*@");

    private final LynProject project;
    private final RequestProfiler profiler;

    public LynStudio(LynProject project, RequestProfiler profiler) {
        this.project = project;
        this.profiler = profiler;
    }

    public LynResponse handle(LynRequest req) {
        String base = "/_lyn/studio";
        String sub = req.path.startsWith(base) ? req.path.substring(base.length()) : "/";
        if (sub.isEmpty()) sub = "/";
        String m = req.method;

        if ("GET".equals(m) && "/".equals(sub)) {
            return LynResponse.html(renderHtml(base), 200, Java8.mapOf("Cache-Control", "no-store"));
        }
        if ("GET".equals(m) && "/api/overview".equals(sub)) return LynResponse.json(overviewPayload());
        if ("/api/env/reveal".equals(sub)) {
            // A secret's full value: a POST from Studio's own page only (LynApp checks X-Lyn-Studio and the site)
            if (!"POST".equals(m)) return LynResponse.json(Java8.linkedMap("ok", false, "error", "POST required"), 405);
            return envReveal(req);
        }
        if ("GET".equals(m) && "/api/routes".equals(sub)) return LynResponse.json(routesPayload());
        if ("GET".equals(m) && "/api/graph".equals(sub)) return graphPayload();
        if ("GET".equals(m) && "/api/live".equals(sub)) return LynResponse.json(project.liveHub().stats());
        if ("POST".equals(m) && "/api/live/notify".equals(sub)) {
            Map<String, Object> body = req.jsonMap();
            String ch = body.get("channel") == null ? "" : String.valueOf(body.get("channel")).trim();
            if (ch.isEmpty()) return LynResponse.json(Java8.linkedMap("ok", false, "error", "Channel required"), 400);
            LiveHub.Event ev = project.liveHub().notify(ch, body.get("payload"));
            return LynResponse.json(Java8.linkedMap("ok", true, "event", Java8.linkedMap("id", ev.id(), "channel", ev.channel(), "ts", ev.ts())));
        }
        if ("GET".equals(m) && "/api/queue".equals(sub)) return LynResponse.json(LynQueue.stats());
        if ("GET".equals(m) && "/api/diagnostics".equals(sub)) return LynResponse.json(diagnosticsPayload());
        if ("GET".equals(m) && "/api/profiler".equals(sub)) return LynResponse.json(Java8.linkedMap("entries", profiler.entries()));
        if ("POST".equals(m) && "/api/profiler/clear".equals(sub)) {
            profiler.clear();
            return LynResponse.json(Java8.linkedMap("ok", true));
        }
        return LynResponse.json(Java8.linkedMap("ok", false, "error", "Studio endpoint not found"), 404);
    }

    /** The variables Studio lists: Lyn's, Spring's, Java's and a few common server settings. */
    private static boolean listedEnvKey(String k) {
        return k.startsWith("LYN_") || k.startsWith("SPRING_") || k.startsWith("JAVA") || k.equals("PORT") || k.equals("HOST") || k.equals("APP_ENV");
    }

    /**
     * The listed variables for Studio's .env view, sorted by key: {@code key}, the {@code value} shown, {@code masked}
     * (the value shown is not the full value) and {@code fromEnvFile} (the full value can be fetched from
     * {@code env/reveal}). A secret's value has its middle hidden ({@link #maskMiddle}); a URL password in another
     * value is hidden as in {@link #redactValue}. The full value of a masked variable is never in the result.
     */
    private List<Map<String, Object>> partlyMaskedEnv() {
        Map<String, String> all = new TreeMap<>(System.getenv());
        all.putAll(LynEnv.allLoaded());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, String> e : all.entrySet()) {
            String k = e.getKey();
            if (!listedEnvKey(k)) continue;
            String v = e.getValue() == null ? "" : e.getValue();
            boolean secret = SECRET_RE.matcher(k).find();
            String shown = secret ? (v.isEmpty() ? "•••••••• (redacted)" : maskMiddle(v)) : redactValue(v);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", k);
            m.put("value", shown);
            m.put("masked", secret || !shown.equals(v));
            m.put("fromEnvFile", LynEnv.loadedFromFile(k) != null);
            out.add(m);
        }
        return out;
    }

    /**
     * Hides the middle of a value and keeps a few characters at each end, so two values can be told apart: under 8
     * characters it is hidden whole, 8 to 15 keep 2 at each end, 16 or more keep 4. It counts characters (code
     * points), so a character outside the BMP is never cut in half.
     */
    public static String maskMiddle(String value) {
        String v = value == null ? "" : value;
        int n = v.codePointCount(0, v.length());
        if (n < 8) return "••••••••";
        int keep = n >= 16 ? 4 : 2;
        int headEnd = v.offsetByCodePoints(0, keep);
        int tailStart = v.offsetByCodePoints(v.length(), -keep);
        return v.substring(0, headEnd) + "••••••••" + v.substring(tailStart);
    }

    /** {@code env/reveal}: the full value of a listed variable loaded from a .env file; 404 for any other key. */
    private LynResponse envReveal(LynRequest req) {
        Object k = req.jsonMap().get("key");
        String key = k instanceof String ? (String) k : "";
        String value = key.isEmpty() || !listedEnvKey(key) ? null : LynEnv.loadedFromFile(key);
        if (value == null) return LynResponse.json(Java8.linkedMap("ok", false, "error", "Unknown .env variable"), 404);
        return LynResponse.json(Java8.linkedMap("key", key, "value", value));
    }

    /** Masks URL credentials in a value whose name looked harmless (SPRING_DATASOURCE_URL=postgres://u:p@db/x). */
    static String redactValue(String v) {
        if (v == null) return null;
        return URL_CREDENTIALS.matcher(v).replaceAll("$1••••••••@");
    }

    private String relPath(String file) {
        String root = project.config().root.toString().replaceAll("/+$", "") + "/";
        return file.startsWith(root) ? file.substring(root.length()) : file;
    }

    private Map<String, Object> overviewPayload() {
        Collection<CompEntry> comps = project.components().values();
        long interactive = comps.stream().filter(c -> c.meta() != null && c.meta().interactive()).count();
        Map<String, Object> hub = project.liveHub().stats();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("framework", "lyn-java");
        out.put("version", LynConfig.VERSION);
        out.put("javaVersion", System.getProperty("java.version"));
        out.put("root", project.config().root.toString());
        out.put("navigation", project.config().navigation);
        out.put("hotReload", project.config().dev);
        out.put("rpcPath", project.config().rpcPath);
        out.put("livePath", project.config().livePath);
        out.put("filesCount", project.compiledFiles().size());
        out.put("componentsCount", comps.size());
        out.put("interactiveComponentsCount", interactive);
        out.put("staticComponentsCount", comps.size() - interactive);
        out.put("pagesCount", project.pageRoutes().size());
        out.put("endpointsCount", project.endpoints().size());
        out.put("serverFunctionsCount", project.serverRegistry().browserCalled().size());
        out.put("liveChannelsCount", ((List<?>) hub.get("channels")).size());
        out.put("liveCursor", hub.get("cursor"));
        out.put("env", partlyMaskedEnv());
        return out;
    }

    private Map<String, Object> routesPayload() {
        List<Map<String, Object>> pages = new ArrayList<>();
        for (PageRoute r : project.pageRoutes()) {
            CompEntry ce = project.components().get(r.comp());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("pattern", r.pattern());
            m.put("component", r.comp());
            m.put("interactive", ce != null && ce.meta() != null && ce.meta().interactive());
            m.put("file", relPath(r.file()));
            m.put("line", ce != null ? ce.line() : 1);
            pages.add(m);
        }
        List<Map<String, Object>> eps = new ArrayList<>();
        for (EndpointRoute ep : project.endpoints()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("methods", ep.methods());
            m.put("pattern", ep.pattern());
            m.put("fn", ep.name());
            m.put("auth", ep.auth() != null ? (ep.auth().ability() != null ? ep.auth().ability() : "authenticated") : null);
            m.put("file", relPath(ep.file()));
            m.put("line", ep.line());
            eps.add(m);
        }
        List<Map<String, Object>> rpcs = new ArrayList<>();
        for (ServerRegistry.Entry fn : project.serverRegistry().browserCalled()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", fn.name());
            m.put("file", relPath(fn.file()));
            m.put("line", fn.line());
            List<Map<String, Object>> pList = new ArrayList<>();
            for (Analyzer.Param p : fn.params()) pList.add(Java8.linkedMap("name", p.name(), "type", p.type()));
            m.put("params", pList);
            m.put("auth", fn.auth() != null ? (fn.auth().ability() != null ? fn.auth().ability() : "authenticated") : null);
            m.put("rateLimit", fn.rateLimit() != null ? (fn.rateLimit().max() + "/" + fn.rateLimit().perSeconds() + "s") : null);
            rpcs.add(m);
        }
        return Java8.linkedMap("pages", pages, "endpoints", eps, "rpcs", rpcs);
    }

    /** Components, props, what renders what, and the contexts each component reads or writes. */
    private LynResponse graphPayload() {
        try {
            return LynResponse.json(project.graph());
        } catch (RuntimeException e) {
            return LynResponse.json(Java8.linkedMap("error", "The component graph could not be built: " + e.getMessage()), 500);
        }
    }

    /** The component graph view: one file, studio-graph.js, shared by every Lyn port. */
    static String graphScript() {
        try (java.io.InputStream in = LynStudio.class.getResourceAsStream("studio-graph.js")) {
            if (in == null) return "";
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private Map<String, Object> diagnosticsPayload() {
        List<Map<String, Object>> files = new ArrayList<>();
        for (Map.Entry<Path, CompiledFile> e : project.compiledFiles().entrySet()) {
            CompiledFile cf = e.getValue();
            int jsBytes = 0;
            Set<String> mods = new TreeSet<>(), jvs = new TreeSet<>();
            for (CompMeta cm : cf.meta().values()) {
                jsBytes += cm.jsBytes();
                mods.addAll(cm.modules());
                jvs.addAll(cm.jvHelpers());
            }
            List<Map<String, Object>> cList = new ArrayList<>();
            for (Analyzer.CompDef c : cf.analysis().components()) {
                cList.add(Java8.linkedMap("name", c.name, "interactive", c.isInteractive, "line", c.line));
            }
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("file", relPath(e.getKey().toString()));
            f.put("jsBytes", jsBytes);
            f.put("modules", new ArrayList<>(mods));
            f.put("jvHelpers", new ArrayList<>(jvs));
            f.put("components", cList);
            files.add(f);
        }
        return Java8.linkedMap("ok", true, "errors", Collections.emptyList(), "files", files);
    }

    private String renderHtml(String base) {
        String javaVer = System.getProperty("java.version");
        String html = String.join("\n",
            "<!doctype html>",
            "<html lang=\"en\">",
            "<head>",
            "<meta charset=\"utf-8\">",
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">",
            "<title>Lyn Studio — Developer Management UI</title>",
            "<script>(()=>{try{const t=localStorage.getItem('lyn_studio_theme')||(matchMedia('(prefers-color-scheme:light)').matches?'light':'dark');document.documentElement.dataset.theme=t;}catch{}})();</script>",
            "<style>",
            "  :root{--bg:#262626;--panel:#303030;--panel2:#3a3a3a;--code-bg:#1c1c1c;--border:#444444;--border-hover:#5c6385;--th-bg:rgba(255,255,255,.04);--text:#e6e6e6;--muted:#a6a6a6;--group:#8c8c8c;--accent:#8892bf;--accent2:#4f5b93;--accent-text:#c8cff0;--accent-soft:rgba(136,146,191,.2);--accent-border:rgba(136,146,191,.45);--btn-text:#ffffff;--link:#99a7e0;--ok:#34d399;--ok-text:#6ee7b7;--warn:#f59e0b;--warn-text:#fcd34d;--err:#f43f5e;--err-text:#fda4af;--info-text:#93c5fd;--teal-text:#c8cff0;--h1-border:#4f5b93;--tb-bg:#4f5b93;--tb-border:#353d66;--tb-active:#353d66;--tb-text:#eef0fa;--tb-pill-bg:rgba(0,0,0,.22);--tb-pill-border:rgba(255,255,255,.22);--side-bg:#222222;--side-border:#383838;--side-text:#cccccc;--side-muted:#8f8f8f;--side-hover:#2e2e2e;--side-active:#3d4775;--side-active-text:#ffffff;--topbar-h:52px;color-scheme:dark}",
            "  :root[data-theme=\"light\"]{--bg:#f2f2f2;--panel:#ffffff;--panel2:#e6e8f2;--code-bg:#f7f7f7;--border:#cccccc;--border-hover:#8892bf;--th-bg:#eceef6;--text:#333333;--muted:#666666;--group:#999999;--accent:#4f5b93;--accent2:#8892bf;--accent-text:#364070;--accent-soft:rgba(79,91,147,.12);--accent-border:rgba(79,91,147,.35);--btn-text:#ffffff;--link:#336699;--ok:#059669;--ok-text:#047857;--warn:#d97706;--warn-text:#b45309;--err:#cc2244;--err-text:#b91c1c;--info-text:#336699;--teal-text:#4f5b93;--h1-border:#c4c9df;--tb-bg:#8892bf;--tb-border:#4f5b93;--tb-active:#4f5b93;--tb-text:#ffffff;--tb-pill-bg:rgba(53,61,102,.32);--tb-pill-border:rgba(255,255,255,.28);--side-bg:#333333;--side-border:#444444;--side-text:#d4d4d4;--side-muted:#999999;--side-hover:#404040;--side-active:#4f5b93;--side-active-text:#ffffff;color-scheme:light}",
            "  *{box-sizing:border-box}",
            "  body{margin:0;background:var(--bg);color:var(--text);font:14px/1.55 \"Fira Sans\",ui-sans-serif,system-ui,-apple-system,sans-serif;min-height:100vh;display:flex;flex-direction:column;overflow-x:hidden}",
            "  .topbar{position:sticky;top:0;z-index:30;height:var(--topbar-h);background:var(--tb-bg);border-bottom:4px solid var(--tb-border);display:flex;align-items:stretch;justify-content:space-between;gap:8px;padding:0 14px;color:var(--tb-text);box-shadow:0 2px 6px rgba(0,0,0,.18)}",
            "  .tb-left,.tb-center,.tb-right{display:flex;align-items:center;gap:6px;min-width:0}",
            "  .tb-center{align-items:stretch;gap:0;overflow-x:auto;scrollbar-width:none}",
            "  .tb-right{flex-shrink:0}",
            "  .tb-brand{display:flex;align-items:center;gap:7px;font-weight:700;font-size:15px;white-space:nowrap;padding-right:6px;color:#ffffff}",
            "  .php-mark{display:inline-flex;align-items:center;justify-content:center;padding:2px 12px 4px;border-radius:999px;background:#4f5b93;border:2px solid rgba(255,255,255,.8);color:#ffffff;font:italic 800 20px/1.05 ui-sans-serif,system-ui,sans-serif}",
            "  .icon-btn{background:var(--tb-pill-bg);border:1px solid var(--tb-pill-border);color:#ffffff;width:28px;height:28px;padding:0;border-radius:3px;cursor:pointer;display:inline-flex;align-items:center;justify-content:center;font-size:13px;flex-shrink:0}",
            "  .top-nav{background:none;border:none;color:var(--tb-text);padding:0 11px;cursor:pointer;font:500 13px/1 inherit;white-space:nowrap;display:inline-flex;align-items:center;opacity:.92}",
            "  .top-nav:hover{background:rgba(0,0,0,.14);opacity:1;color:#fff}",
            "  .top-nav.active{background:var(--tb-active);color:#fff;opacity:1}",
            "  .pill{display:inline-flex;align-items:center;gap:5px;padding:4px 9px;border-radius:3px;font-size:12px;line-height:1;background:var(--panel2);border:1px solid var(--border);color:var(--text);white-space:nowrap;cursor:pointer;text-decoration:none}",
            "  .topbar .pill{height:28px;padding:0 9px;background:var(--tb-pill-bg);border-color:var(--tb-pill-border);color:#fff}",
            "  .shell{display:flex;flex:1;min-height:calc(100vh - var(--topbar-h));min-width:0}",
            "  aside.sidebar{width:228px;background:var(--side-bg);color:var(--side-text);border-right:1px solid var(--side-border);padding:14px 10px;display:flex;flex-direction:column;gap:3px;flex-shrink:0;position:sticky;top:var(--topbar-h);height:calc(100vh - var(--topbar-h));overflow-y:auto;transition:width .15s ease,padding .15s ease}",
            "  body.sidebar-collapsed aside.sidebar{width:0;padding:0;border-right:none;overflow:hidden}",
            "  .side-group{font-size:11px;font-weight:700;letter-spacing:.06em;text-transform:uppercase;color:var(--side-muted);padding:12px 10px 4px;border-bottom:1px dotted rgba(255,255,255,.12);margin-bottom:4px}",
            "  .side-group:first-child{padding-top:2px}",
            "  .nav{background:none;border:none;color:var(--side-text);text-align:left;padding:7px 10px;border-radius:3px;cursor:pointer;font:500 13px/1.3 inherit;display:flex;justify-content:space-between;align-items:center;gap:8px;width:100%}",
            "  .nav:hover{background:var(--side-hover);color:#fff}",
            "  .nav.active{background:var(--side-active);color:var(--side-active-text)}",
            "  .nav-count{font:600 11px/1 ui-monospace,monospace;padding:2px 6px;border-radius:3px;background:rgba(255,255,255,.1)}",
            "  main{flex:1;padding:20px 24px;overflow-x:hidden;min-width:0}",
            "  h1{margin:0 0 18px;padding-bottom:8px;border-bottom:1px solid var(--h1-border);font-size:20px;font-weight:600;display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}",
            "  .grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(175px,1fr));gap:14px;margin-bottom:20px}",
            "  .stat{background:var(--panel);border:1px solid var(--border);border-top:3px solid var(--accent);border-radius:3px;padding:14px 16px}",
            "  .stat .label{font-size:11px;color:var(--muted);text-transform:uppercase;letter-spacing:.05em}",
            "  .stat .val{font-size:24px;font-weight:700;margin-top:4px}",
            "  .card{background:var(--panel);border:1px solid var(--border);border-radius:3px;margin-bottom:18px;overflow-x:auto}",
            "  .card-head{display:flex;justify-content:space-between;align-items:center;padding:10px 16px;border-bottom:1px solid var(--border);background:var(--th-bg);font-weight:600;font-size:12px;color:var(--muted);text-transform:uppercase;letter-spacing:.05em}",
            "  table{width:100%;border-collapse:collapse;font-size:13px}",
            "  th,td{padding:9px 14px;border-bottom:1px solid var(--border);text-align:left;vertical-align:top}",
            "  th{color:var(--muted);font-weight:600;font-size:12px;background:var(--th-bg)}",
            "  tr:last-child td{border-bottom:none}",
            "  code,pre{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:12px}",
            "  pre{margin:0;padding:14px;background:var(--code-bg);overflow:auto;max-height:340px;border-radius:3px;border:1px solid var(--border)}",
            "  .badge{display:inline-block;padding:2px 7px;border-radius:3px;font-size:11px;font-weight:600;font-family:ui-monospace,monospace}",
            "  .b-get{background:rgba(16,185,129,.15);color:var(--ok-text)}.b-post{background:rgba(59,130,246,.16);color:var(--info-text)}",
            "  .b-err{background:rgba(244,63,94,.18);color:var(--err-text)}.b-warn{background:rgba(245,158,11,.18);color:var(--warn-text)}",
            "  .b-attr{background:var(--accent-soft);color:var(--teal-text);margin-right:4px}",
            "  .btn{background:var(--accent);color:#fff;border:none;padding:7px 13px;border-radius:3px;font:600 12px/1 inherit;cursor:pointer}",
            "  .btn.sec{background:var(--panel2);border:1px solid var(--border);color:var(--text)}",
            "  .btn.sm{padding:4px 9px;font-size:11px}",
            "  .env-val{word-break:break-all} .env-actions{white-space:nowrap;text-align:right;width:1%}",
            "  .row{display:flex;gap:10px;align-items:center;flex-wrap:wrap}",
            "  input,textarea,select{background:var(--code-bg);border:1px solid var(--border);color:var(--text);border-radius:3px;padding:7px 10px;font:13px ui-monospace,monospace}",
            "  textarea{width:100%;min-height:84px;resize:vertical}",
            "  .pad{padding:16px}.muted{color:var(--muted)}a{color:var(--link);text-decoration:none}",
            "</style>",
            "</head>",
            "<body>",
            "<header class=\"topbar\">",
            "  <div class=\"tb-left\">",
            "    <button class=\"icon-btn\" id=\"toggle-sidebar\" title=\"Toggle sidebar\" aria-label=\"Toggle sidebar\">&#9776;</button>",
            "    <div class=\"tb-brand\"><span class=\"php-mark\">lyn</span> Studio</div>",
            "  </div>",
            "  <nav class=\"tb-center\">",
            "    <button class=\"top-nav active\" data-tab=\"overview\">Overview</button>",
            "    <button class=\"top-nav\" data-tab=\"routes\">Routes &amp; RPC</button>",
            "    <button class=\"top-nav\" data-tab=\"graph\">Components</button>",
            "    <button class=\"top-nav\" data-tab=\"live\">Live Hub</button>",
            "    <button class=\"top-nav\" data-tab=\"queue\">Jobs &amp; Queue</button>",
            "    <button class=\"top-nav\" data-tab=\"profiler\">Profiler</button>",
            "    <button class=\"top-nav\" data-tab=\"diagnostics\">Diagnostics</button>",
            "  </nav>",
            "  <div class=\"tb-right\">",
            "    <button class=\"pill\" id=\"tb-java\" onclick=\"switchTab('overview','summary')\">Java __JAVA_VER__</button>",
            "    <button class=\"pill\" id=\"tb-live\" onclick=\"switchTab('live','channels')\">Live: &mdash;</button>",
            "    <button class=\"icon-btn\" id=\"toggle-theme\" title=\"Switch theme\">&#9728;</button>",
            "    <button class=\"icon-btn\" onclick=\"loadTab(activeTab, activeSub)\" title=\"Refresh\">&#8635;</button>",
            "    <a class=\"pill\" href=\"/_lyn/admin\" title=\"Application Admin Console\">Admin &#8599;</a>",
            "    <a class=\"pill\" href=\"/\">App &#8599;</a>",
            "  </div>",
            "</header>",
            "<div class=\"shell\">",
            "  <aside class=\"sidebar\" id=\"sidebar\"></aside>",
            "  <main id=\"studio-main\"></main>",
            "</div>",
            "<script>",
            "const API = __BASE_JSON__ + '/api/';",
            "const RPC_URL = __RPC_JSON__;",
            "const esc = s => String(s ?? '').replace(/[&<>\"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','\"':'&quot;',\"'\":'&#39;'}[c]));",
            "async function api(path, opts = {}) {",
            "  const res = await fetch(API + path, { ...opts, headers: { 'X-Lyn-Studio':'1', ...(opts.body?{'Content-Type':'application/json'}:{}), ...(opts.headers||{}) } });",
            "  return res.json();",
            "}",
            "let activeTab = 'overview', activeSub = null;",
            "function switchTab(tab, sub = null) {",
            "  activeTab = tab; activeSub = sub;",
            "  document.querySelectorAll('.top-nav').forEach(b => b.classList.toggle('active', b.dataset.tab === tab));",
            "  loadTab(tab, sub);",
            "}",
            "window.switchTab = switchTab;",
            "document.querySelectorAll('.top-nav').forEach(b => b.onclick = () => switchTab(b.dataset.tab, null));",
            "document.getElementById('toggle-sidebar').onclick = () => document.body.classList.toggle('sidebar-collapsed');",
            "function syncTheme() {",
            "  const l = document.documentElement.dataset.theme === 'light';",
            "  document.getElementById('toggle-theme').textContent = l ? '\\u263E' : '\\u2600';",
            "}",
            "document.getElementById('toggle-theme').onclick = () => {",
            "  const next = document.documentElement.dataset.theme === 'light' ? 'dark' : 'light';",
            "  document.documentElement.dataset.theme = next;",
            "  try { localStorage.setItem('lyn_studio_theme', next); } catch {}",
            "  syncTheme();",
            "};",
            "syncTheme();",
            "const setSidebar = h => { document.getElementById('sidebar').innerHTML = h; };",
            "const setMain = h => { document.getElementById('studio-main').innerHTML = h; };",
            "async function refreshChrome() {",
            "  try {",
            "    const ov = await api('overview');",
            "    document.getElementById('tb-java').textContent = `Java ${ov.javaVersion} · lyn-java`;",
            "    document.getElementById('tb-live').textContent = `Live: ${ov.liveChannelsCount} ch · #${ov.liveCursor}`;",
            "  } catch {}",
            "}",
            "async function loadTab(tab, sub = null) {",
            "  refreshChrome();",
            "  if (tab === 'overview') return renderOverview(sub || 'summary');",
            "  if (tab === 'routes') return renderRoutes(sub || 'pages');",
            "  if (tab === 'graph') return renderGraph();",
            "  if (tab === 'live') return renderLive(sub || 'channels');",
            "  if (tab === 'queue') return renderQueue(sub || 'all');",
            "  if (tab === 'profiler') return renderProfiler(sub || 'all');",
            "  if (tab === 'diagnostics') return renderDiagnostics(sub || 'check');",
            "}",
            "// .env values: a secret arrives with its middle hidden; its full value is fetched only for Unmask or Copy",
            "let envShown = [];",
            "function envRowsFrom(env) {",
            "  envShown = Array.isArray(env)",
            "    ? env.map(e => ({ key: e.key, value: e.value, masked: !!e.masked, fromFile: !!e.fromEnvFile, full: e.masked ? null : e.value, open: false }))",
            "    : Object.entries(env || {}).map(([key, value]) => ({ key, value, masked: false, fromFile: false, full: value, open: false }));",
            "  return envShown;",
            "}",
            "async function envFull(e) {",
            "  if (e.full !== null) return e.full;",
            "  const res = await api('env/reveal', { method: 'POST', body: JSON.stringify({ key: e.key }) });",
            "  if (typeof res.value !== 'string') throw new Error(res.error || 'Could not read the value');",
            "  e.full = res.value;",
            "  return e.full;",
            "}",
            "window.toggleEnv = async (i) => {",
            "  const e = envShown[i];",
            "  const val = document.getElementById('env-val-' + i);",
            "  const eye = document.getElementById('env-eye-' + i);",
            "  if (!e || !val || !eye) return;",
            "  try {",
            "    e.open = !e.open;",
            "    val.textContent = e.open ? await envFull(e) : e.value;",
            "    eye.textContent = e.open ? 'Mask' : 'Unmask';",
            "  } catch (err) {",
            "    e.open = false;",
            "    eye.textContent = 'Unmask';",
            "    val.textContent = e.value + ' (' + err.message + ')';",
            "  }",
            "};",
            "function copyText(text) {",
            "  if (navigator.clipboard && window.isSecureContext) return navigator.clipboard.writeText(text);",
            "  const area = document.createElement('textarea');",
            "  area.value = text;",
            "  area.setAttribute('readonly', '');",
            "  area.style.position = 'fixed';",
            "  area.style.opacity = '0';",
            "  document.body.appendChild(area);",
            "  area.select();",
            "  let ok = false;",
            "  try { ok = document.execCommand('copy'); } catch (err) { ok = false; }",
            "  area.remove();",
            "  return ok ? Promise.resolve() : Promise.reject(new Error('Copy is blocked by the browser'));",
            "}",
            "window.copyEnv = async (i) => {",
            "  const e = envShown[i];",
            "  const btn = document.getElementById('env-copy-' + i);",
            "  if (!e || !btn) return;",
            "  try {",
            "    await copyText(await envFull(e));",
            "    btn.textContent = 'Copied';",
            "  } catch (err) {",
            "    btn.textContent = 'Copy failed';",
            "    btn.title = err.message;",
            "  }",
            "  setTimeout(() => { btn.textContent = 'Copy'; }, 1500);",
            "};",
            "function envActions(e, i) {",
            "  // A masked value from the process environment (not a .env file) is never sent to the page",
            "  if (e.masked && !e.fromFile) return '<span class=\"muted\" title=\"Only values from .env files can be shown\">process env</span>';",
            "  return (e.masked ? `<button class=\"btn sec sm\" id=\"env-eye-${i}\" onclick=\"toggleEnv(${i})\">Unmask</button> ` : '')",
            "    + `<button class=\"btn sec sm\" id=\"env-copy-${i}\" onclick=\"copyEnv(${i})\">Copy</button>`;",
            "}",
            "async function renderOverview(sub) {",
            "  activeSub = sub;",
            "  const d = await api('overview');",
            "  const envE = envRowsFrom(d.env);",
            "  setSidebar(`<div class=\"side-group\">Overview</div>",
            "    <button class=\"nav ${sub==='summary'?'active':''}\" onclick=\"renderOverview('summary')\"><span>Health &amp; Summary</span></button>",
            "    <button class=\"nav ${sub==='env'?'active':''}\" onclick=\"renderOverview('env')\"><span>Environment</span><span class=\"nav-count\">${envE.length}</span></button>`);",
            "  if (sub === 'env') {",
            "    setMain(`<h1>Environment Variables (the middle of secrets is hidden) <button class=\"btn sec\" onclick=\"renderOverview('env')\">Refresh</button></h1><div class=\"card\"><table><thead><tr><th>Key</th><th>Value</th><th></th></tr></thead><tbody>${envE.map((e,i)=>`<tr><td><code>${esc(e.key)}</code></td><td><code id=\"env-val-${i}\" class=\"env-val\">${esc(e.value)}</code></td><td class=\"env-actions\">${envActions(e,i)}</td></tr>`).join('')||'<tr><td colspan=\"3\" class=\"muted\">No LYN_ / SPRING_ / JAVA variables set.</td></tr>'}</tbody></table></div>`);",
            "    return;",
            "  }",
            "  setMain(`<h1>Project Overview <span class=\"badge b-attr\">lyn-java v${esc(d.version)}</span></h1>",
            "    <div class=\"grid\">",
            "      <div class=\"stat\"><div class=\"label\">Java Runtime</div><div class=\"val\">${esc(d.javaVersion)}</div></div>",
            "      <div class=\"stat\"><div class=\"label\">.lynj Files</div><div class=\"val\">${d.filesCount}</div></div>",
            "      <div class=\"stat\"><div class=\"label\">Static / Int. Comps</div><div class=\"val\">${d.staticComponentsCount} / ${d.interactiveComponentsCount}</div></div>",
            "      <div class=\"stat\"><div class=\"label\">Pages / Endpoints</div><div class=\"val\">${d.pagesCount} / ${d.endpointsCount}</div></div>",
            "      <div class=\"stat\"><div class=\"label\">Server RPCs</div><div class=\"val\">${d.serverFunctionsCount}</div></div>",
            "      <div class=\"stat\"><div class=\"label\">Live Channels</div><div class=\"val\">${d.liveChannelsCount}</div></div>",
            "    </div>`);",
            "}",
            "async function renderRoutes(sub) {",
            "  activeSub = sub;",
            "  const d = await api('routes');",
            "  setSidebar(`<div class=\"side-group\">Routes &amp; RPC</div>",
            "    <button class=\"nav ${sub==='pages'?'active':''}\" onclick=\"renderRoutes('pages')\"><span>Pages</span><span class=\"nav-count\">${d.pages.length}</span></button>",
            "    <button class=\"nav ${sub==='endpoints'?'active':''}\" onclick=\"renderRoutes('endpoints')\"><span>JSON Endpoints</span><span class=\"nav-count\">${d.endpoints.length}</span></button>",
            "    <button class=\"nav ${sub==='rpc'?'active':''}\" onclick=\"renderRoutes('rpc')\"><span>RPC Playground</span><span class=\"nav-count\">${d.rpcs.length}</span></button>`);",
            "  if (sub === 'rpc') {",
            "    const opts = d.rpcs.map(r => `<option value=\"${esc(r.name)}\">${esc(r.name)}(${esc(r.params.map(p=>p.name).join(', '))})</option>`).join('');",
            "    setMain(`<h1>RPC Playground</h1><div class=\"card\"><div class=\"card-head\"><span>Invoke Java Server Function</span><code>POST ${esc(RPC_URL)}</code></div><div class=\"pad\">",
            "      <div class=\"row\" style=\"margin-bottom:10px\"><select id=\"rpc-fn\" style=\"flex:1\">${opts}</select><button class=\"btn\" id=\"rpc-run\">Run RPC</button></div>",
            "      <textarea id=\"rpc-args\">[]</textarea><pre id=\"rpc-out\" style=\"margin-top:12px\">Click Run RPC.</pre></div></div>`);",
            "    document.getElementById('rpc-run').onclick = async () => {",
            "      const fn = document.getElementById('rpc-fn').value;",
            "      const args = JSON.parse(document.getElementById('rpc-args').value || '[]');",
            "      const res = await fetch(RPC_URL, { method:'POST', headers:{'Content-Type':'application/json','X-Lyn-Rpc':'1'}, body:JSON.stringify({fn,args}) });",
            "      document.getElementById('rpc-out').textContent = `HTTP ${res.status}\\n` + await res.text();",
            "    };",
            "    return;",
            "  }",
            "  if (sub === 'endpoints') {",
            "    setMain(`<h1>JSON &amp; Multipart Endpoints</h1><div class=\"card\"><table><thead><tr><th>Methods</th><th>Path</th><th>Handler</th></tr></thead><tbody>${d.endpoints.map(e=>`<tr><td>${e.methods.map(m=>`<span class=\"badge b-post\">${esc(m)}</span>`).join(' ')}</td><td><code>${esc(e.pattern)}</code></td><td><code>${esc(e.fn)}()</code></td></tr>`).join('')||'<tr><td colspan=\"3\" class=\"muted\">None</td></tr>'}</tbody></table></div>`);",
            "    return;",
            "  }",
            "  setMain(`<h1>.lynj Pages</h1><div class=\"card\"><table><thead><tr><th>Path</th><th>Component</th><th>JS</th></tr></thead><tbody>${d.pages.map(p=>`<tr><td><a href=\"${esc(p.pattern)}\"><code>${esc(p.pattern)}</code></a></td><td><code>&lt;${esc(p.component)} /&gt;</code></td><td><span class=\"badge ${p.interactive?'b-post':'b-get'}\">${p.interactive?'Interactive':'Static (0 B JS)'}</span></td></tr>`).join('')}</tbody></table></div>`);",
            "}",
            "// The component graph: the same view in every Lyn port (studio-graph.js)",
            "async function renderGraph() {",
            "  activeSub = null;",
            "  setSidebar(`<div class=\"side-group\">Components</div><div class=\"muted\" style=\"padding:8px 10px;font-size:12px\">Props, what renders what, and who reads or writes each context. Click a box to see its details; scroll to zoom, drag to move.</div>`);",
            "  setMain('<h1>Component graph <button class=\"btn sec\" onclick=\"renderGraph()\">Refresh</button></h1><div id=\"lyn-graph\"><p class=\"muted\">Reading the project…</p></div>');",
            "  let data;",
            "  try { data = await api('graph'); } catch (e) { data = { error: String(e && e.message || e) }; }",
            "  const box = document.getElementById('lyn-graph');",
            "  if (!box) return;",
            "  if (data.error) { box.innerHTML = `<div class=\"card pad\"><span class=\"badge b-err\">Error</span> ${esc(data.error)}</div>`; return; }",
            "  LynGraph.mount(box, data);",
            "}",
            "async function renderLive(sub) {",
            "  activeSub = sub;",
            "  const d = await api('live');",
            "  setSidebar(`<div class=\"side-group\">Live Hub</div><button class=\"nav active\" onclick=\"renderLive('channels')\"><span>Channels</span><span class=\"nav-count\">${d.channels.length}</span></button>`);",
            "  setMain(`<h1>Realtime Live Hub <span class=\"badge b-attr\">Cursor #${d.cursor}</span></h1>",
            "    <div class=\"card\"><div class=\"pad\"><div class=\"row\"><input id=\"lc\" value=\"tasks\"><input id=\"lp\" value='{\"ping\":true}' style=\"flex:1\"><button class=\"btn\" id=\"ls\">Notify</button></div></div></div>",
            "    <div class=\"card\"><table><thead><tr><th>ID</th><th>Channel</th><th>Payload</th></tr></thead><tbody>${(d.events||[]).map(e=>`<tr><td>#${e.id}</td><td><code>${esc(e.channel)}</code></td><td><code>${esc(JSON.stringify(e.payload))}</code></td></tr>`).join('')||'<tr><td colspan=\"3\" class=\"muted\">No events</td></tr>'}</tbody></table></div>`);",
            "  document.getElementById('ls').onclick = async () => { await api('live/notify', { method:'POST', body:JSON.stringify({ channel:document.getElementById('lc').value, payload:JSON.parse(document.getElementById('lp').value||'null') }) }); renderLive(sub); };",
            "}",
            "async function renderQueue(sub) {",
            "  activeSub = sub;",
            "  const d = await api('queue');",
            "  const jobs = d.recent || [];",
            "  setSidebar(`<div class=\"side-group\">Durable Job Queue</div><button class=\"nav active\" onclick=\"renderQueue('all')\"><span>Jobs</span><span class=\"nav-count\">${jobs.length}</span></button>`);",
            "  setMain(`<h1>Durable Job Queue</h1><div class=\"grid\"><div class=\"stat\"><div class=\"label\">Queued</div><div class=\"val\">${d.queued||0}</div></div><div class=\"stat\"><div class=\"label\">Running</div><div class=\"val\">${d.running||0}</div></div><div class=\"stat\"><div class=\"label\">Completed</div><div class=\"val\">${d.completed||0}</div></div><div class=\"stat\"><div class=\"label\">Failed</div><div class=\"val\">${d.failed||0}</div></div></div>",
            "    <div class=\"card\"><table><thead><tr><th>ID</th><th>Job</th><th>Status</th><th>Progress</th><th>Message</th></tr></thead><tbody>${jobs.map(j=>`<tr><td><code>${esc(j.id)}</code></td><td><code>${esc(j.name)}</code></td><td><span class=\"badge b-get\">${esc(j.status)}</span></td><td><code>${j.percent||0}%</code></td><td>${esc(j.message||'—')}</td></tr>`).join('')||'<tr><td colspan=\"5\" class=\"muted\">No jobs yet</td></tr>'}</tbody></table></div>`);",
            "}",
            "async function renderProfiler(sub) {",
            "  activeSub = sub;",
            "  const d = await api('profiler');",
            "  const entries = d.entries || [];",
            "  setSidebar(`<div class=\"side-group\">Request Profiler</div><button class=\"nav active\" onclick=\"renderProfiler('all')\"><span>All Requests</span><span class=\"nav-count\">${entries.length}</span></button>`);",
            "  setMain(`<h1>Request Profiler <button class=\"btn sec\" id=\"pc\">Clear</button></h1><div class=\"card\"><table><thead><tr><th>Time</th><th>Method</th><th>Path</th><th>Status</th><th>Duration</th></tr></thead><tbody>${entries.map(e=>`<tr><td><code>${esc(e.time)}</code></td><td><span class=\"badge b-get\">${esc(e.method)}</span></td><td><code>${esc(e.path)}</code></td><td>${e.status}</td><td><code>${e.durationMs} ms</code></td></tr>`).join('')||'<tr><td colspan=\"5\" class=\"muted\">No requests yet</td></tr>'}</tbody></table></div>`);",
            "  document.getElementById('pc').onclick = async () => { await api('profiler/clear', { method:'POST' }); renderProfiler(sub); };",
            "}",
            "async function renderDiagnostics(sub) {",
            "  activeSub = sub;",
            "  const d = await api('diagnostics');",
            "  setSidebar(`<div class=\"side-group\">Diagnostics</div><button class=\"nav active\" onclick=\"renderDiagnostics('check')\"><span>Compiled .lynj Files</span><span class=\"nav-count\">${d.files.length}</span></button>`);",
            "  setMain(`<h1>Compiler Diagnostics <span class=\"badge b-get\">0 PROBLEMS</span></h1><div class=\"card\"><table><thead><tr><th>File</th><th>Components</th><th>Emitted JS</th><th>Modules</th><th>jv Helpers</th></tr></thead><tbody>${d.files.map(f=>`<tr><td><code>${esc(f.file)}</code></td><td>${f.components.map(c=>`<span class=\"badge ${c.interactive?'b-post':'b-get'}\">${esc(c.name)}</span>`).join(' ')}</td><td><code>${f.jsBytes} B</code></td><td>${f.modules.map(m=>`<span class=\"badge b-attr\">${esc(m)}</span>`).join('')||'—'}</td><td>${f.jvHelpers.map(h=>`<code>${esc(h)}</code>`).join(' ')||'—'}</td></tr>`).join('')}</tbody></table></div>`);",
            "}",
            "loadTab('overview', 'summary');",
            "</script>",
            "</body>",
            "</html>"
        );
        return html
            .replace("__JAVA_VER__", javaVer)
            .replace("__BASE_JSON__", LynJson.quote(base))
            .replace("__RPC_JSON__", LynJson.quote(project.config().rpcPath))
            .replace("</body>", "<script>\n" + graphScript() + "</script>\n</body>");
    }

    public static final class RequestProfiler {
        private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
        private final LinkedList<Map<String, Object>> list = new LinkedList<>();

        public synchronized void record(String method, String path, int status, double ms) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", LocalTime.now().format(FMT));
            m.put("method", method);
            m.put("path", path);
            m.put("status", status);
            m.put("durationMs", Math.round(ms * 100.0) / 100.0);
            list.addFirst(m);
            while (list.size() > 100) list.removeLast();
        }

        public synchronized List<Map<String, Object>> entries() { return new ArrayList<>(list); }
        public synchronized void clear() { list.clear(); }
    }
}
