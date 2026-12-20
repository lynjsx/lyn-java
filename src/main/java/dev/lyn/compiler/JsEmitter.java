package dev.lyn.compiler;

import dev.lyn.compiler.Analyzer.*;
import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.JavaEmitter.*;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Emits minimal __lyn.register(...) JS bundles for interactive .lynj components (0 B for static). */
public final class JsEmitter {
    public static final class CompMeta {
        private final boolean interactive;
        private final List<String> modules;
        private final List<String> jvHelpers;
        private final int jsBytes;

        public CompMeta(boolean interactive, List<String> modules, List<String> jvHelpers, int jsBytes) {
            this.interactive = interactive;
            this.modules = modules;
            this.jvHelpers = jvHelpers;
            this.jsBytes = jsBytes;
        }

        public boolean interactive() { return interactive; }
        public List<String> modules() { return modules; }
        public List<String> jvHelpers() { return jvHelpers; }
        public int jsBytes() { return jsBytes; }
    }

    public static final class JsResult {
        private final Map<String, String> components;
        private final Map<String, CompMeta> meta;
        private final Set<String> serverCalls;
        private Map<String, String> debug = Collections.emptyMap();

        /** Component -> its code with a source map, for the local developer's browser; only with JsEmitter.forDebugging(). */
        public Map<String, String> debug() { return debug; }

        public JsResult(Map<String, String> components, Map<String, CompMeta> meta) {
            this(components, meta, Collections.<String>emptySet());
        }

        public JsResult(Map<String, String> components, Map<String, CompMeta> meta, Set<String> serverCalls) {
            this.components = components;
            this.meta = meta;
            this.serverCalls = serverCalls;
        }

        /** The server functions this file's browser code calls (handlers, call() callbacks, live() refreshes). */
        public Set<String> serverCalls() { return serverCalls; }

        public Map<String, String> components() { return components; }
        public Map<String, CompMeta> meta() { return meta; }
    }

    private static final List<String> CALL_OPTIONS = Java8.listOf("method", "body", "headers", "credentials", "lazy");

    private final Analysis analysis;
    private final Map<String, BindingPlan> plans;
    /** Every public server function of the project (null: this file is compiled on its own). */
    private final Set<String> projectFns;
    private final Set<String> serverCalls = new TreeSet<>();

    public JsEmitter(Analysis analysis, Map<String, BindingPlan> plans) {
        this(analysis, plans, null);
    }

    public JsEmitter(Analysis analysis, Map<String, BindingPlan> plans, Set<String> projectFns) {
        this.analysis = analysis;
        this.plans = plans;
        this.projectFns = projectFns;
    }

    private static final java.util.regex.Pattern CONSTANT = java.util.regex.Pattern.compile(
        "\\A(?:@[A-Za-z_][\\w.]*(?:\\([^)]*\\))?\\s+)*((?:(?:public|private|protected|static|final|transient|volatile)\\s+)+)"
            + "[A-Za-z_][\\w.<>?,\\[\\]\\s]*?\\s+([A-Za-z_]\\w*)\\s*=\\s*(.+?);?\\s*\\z", java.util.regex.Pattern.DOTALL);

    /** The file's `static final` fields with an initializer: browser code that reads one gets its value. */
    static Map<String, String> constants(List<String> fields) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : fields) {
            java.util.regex.Matcher m = CONSTANT.matcher(f.trim());
            if (!m.matches()) continue;
            String mods = " " + m.group(1).replaceAll("\\s+", " ");
            if (mods.contains(" static ") && mods.contains(" final ")) out.put(m.group(2), m.group(3).trim());
        }
        return out;
    }

    private Map<String, String> debugJs;

    /** Also emits each component's code with a source map (JsResult.debug). */
    JsEmitter forDebugging() {
        if (JsSourceMap.usable(analysis.rawSource())) debugJs = new LinkedHashMap<>();
        return this;
    }

    public JsResult emit() {
        Set<String> serverFns = new HashSet<>();
        for (FnDef fn : analysis.functions()) serverFns.add(fn.name);

        Map<String, String> compJs = new LinkedHashMap<>();
        Map<String, CompMeta> compMeta = new LinkedHashMap<>();

        for (CompDef comp : analysis.components()) {
            // live(load()) refreshes by calling load() again from the browser
            for (LiveVar lv : comp.liveVars) {
                java.util.regex.Matcher m = LIVE_RPC.matcher(lv.initCode() == null ? "" : lv.initCode().trim());
                if (m.matches() && (serverFns.contains(m.group(1)) || (projectFns != null && projectFns.contains(m.group(1))))) {
                    serverCalls.add(m.group(1));
                }
            }
            try {
                boolean share = false;
                try {
                    emitComponent(comp, serverFns, compJs, compMeta, false, false);
                } catch (JavaToJs.TooManyExpansions e) {
                    share = true;
                    emitComponent(comp, serverFns, compJs, compMeta, true, false);
                }
                if (debugJs != null && !compJs.get(comp.name).isEmpty()) emitComponent(comp, serverFns, compJs, compMeta, share, true);
            } catch (JavaToJs.UnsupportedCode u) {
                throw unsupportedAt(comp, u);
            }
        }
        return emitResult(compJs, compMeta);
    }

    /** Reports Java the browser cannot run at the first line, from the component's own on, that contains it. */
    private CompileError unsupportedAt(CompDef comp, JavaToJs.UnsupportedCode u) {
        String src = analysis.rawSource() == null ? "" : analysis.rawSource();
        String[] lines = src.split("\n", -1);
        int from = Math.max(0, (u.line() > 0 ? u.line() : comp.line) - 1);
        for (int pass = 0; pass < 2; pass++) {
            for (int l = pass == 0 ? from : 0; l < lines.length; l++) {
                int col = lines[l].indexOf(u.needle());
                if (col >= 0) return new CompileError(u.getMessage(), analysis.file(), l + 1, col + 1);
            }
        }
        return new CompileError(u.getMessage(), analysis.file(), Math.max(1, comp.line), 1);
    }

    private void emitComponent(CompDef comp, Set<String> serverFns, Map<String, String> compJs, Map<String, CompMeta> compMeta, boolean share, boolean debug) {
        {
            BindingPlan plan = plans.get(comp.name);
            if (plan == null || !comp.isInteractive) {
                compJs.put(comp.name, "");
                compMeta.put(comp.name, new CompMeta(false, Collections.<String>emptyList(), Collections.<String>emptyList(), 0));
                return;
            }

            JavaToJs j2j = new JavaToJs(
                plan.jsx != null ? plan.jsx : analysis.jsxNodes(),
                plan.stateVars,
                plan.derivedVars,
                plan.propVars,
                plan.callVars,
                serverFns
            ).strict(projectFns, constants(analysis.fields())).with(plan.rawNames, plan.derivedHints);
            if (share) j2j.share();
            if (debug) j2j.markLines();

            Set<String> modules = new LinkedHashSet<>();
            List<String> defParts = new ArrayList<>();

            if (!comp.contextVars.isEmpty()) {
                modules.add("context");
                List<String> cp = new ArrayList<>();
                for (ContextVar cv : comp.contextVars) {
                    cp.add(LynJson.quote(cv.name()) + ": " + LynJson.quote(Analyzer.unquote(cv.keyCode())));
                }
                defParts.add("context: { " + String.join(", ", cp) + " }");
            }

            if (!comp.liveVars.isEmpty()) {
                modules.add("live");
                modules.add("server");
            }

            if (!comp.callSpecs.isEmpty()) {
                modules.add("call");
                List<String> callObjs = new ArrayList<>();
                for (int i = 0; i < comp.callSpecs.size(); i++) {
                    CallSpec cs = plan.callSpecs.get(i);
                    boolean guarded = plan.guardedCalls.contains(i);
                    List<String> fields = new ArrayList<>();
                    String vn = cs.varName();
                    fields.add("vars: { \"data\": " + LynJson.quote(vn + "_data")
                        + ", \"status\": " + LynJson.quote(vn + "_status")
                        + ", \"error\": " + LynJson.quote(vn + "_error")
                        + ", \"loading\": " + LynJson.quote(vn + "_loading")
                        + ", \"progress\": " + LynJson.quote(vn + "_progress")
                        + ", \"errorData\": " + LynJson.quote(vn + "_errorData")
                        + ", \"code\": " + LynJson.quote(vn + "_code") + " }");
                    if (cs.isCallback()) {
                        JavaToJs.HandlerOut h = j2j.emitHandler(cs.targetCode(), "...__args", true);
                        String code = h.code().startsWith("async ") ? h.code() : ("async " + h.code());
                        fields.add("fn: " + code);
                    } else {
                        fields.add("url: (s, p) => (" + j2j.emitExpr(cs.targetCode()) + ")");
                        for (String opt : CALL_OPTIONS) {
                            if (opt.equals("lazy") && guarded) {
                                // A return whose markup doesn't use the call sends nothing for it, and doesn't run it
                                String lazy = cs.options().containsKey(opt) ? " || (" + j2j.emitExpr(cs.options().get(opt)) + ")" : "";
                                fields.add("lazy: (s, p) => (!p.__k" + i + lazy + ")");
                            } else if (cs.options().containsKey(opt)) {
                                fields.add(opt + ": (s, p) => (" + j2j.emitExpr(cs.options().get(opt)) + ")");
                            }
                        }
                    }
                    callObjs.add("{ " + String.join(", ", fields) + " }");
                }
                defParts.add("calls: [ " + String.join(", ", callObjs) + " ]");
            }

            if (!plan.events.isEmpty()) {
                List<String> evs = new ArrayList<>();
                for (EventBind ev : plan.events) {
                    JavaToJs.HandlerOut h = j2j.emitHandler(ev.code(), ev.event().equals("mount") ? "el" : "e", false, ev.at());
                    evs.add("{ el: " + ev.el() + ", event: " + LynJson.quote(ev.event()) + ", fn: " + h.code() + " }");
                }
                defParts.add("events: [ " + String.join(", ", evs) + " ]");
            }

            if (!plan.texts.isEmpty()) {
                List<String> txs = new ArrayList<>();
                for (TextBind tx : plan.texts) {
                    txs.add(LynJson.quote(String.valueOf(tx.slot())) + ": (s, p) => (" + j2j.emitExpr(tx.code()) + ")");
                }
                defParts.add("texts: { " + String.join(", ", txs) + " }");
            }

            if (!plan.attrs.isEmpty()) {
                List<String> ats = new ArrayList<>();
                for (AttrBind at : plan.attrs) {
                    ats.add("{ el: " + at.el() + ", attr: " + LynJson.quote(at.attr()) + ", fn: (s, p) => (" + j2j.emitExpr(at.code()) + ") }");
                }
                defParts.add("attrs: [ " + String.join(", ", ats) + " ]");
            }

            if (!plan.blocks.isEmpty()) {
                modules.add("blocks");
                List<String> bls = new ArrayList<>();
                for (BlockBind bl : plan.blocks) {
                    bls.add(LynJson.quote(String.valueOf(bl.slot())) + ": (s, p) => (" + j2j.emitExpr(bl.code()) + ")");
                }
                defParts.add("blocks: { " + String.join(", ", bls) + " }");
            }

            if (!plan.pageBindings.isEmpty()) {
                List<String> pbs = new ArrayList<>();
                for (PageBinding pb : plan.pageBindings) {
                    pbs.add("{ kind: " + LynJson.quote(pb.kind()) + ", fn: (s, p) => (" + j2j.emitExpr(pb.exprCode()) + ") }");
                    if (pb.kind().equals("redirect")) modules.add("nav");
                }
                defParts.add("page: [ " + String.join(", ", pbs) + " ]");
            }

            if (comp.usesPagePath) {
                modules.add("nav");
                defParts.add("nav: true");
            }
            if (comp.usesNav) modules.add("nav");
            modules.addAll(j2j.usedModules());
            serverCalls.addAll(j2j.serverCalls());

            String def = "{ " + String.join(", ", defParts) + " }", shared = j2j.sharedCode();
            if (!shared.isEmpty()) def = "(() => { " + shared + "return " + def + "; })()";
            String regJs = "__lyn.register(" + LynJson.quote(comp.name) + ", " + def + ");\n";
            if (debug) {
                String js = JsSourceMap.finish(regJs, compJs.get(comp.name), comp.name, analysis.file(), analysis.rawSource(), j2j.markedHandlers());
                if (js != null) debugJs.put(comp.name, js);
                return;
            }
            List<String> modList = new ArrayList<>(modules);
            Collections.sort(modList);
            List<String> jvList = new ArrayList<>(j2j.usedJv());
            Collections.sort(jvList);

            compJs.put(comp.name, regJs);
            compMeta.put(comp.name, new CompMeta(true, modList, jvList, regJs.getBytes(StandardCharsets.UTF_8).length));
        }
    }

    private static final java.util.regex.Pattern LIVE_RPC = java.util.regex.Pattern.compile(
        "\\A([a-z_][A-Za-z0-9_]*)\\s*\\((.*)\\)\\z", java.util.regex.Pattern.DOTALL);

    private JsResult emitResult(Map<String, String> compJs, Map<String, CompMeta> compMeta) {
        JsResult out = new JsResult(compJs, compMeta, Collections.unmodifiableSet(new TreeSet<>(serverCalls)));
        if (debugJs != null) out.debug = debugJs;
        return out;
    }
}
