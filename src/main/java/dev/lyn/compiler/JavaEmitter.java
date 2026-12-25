package dev.lyn.compiler;

import dev.lyn.compiler.Analyzer.*;
import dev.lyn.compiler.JsxAst.*;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.util.*;
import java.util.regex.*;

/** Generates compilable Java 8+ SSR classes + deterministic BindingPlans from an Analysis. */
public final class JavaEmitter {
    private static final Set<String> VOID_TAGS = Java8.setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input",
        "link", "meta", "param", "source", "track", "wbr"
    );
    static final Pattern JSX_REF = Pattern.compile("__lyn_jsx__\\((\\d+)\\)");
    static final Pattern JSX_ALONE = Pattern.compile("\\s*__lyn_jsx__\\((\\d+)\\)\\s*");
    static final List<String> CALL_SLOT_NAMES = Java8.listOf("data", "status", "error", "loading", "progress", "errorData", "code");

    public static final class EventBind {
        private final int el; private final String event; private final String code;
        public EventBind(int el, String event, String code) { this.el = el; this.event = event; this.code = code; }
        public int el() { return el; } public String event() { return event; } public String code() { return code; }
    }

    public static final class TextBind {
        private final int slot; private final String code;
        public TextBind(int slot, String code) { this.slot = slot; this.code = code; }
        public int slot() { return slot; } public String code() { return code; }
    }

    public static final class AttrBind {
        private final int el; private final String attr; private final String code;
        public AttrBind(int el, String attr, String code) { this.el = el; this.attr = attr; this.code = code; }
        public int el() { return el; } public String attr() { return attr; } public String code() { return code; }
    }

    public static final class BlockBind {
        private final int slot; private final String code;
        public BlockBind(int slot, String code) { this.slot = slot; this.code = code; }
        public int slot() { return slot; } public String code() { return code; }
    }

    public static final class BindingPlan {
        public final CompDef comp;
        public final Set<String> stateVars = new LinkedHashSet<>();
        public final Map<String, String> derivedVars = new LinkedHashMap<>();
        public final Set<String> propVars = new LinkedHashSet<>();
        public final Map<String, Integer> callVars = new LinkedHashMap<>();
        public final List<EventBind> events = new ArrayList<>();
        public final List<TextBind> texts = new ArrayList<>();
        public final List<AttrBind> attrs = new ArrayList<>();
        public final List<BlockBind> blocks = new ArrayList<>();
        public int elSeq = 0, textSeq = 0, blockSeq = 0;
        public boolean rootTagged = false;
        /** The reactive Page.title/head/redirect calls. */
        final List<PageBinding> pageBindings = new ArrayList<>();
        /** The component's markup: the file's, then copies whose names are the browser's. */
        List<JsxNode> jsx;
        /** The component's call()s, their code with the browser's names. */
        List<CallSpec> callSpecs;
        /** Names the compiler made up (results of conditions the server decides) -> their JavaScript. */
        final Map<String, String> rawNames = new HashMap<>();
        /** Derived value -> {line, what to say when the browser can't compute it}. */
        final Map<String, Object[]> derivedHints = new HashMap<>();
        /** The calls (by number) that only some of the component's returns use. */
        final Set<Integer> guardedCalls = new HashSet<>();

        public BindingPlan(CompDef comp) {
            this.comp = comp;
            this.callSpecs = comp.callSpecs;
            for (Param p : comp.params) propVars.add(p.name());
            for (StateVar sv : comp.stateVars) stateVars.add(sv.name());
            for (ContextVar cv : comp.contextVars) stateVars.add(cv.name());
            for (LiveVar lv : comp.liveVars) stateVars.add(lv.name());
            for (int i = 0; i < comp.callSpecs.size(); i++) {
                CallSpec cs = comp.callSpecs.get(i);
                callVars.put(cs.varName(), i);
                for (String slot : CALL_SLOT_NAMES) {
                    stateVars.add(cs.varName() + "_" + slot);
                }
            }
        }
    }

    public static final class EmitResult {
        private final String className;
        private final String javaCode;
        private final Map<String, BindingPlan> plans;
        private final List<int[]> lineMarks;

        public EmitResult(String className, String javaCode, Map<String, BindingPlan> plans) {
            this(className, javaCode, plans, Collections.<int[]>emptyList());
        }

        public EmitResult(String className, String javaCode, Map<String, BindingPlan> plans, List<int[]> lineMarks) {
            this.className = className;
            this.javaCode = javaCode;
            this.plans = plans;
            this.lineMarks = lineMarks;
        }

        /**
         * {generatedLine, sourceLine, linear}: from generatedLine on (until the next mark) code comes from sourceLine,
         * advancing one source line per generated line when linear is 1. sourceLine 0 means framework code.
         */
        public List<int[]> lineMarks() { return lineMarks; }

        public String className() { return className; }
        public String javaCode() { return javaCode; }
        public Map<String, BindingPlan> plans() { return plans; }
    }

    private final Analysis analysis;
    private final String className;
    private List<JsxNode> jsx;
    private final Map<String, String> fnReturnTypes = new HashMap<>();

    public JavaEmitter(Analysis analysis, String className) {
        this.analysis = analysis;
        this.className = className;
        this.jsx = analysis.jsxNodes();
        for (FnDef fn : analysis.functions()) {
            fnReturnTypes.put(fn.name, fn.returnType);
        }
    }

    private final List<int[]> marks = new ArrayList<>();
    private int scannedUpTo = 0;
    private int scannedLine = 1;

    /** 1-based line the next character appended to sb lands on (sb is only ever appended to). */
    private int genLine(StringBuilder sb) {
        for (; scannedUpTo < sb.length(); scannedUpTo++) if (sb.charAt(scannedUpTo) == '\n') scannedLine++;
        return scannedLine;
    }

    private void mark(StringBuilder sb, int sourceLine, boolean linear) {
        int g = genLine(sb);
        if (!marks.isEmpty() && marks.get(marks.size() - 1)[0] == g) marks.remove(marks.size() - 1);
        marks.add(new int[] { g, sourceLine, linear ? 1 : 0 });
    }

    private static final String CODE_AT = "\u0001\u0002", CODE_END = "\u0001\u0003";
    private static final Pattern CODE_LINE = Pattern.compile("\u0001(?:\u0003|\u0002(\\d+)([+=]))");

    /** Code inside other code that stands at this line of the source: put() gives it lines of its own, so that an error in it names its line. */
    private static String at(int line, boolean linear, String code) {
        return line <= 0 ? code : CODE_AT + line + (linear ? "+" : "=") + code + CODE_END;
    }

    /** An attribute's expression. */
    private String value(Attr a) { return at(a.line(), true, replaceStaticJsx(a.value())); }

    /** Appends code from line {@code line} of the source, and writes down where each part of it comes from. */
    private void put(StringBuilder sb, int line, boolean linear, String code) {
        mark(sb, line, linear);
        Matcher m = CODE_LINE.matcher(code);
        Deque<int[]> outer = new ArrayDeque<>();
        int[] now = { line, linear ? 1 : 0, 0 }; // the line, whether it goes on with each new one, whether it goes on in the line before it
        int from = 0;
        while (m.find()) {
            String part = code.substring(from, m.start());
            sb.append(part);
            if (now[1] == 1) for (int i = 0; i < part.length(); i++) if (part.charAt(i) == '\n') now[0]++;
            from = m.end();
            boolean same;
            if (m.group(1) != null) {
                int at = Integer.parseInt(m.group(1));
                same = at == now[0] && isOneLine(code, from);
                outer.push(now);
                now = new int[] { at, same ? now[1] : m.group(2).equals("+") ? 1 : 0, same ? 1 : 0 };
            } else {
                same = now[2] == 1;
                now = outer.pop();
            }
            if (same) continue;
            sb.append('\n');
            mark(sb, now[0], now[1] == 1);
        }
        sb.append(code, from, code.length());
    }

    /** Whether the code from here to its CODE_END needs no lines of its own: it has one line, without a comment that would take in what follows. */
    private static boolean isOneLine(String code, int from) {
        Matcher m = CODE_LINE.matcher(code);
        int open = 1;
        for (int at = from; open > 0 && m.find(at); at = m.end()) open += m.group(1) != null ? 1 : -1;
        String part = code.substring(from, m.start());
        return part.indexOf('\n') < 0 && !part.contains("//");
    }

    public EmitResult emit() {
        StringBuilder sb = new StringBuilder();
        mark(sb, 0, false);
        sb.append("package dev.lyn.compiled;\n\n");
        sb.append("import java.util.*;\n");
        sb.append("import dev.lyn.*;\n");
        sb.append("import dev.lyn.admin.*;\n");
        sb.append("import dev.lyn.util.Java8;\n");
        sb.append("import dev.lyn.runtime.*;\n");
        sb.append("import dev.lyn.http.*;\n");
        sb.append("import dev.lyn.db.*;\n");
        sb.append("import dev.lyn.cache.*;\n");
        sb.append("import dev.lyn.queue.*;\n");
        sb.append("import dev.lyn.schedule.*;\n");
        sb.append("import dev.lyn.storage.*;\n");
        sb.append("import dev.lyn.mail.*;\n");
        sb.append("import dev.lyn.auth.*;\n");
        sb.append("import dev.lyn.events.*;\n");
        sb.append("import dev.lyn.service.*;\n");
        sb.append("import dev.lyn.env.*;\n");
        for (String imp : analysis.imports()) {
            sb.append(imp).append('\n');
        }
        sb.append("\n@SuppressWarnings({\"unchecked\", \"unused\"})\n");
        sb.append("public final class ").append(className).append(" extends LynBase {\n\n");

        for (String f : analysis.fields()) {
            sb.append("    ").append(f).append("\n");
        }
        if (!analysis.fields().isEmpty()) sb.append('\n');

        for (FnDef fn : analysis.functions()) {
            emitFunction(sb, fn);
            mark(sb, 0, false);
            sb.append('\n');
        }

        Map<String, BindingPlan> plans = new LinkedHashMap<>();
        for (CompDef comp : analysis.components()) {
            BindingPlan plan = new BindingPlan(comp);
            emitComponent(sb, comp, plan);
            mark(sb, 0, false);
            plans.put(comp.name, plan);
            sb.append('\n');
        }

        sb.append("    // __LYN_META_SLOT__\n");
        sb.append("}\n");

        return new EmitResult(className, sb.toString(), plans, new ArrayList<>(marks));
    }

    private void emitFunction(StringBuilder sb, FnDef fn) {
        List<String> sigs = new ArrayList<>();
        for (Param p : fn.params) sigs.add(p.type() + " " + p.name());
        String body = replaceStaticJsx(fn.body);
        mark(sb, fn.line, false);
        sb.append("    public ").append(fn.returnType).append(' ').append(fn.name)
          .append("(").append(String.join(", ", sigs)).append(") {\n");
        // The body is copied as written (JSX placeholders keep their newlines), so its lines map one to one
        put(sb, fn.bodyLine, true, body);
        sb.append('\n');
        // The closing brace is on the line the body ends on (not the line after it)
        int closing = fn.bodyLine;
        for (int i = 0; i < fn.body.length(); i++) if (fn.body.charAt(i) == '\n') closing++;
        mark(sb, closing, false);
        sb.append("    }\n");
    }

    private void emitComponent(StringBuilder sb, CompDef comp, BindingPlan plan) {
        boolean interactive = comp.isInteractive;
        flow = Flow.parse(comp, analysis.file());
        Returns returns = interactive ? planComponent(comp, plan) : null;

        mark(sb, comp.line, false);
        sb.append("    public LynNode ").append(comp.name).append("(Map<String, Object> __props) {\n");
        sb.append("        if (__props == null) __props = Collections.emptyMap();\n");

        for (Param p : comp.params) {
            if (comp.params.size() == 1 && "props".equals(p.name()) && p.type().trim().startsWith("Map")) {
                sb.append("        ").append(p.type()).append(" props = __props;\n");
                continue;
            }
            String defVal = p.defaultExpr() != null ? p.defaultExpr() : defaultForType(p.type());
            sb.append("        ").append(p.type()).append(' ').append(p.name())
              .append(" = _prop(__props, ").append(LynJson.quote(p.name())).append(", ")
              .append(defVal).append(", ").append(boxedClassExpr(p.type())).append(");\n");
        }

        if (interactive) {
            sb.append("        ComponentContext __ctx = ComponentContext.current();\n");
            sb.append("        String __lynId = __ctx != null ? __ctx.nextIslandId() : \"i1\";\n");
            sb.append("        Map<String, Object> __lynLive = new LinkedHashMap<String, Object>();\n");
            sb.append("        Map<String, Object> __lynState = new LinkedHashMap<String, Object>();\n");
            sb.append("        Map<String, Object> __pMap = new LinkedHashMap<String, Object>();\n");
            if (flow.trimmed() && !comp.liveVars.isEmpty()) {
                sb.append("        Map<String, Object> __lynLiveSpecs = new LinkedHashMap<String, Object>();\n");
            }
            for (int i = 1; i <= flow.flagCount(); i++) sb.append("        Boolean __c").append(i).append(" = null;\n");
            for (int i = 1; i <= flow.gateCount(); i++) sb.append("        Boolean __w").append(i).append(" = null;\n");
            for (String m : flow.mirrors) sb.append("        Object ").append(m).append(" = null;\n");
            for (String line : flow.atStart) sb.append("        ").append(line).append('\n');
        }

        new Body(sb, comp, returns).write();

        mark(sb, comp.line, false);
        sb.append("    }\n");
        jsx = analysis.jsxNodes();
        flow = null;
    }

    /** The component being emitted, and the return whose markup is. */
    private Flow flow;
    private Flow.Unit unit;
    private Map<String, Flow.Val> env;
    private Map<String, String> copies = Collections.emptyMap();

    /** The Java of each return: what it renders and what it sends to the browser. */
    private static final class Returns {
        final Map<Flow.RNode, String> html = new HashMap<>();
        final Map<Flow.RNode, String> caps = new HashMap<>();
        final Map<Flow.RNode, Map<String, String>> copies = new HashMap<>();
        final Set<Flow.RNode> tagged = new HashSet<>();
        /** Units whose returns send the same long list: it is written once, after the body. */
        final Map<Flow.Unit, String> shared = new LinkedHashMap<>();
    }

    /** Finds the component's bindings, return by return. */
    private Returns planComponent(CompDef comp, BindingPlan plan) {
        jsx = new ArrayList<>(analysis.jsxNodes());
        plan.jsx = jsx;
        flow.rawSource = analysis.rawSource();
        if (comp.body.contains("Page.path") || String.join("\n", comp.stmts).contains("Page.path")) {
            Flow first = Flow.parse(comp, analysis.file());
            first.analyze(new BindingPlan(comp), new ArrayList<>(jsx), fnReturnTypes.keySet());
            flow.serverPath = first.returnsBehindPath();
        }
        flow.analyze(plan, jsx, fnReturnTypes.keySet());
        Returns out = new Returns();
        int copySeq = 0;
        for (Flow.Unit u : flow.units) {
            unit = u;
            int before = plan.elSeq + plan.textSeq + plan.blockSeq;
            if (u.block) {
                flow.planBlock(u, ++plan.blockSeq);
                plan.blocks.add(new BlockBind(u.blockId, u.js));
            }
            for (Flow.RNode leaf : u.leaves) {
                env = leaf.stmt.env;
                String code = flow.code(leaf);
                copies = flow.finalCopies(code, env, ++copySeq);
                out.copies.put(leaf, copies);
                plan.rootTagged = false;
                String html = code.trim().isEmpty() ? "null" : u.block ? replaceStaticJsx(code) : replaceJsx(code, plan, true);
                out.html.put(leaf, html);
                if (plan.rootTagged) out.tagged.add(leaf);
            }
            u.plain = plan.elSeq + plan.textSeq + plan.blockSeq == before;
        }
        copies = Collections.emptyMap();
        plan.callSpecs = flow.callSpecs();
        for (String[] p : flow.pageBindings()) plan.pageBindings.add(new PageBinding(p[0], p[1]));
        boolean trimmed = flow.trimmed();
        for (int pass = 0; pass < 2; pass++) {
            for (Flow.Unit u : flow.units) for (Flow.RNode leaf : u.leaves) out.caps.put(leaf, flow.capsCode(u, leaf));
            if (pass > 0 || !flow.useOtherCalls()) break;
        }
        for (Flow.Unit u : flow.units) {
            int size = 0;
            for (Flow.RNode leaf : u.leaves) size += out.caps.get(leaf).length();
            if (u.block && u.leaves.size() > 2 && size > 8000) {
                StringBuilder caps = new StringBuilder(flow.sharedCapsCode(u));
                for (ContextVar cv : comp.contextVars) {
                    String copy = flow.copyOf(cv.name(), u);
                    if (copy != null) caps.append("__lynState.put(").append(LynJson.quote(cv.name())).append(", ").append(copy).append(");\n");
                }
                out.shared.put(u, caps.toString());
            }
        }
        if (trimmed) plan.guardedCalls.addAll(flow.guardedCalls());
        for (Flow.Unit u : flow.units) u.plain &= flow.units.size() > 1 && !u.page && u.needs.isEmpty();
        unit = null;
        env = null;
        return out;
    }

    /** Writes a component's body: its statements as written, each on its source line, with what the compiler adds between. */
    private final class Body {
        private final StringBuilder sb;
        private final CompDef comp;
        private final Returns returns;         // null: the component is static
        private final String src = flow.src();
        private final Map<String, String> types = new HashMap<>(); // of locals declared with var
        private int copySeq = 1000;

        Body(StringBuilder sb, CompDef comp, Returns returns) { this.sb = sb; this.comp = comp; this.returns = returns; }

        void write() {
            List<Flow.Unit> shared = returns == null ? new ArrayList<Flow.Unit>() : new ArrayList<>(returns.shared.keySet());
            if (!shared.isEmpty()) added(0, "String __uhtml = null;");
            for (Flow.Unit u : shared) added(0, "__u" + u.id + ": {");
            for (Flow.Stmt s : flow.body) stmt(s);
            Collections.reverse(shared);
            for (Flow.Unit u : shared) {
                added(0, "}\n{");
                added(0, returns.shared.get(u));
                island(0, block(u, "__uhtml"));
                added(0, "}");
            }
        }

        private String attrs() { return "data-pe-id=\\\"\" + __lynId + \"\\\" data-pe-comp=\\\"" + comp.name + "\\\""; }

        /** A return the browser switches: its markers, in an element that isn't there for the page's layout. */
        private String block(Flow.Unit u, String html) {
            return "\"<div " + attrs() + " style=\\\"display:contents\\\"><!--pe:b:" + u.blockId + "-->\" + " + html + " + \"<!--/pe:b:" + u.blockId + "--></div>\"";
        }

        private void island(int at, String html) {
            String name = LynJson.quote(comp.name);
            added(at, "if (__ctx != null) {\n__ctx.registerIsland(__lynId, " + name + ", __lynState, __pMap, __lynLive, __metaModules(" + name + "), __metaJv(" + name
                + "));\n}\nreturn rawHtml(" + html + ");");
        }

        private void newline() { if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') sb.append('\n'); }

        /** Code as written, at pos in the source. */
        private void source(int pos, String code) {
            if (Java8.isBlank(code)) return;
            newline();
            put(sb, flow.line(pos), true, code);
            sb.append('\n');
        }

        /** Code of the compiler's own, for what stands at pos. */
        private void added(int pos, String code) {
            if (code == null || code.isEmpty()) return;
            newline();
            put(sb, flow.line(pos), false, code);
            sb.append('\n');
        }

        private void stmt(Flow.Stmt s) {
            if (s.braceless) added(s.from, "{");
            if (s.braceless && s.parent.kind == Flow.Kind.IF && s.parent.then.contains(s)) added(s.from, flow.atThen(s.parent));
            switch (s.kind) {
                case IF:
                case BLOCK:
                case COMPOUND: {
                    added(s.from, flow.before(s));
                    int pos = s.from;
                    if (s.kind == Flow.Kind.IF && s.bool != null) {
                        source(pos, src.substring(pos, s.exprFrom));
                        source(s.exprFrom, replaceStaticJsx(flow.condition(s.bool)));
                        pos = s.exprTo;
                        String first = flow.atThen(s);
                        if (first != null && (s.then.isEmpty() || !s.then.get(0).braceless)) {
                            source(pos, src.substring(pos, s.thenStart));
                            added(s.thenStart, first);
                            pos = s.thenStart;
                        }
                    }
                    for (Flow.Stmt k : s.kids) {
                        String gap = src.substring(pos, k.from);
                        source(pos, k.head != null ? "" : replaceStaticJsx(gap));
                        stmt(k);
                        pos = k.to;
                    }
                    source(pos, replaceStaticJsx(src.substring(pos, s.to)));
                    break;
                }
                case RETURN:
                    returns(s);
                    break;
                case DECL:
                    added(s.from, flow.before(s));
                    if (s.names.size() != 1 || s.inits.get(0) == null || !(reactive(s) || inferred(s))) written(s);
                    break;
                default:
                    added(s.from, flow.before(s));
                    written(s);
            }
            for (String line : s.after) added(s.from, line);
            if (s.braceless) added(s.from, "}");
        }

        /** A statement as written, but for a condition the server has decided already and locals that lambdas read. */
        private void written(Flow.Stmt s) {
            String code = expression(s, s.from, s.to);
            if (s.head != null) code = s.head + code;
            if (s.kind == Flow.Kind.DECL ? !code.trim().endsWith(";") : s.parent == null && !code.trim().endsWith(";") && !code.trim().endsWith("}")) code += ";";
            source(s.from, code);
            copies = Collections.emptyMap();
        }

        private String expression(Flow.Stmt s, int from, int to) {
            if (returns != null && s.env != null && s.exprTo > s.exprFrom) {
                copies = flow.finalCopies(src.substring(s.exprFrom, s.exprTo), s.env, ++copySeq);
                copy(s.from, copies, s.env);
            }
            if (s.bool != null && !s.bool.state && s.ternary == null && s.bool.flag != null && (s.kind == Flow.Kind.DECL || s.kind == Flow.Kind.ASSIGN)) {
                // `show = check();`, already computed as a condition
                return head(from, s) + replaceStaticJsx(src.substring(Math.max(from, start(s, from)), s.bool.from) + flow.condition(s.bool) + src.substring(s.bool.to, to));
            }
            if (s.bool == null || s.ternary == null) return head(from, s) + replaceStaticJsx(src.substring(Math.max(from, start(s, from)), to));
            return head(from, s) + replaceStaticJsx(src.substring(Math.max(from, start(s, from)), s.ternary[0]) + flow.condition(s.bool) + src.substring(s.ternary[1], to));
        }

        /** The part before the expression: `label =` assigns the local itself, not its copy. */
        private int start(Flow.Stmt s, int from) { return s.kind == Flow.Kind.ASSIGN || s.kind == Flow.Kind.DECL ? Math.max(from, s.exprFrom) : from; }
        private String head(int from, Flow.Stmt s) { return src.substring(from, start(s, from)); }

        private void copy(int pos, Map<String, String> names, Map<String, Flow.Val> env) {
            for (Map.Entry<String, String> e : names.entrySet()) {
                String type = env.get(e.getKey()).type;
                if (type.trim().equals("var")) type = types.getOrDefault(e.getKey(), "Object");
                added(pos, "final " + type.replaceAll("\\bfinal\\s+", "") + " " + e.getValue() + " = " + e.getKey() + ";");
            }
        }

        /** `var` at the top of the body, which Java 8 doesn't have. */
        private boolean inferred(Flow.Stmt s) {
            if (!s.type.equals("var") || s.parent != null) return false;
            String type = inferJava8Type(s.inits.get(0));
            types.put(s.names.get(0), type);
            String code = expression(s, s.exprFrom, s.exprTo);
            source(s.from, type + " " + s.names.get(0) + " = " + code + ";");
            copies = Collections.emptyMap();
            return true;
        }

        /** The code of one argument of a statement's call, from the line it is on. */
        private String argument(Flow.Stmt s, String code) {
            int from = src.indexOf(code, s.exprFrom);
            return at(from < 0 ? 0 : flow.line(from), true, replaceStaticJsx(code));
        }

        /** state(...), context(...), live(...) and call(...). */
        private boolean reactive(Flow.Stmt s) {
            if (s.parent != null) return false;
            String vn = s.names.get(0), rhs = s.inits.get(0).trim(), declType = s.type;
            boolean var = declType.equals("var");
            if (Analyzer.isWholeCall(rhs, "state")) {
                String init = Analyzer.extractCallArgs(rhs);
                if (init.isEmpty()) init = "null";
                String type = var ? inferJava8Type(init) : declType;
                types.put(vn, type);
                added(s.from, type + " " + vn + " = (" + argument(s, init) + ");");
                return true;
            }
            if (Analyzer.isWholeCall(rhs, "context")) {
                List<String> args = Analyzer.splitArgs(Analyzer.extractCallArgs(rhs));
                String def = args.size() > 1 ? args.get(1) : "null";
                String type = var ? inferJava8Type(def) : declType;
                types.put(vn, type);
                added(s.from, type + " " + vn + " = _contextGet(" + args.get(0) + ", " + argument(s, def) + ", " + LynJson.quote(comp.name) + ");");
                return true;
            }
            if (Analyzer.isWholeCall(rhs, "live")) {
                List<String> args = Analyzer.splitArgs(Analyzer.extractCallArgs(rhs));
                String chCode = args.size() >= 2 ? args.get(0) : null;
                String initCode = args.size() >= 2 ? args.get(1) : args.get(0);
                String[] rpcInfo = extractRpcCall(initCode);
                String chExpr = chCode != null ? chCode : (rpcInfo[0] != null ? LynJson.quote(rpcInfo[0]) : LynJson.quote(vn));
                String rpcLit = rpcInfo[0] != null ? LynJson.quote(rpcInfo[0]) : "null";
                String argsList = (rpcInfo[1] != null && !Java8.isBlank(rpcInfo[1])) ? ("Java8.listOf(" + rpcInfo[1] + ")") : "Collections.emptyList()";
                String type = var ? inferJava8LiveType(initCode, rpcInfo[0]) : declType;
                types.put(vn, type);
                added(s.from, type + " " + vn + " = (" + argument(s, initCode) + ");");
                if (returns != null) {
                    added(s.from, (flow.trimmed() ? "__lynLiveSpecs" : "__lynLive") + ".put(" + LynJson.quote(vn) + ", _liveSpec(" + chExpr + ", " + rpcLit
                        + ", " + argsList + "));");
                }
                return true;
            }
            if (Analyzer.isWholeCall(rhs, "call")) {
                added(s.from, "LynCall " + vn + " = new LynCall();");
                return true;
            }
            return false;
        }

        private void returns(Flow.Stmt s) {
            if (returns == null || s.result == null) {
                String code = src.substring(s.exprFrom, s.exprTo).trim();
                added(s.from, "return rawHtml(_renderChild(" + (code.isEmpty() ? "null" : argument(s, code)) + "));");
                return;
            }
            added(s.from, "{");
            added(s.from, flow.beforeReturn(s));
            result(s.result);
            added(s.from, "}");
        }

        private void result(Flow.RNode n) {
            if (n.kind == 'C') {
                added(n.stmt.from, "if (" + replaceStaticJsx(flow.condition(n.bool)) + ") {");
                result(n.a);
                added(n.stmt.from, "} else {");
                result(n.b);
                added(n.stmt.from, "}");
                return;
            }
            Flow.Unit u = n.unit;
            int at = n.from;
            String html = returns.html.get(n);
            if (html != null) html = at(flow.line(at), true, html);
            if (u == null || html == null) { // no way leads here
                added(at, "return rawHtml(\"\");");
                return;
            }
            copy(at, returns.copies.get(n), n.stmt.env);
            if (u.plain) {
                added(at, "return rawHtml(_renderChild(" + html + "));");
                return;
            }
            if (returns.shared.containsKey(u)) {
                added(at, "__uhtml = _renderChild(" + html + ");\nbreak __u" + u.id + ";");
                return;
            }
            added(at, returns.caps.get(n));
            if (!flow.trimmed()) {
                added(at, statePopulators(comp));
            } else {
                // Every island on the page shares a context, so its value is always there
                for (ContextVar cv : comp.contextVars) {
                    if (n.stmt.env.containsKey(cv.name())) added(at, "__lynState.put(" + LynJson.quote(cv.name()) + ", " + cv.name() + ");");
                }
            }
            added(at, "String __html = _renderChild(" + html + ");");
            if (u.block) island(at, block(u, "__html"));
            else if (!returns.tagged.contains(n)) island(at, "\"<div " + attrs() + ">\" + __html + \"</div>\"");
            else island(at, "__html");
        }
    }

    /** Infers a valid Java 8 type when a .lynj author uses `var` shorthand. */
    private String inferJava8Type(String expr) {
        if (expr == null) return "Object";
        String t = expr.trim();
        if (t.startsWith("\"") && t.endsWith("\"")) return "String";
        if (t.equals("true") || t.equals("false")
            || t.startsWith("isAllowed(") || t.startsWith("is_allowed(") || t.startsWith("Permissions.allowed(")) return "boolean";
        if (t.matches("-?\\d+")) return "int";
        if (t.matches("-?\\d+[lL]")) return "long";
        if (t.matches("-?\\d+\\.\\d+[dD]?")) return "double";
        if (t.startsWith("filter(") || t.startsWith("map(") || t.startsWith("sort(")
            || t.startsWith("reverse(") || t.startsWith("concat(") || t.startsWith("listOf(")
            || t.startsWith("List.of(") || t.startsWith("Arrays.asList(")) {
            return "List<Object>";
        }
        if (t.startsWith("mapOf(") || t.startsWith("Map.of(")) return "Map<String, Object>";
        if (t.startsWith("count(") || t.startsWith("size(") || t.startsWith("len(") || t.startsWith("zIndexNext(")) return "int";
        if (t.startsWith("str(") || t.startsWith("upper(") || t.startsWith("lower(") || t.startsWith("trim(") || t.startsWith("join(")) return "String";
        return "Object";
    }

    private String inferJava8LiveType(String initCode, String fnName) {
        if (fnName != null && fnReturnTypes.containsKey(fnName)) {
            return fnReturnTypes.get(fnName);
        }
        return inferJava8Type(initCode);
    }

    private static String statePopulators(CompDef comp) {
        StringBuilder out = new StringBuilder();
        for (StateVar sv : comp.stateVars) {
            out.append("        __lynState.put(").append(LynJson.quote(sv.name())).append(", ").append(sv.name()).append(");\n");
        }
        for (ContextVar cv : comp.contextVars) {
            out.append("        __lynState.put(").append(LynJson.quote(cv.name())).append(", ").append(cv.name()).append(");\n");
        }
        for (LiveVar lv : comp.liveVars) {
            out.append("        __lynState.put(").append(LynJson.quote(lv.name())).append(", ").append(lv.name()).append(");\n");
        }
        for (CallSpec cs : comp.callSpecs) {
            String vn = cs.varName();
            out.append("        __lynState.put(").append(LynJson.quote(vn + "_data")).append(", ").append(vn).append(".data);\n");
            out.append("        __lynState.put(").append(LynJson.quote(vn + "_status")).append(", ").append(vn).append(".status);\n");
            out.append("        __lynState.put(").append(LynJson.quote(vn + "_error")).append(", ").append(vn).append(".error);\n");
            out.append("        __lynState.put(").append(LynJson.quote(vn + "_loading")).append(", ").append(vn).append(".loading);\n");
            out.append("        __lynState.put(").append(LynJson.quote(vn + "_progress")).append(", ").append(vn).append(".progress);\n");
            out.append("        __lynState.put(").append(LynJson.quote(vn + "_errorData")).append(", ").append(vn).append(".errorData);\n");
            out.append("        __lynState.put(").append(LynJson.quote(vn + "_code")).append(", ").append(vn).append(".code);\n");
        }
        return out.toString();
    }

    private String replaceStaticJsx(String code) {
        if (!copies.isEmpty()) code = flow.rename(code, copies);
        Matcher m = JSX_REF.matcher(code);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(emitStaticJsx(jsx.get(idx))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String replaceJsx(String code, BindingPlan plan, boolean isRoot) {
        if (!copies.isEmpty()) code = flow.rename(code, copies);
        Matcher m = JSX_REF.matcher(code);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            String rep = emitInteractiveJsx(jsx.get(idx), plan, isRoot);
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    // Marks an element whose content is html={...}: the browser runtime never takes island markers in that content for
    // Lyn's own (sanitized HTML keeps data-* attributes and comments)
    private static final String HTML_MARK = "\" data-pe-html=\\\"\\\"\"";

    /**
     * rawHtml(x) between tags becomes _rawChild(x), which keeps Lyn's markers out of x. Not when x has JSX or a rendered
     * component (.html()) in it, whose markers are Lyn's own.
     */
    static String rawChildren(String code) {
        if (!code.contains("rawHtml")) return code;
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < code.length()) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < code.length() && code.charAt(end) != c) end += code.charAt(end) == '\\' ? 2 : 1;
                end = Math.min(code.length(), end + 1);
                sb.append(code, i, end);
                i = end;
                continue;
            }
            int paren = code.startsWith("rawHtml", i) && (i == 0 || !Character.isJavaIdentifierPart(code.charAt(i - 1)))
                ? Analyzer.skipWsAndComments(code, i + 7) : code.length();
            if (paren < code.length() && code.charAt(paren) == '(') {
                String arg = Analyzer.readParens(code, paren, new int[1]);
                sb.append(arg.contains(".html()") || JSX_REF.matcher(arg).find() ? "rawHtml" : "_rawChild");
                i += 7;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private String emitStaticJsx(JsxNode node) {
        if (node instanceof Text) {
            return "rawHtml(" + LynJson.quote(escapeStaticText(((Text) node).text())) + ")";
        }
        if (node instanceof Expr) {
            return "_renderChild(" + at(((Expr) node).line(), true, replaceStaticJsx(rawChildren(((Expr) node).code()))) + ")";
        }
        if (node instanceof Fragment) {
            Fragment fr = (Fragment) node;
            List<String> parts = new ArrayList<>();
            for (JsxNode c : fr.children()) parts.add(emitStaticJsx(c));
            return parts.isEmpty() ? "rawHtml(\"\")" : ("rawHtml(\"\" + " + String.join(" + ", parts) + ")");
        }
        if (node instanceof Element) {
            Element el = (Element) node;
            String permExpr = null;
            List<String> parts = new ArrayList<>();
            parts.add(LynJson.quote("<" + el.tag()));
            String htmlAttr = null;
            String fieldValue = null;
            for (Attr a : el.attrs()) {
                if (a.name().matches("on[A-Z].*")) continue;
                if (a.name().equals("permission")) {
                    if (a.kind().equals("string")) permExpr = LynJson.quote(a.value());
                    else if (a.kind().equals("expr")) permExpr = value(a);
                    continue;
                }
                if (isFieldValue(el, a)) {
                    fieldValue = a.kind().equals("string") ? LynJson.quote(a.value()) : value(a);
                    continue;
                }
                if (a.name().equals("html")) {
                    htmlAttr = a.kind().equals("string") ? LynJson.quote(a.value()) : value(a);
                    parts.add(HTML_MARK);
                    continue;
                }
                if (a.kind().equals("bool")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name())));
                } else if (a.kind().equals("string")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name()) + "=\"" + escapeAttrStatic(a.value()) + "\""));
                } else {
                    parts.add("_renderAttr(" + LynJson.quote(a.name()) + ", " + value(a) + ")");
                }
            }
            parts.add(LynJson.quote(">"));
            if (!VOID_TAGS.contains(el.tag().toLowerCase(Locale.ROOT))) {
                List<String> inner = new ArrayList<>();
                if (htmlAttr != null) inner.add("str(" + htmlAttr + ")");
                else if (fieldValue == null || !el.tag().equalsIgnoreCase("textarea")) for (JsxNode c : el.children()) inner.add(emitStaticJsx(c));
                addContent(parts, el, fieldValue, inner);
                parts.add(LynJson.quote("</" + el.tag() + ">"));
            }
            String rendered = "rawHtml(" + String.join(" + ", parts) + ")";
            return permExpr != null ? ("(isAllowed(str(" + permExpr + ")) ? " + rendered + " : rawHtml(\"\"))") : rendered;
        }
        if (node instanceof Component) {
            return emitComponentCall((Component) node, null, false);
        }
        return "rawHtml(\"\")";
    }

    private String emitInteractiveJsx(JsxNode node, BindingPlan plan, boolean isRoot) {
        if (node instanceof Text) {
            return "rawHtml(" + LynJson.quote(escapeStaticText(((Text) node).text())) + ")";
        }
        if (node instanceof Fragment) {
            Fragment fr = (Fragment) node;
            List<String> parts = new ArrayList<>();
            for (JsxNode c : fr.children()) parts.add(emitInteractiveJsx(c, plan, false));
            return parts.isEmpty() ? "rawHtml(\"\")" : ("rawHtml(\"\" + " + String.join(" + ", parts) + ")");
        }
        if (node instanceof Expr) {
            String code = rawChildren(((Expr) node).code());
            if (flow.stays(code, env)) {
                boolean before = flow.serverPath;
                flow.serverPath = true;
                try {
                    return "_renderChild(" + at(((Expr) node).line(), true, replaceJsx(code, plan, false)) + ")";
                } finally {
                    flow.serverPath = before;
                }
            }
            boolean live = flow.live(code, env);
            if ((live && flow.node(code, env)) || flow.events(code, env)) {
                int bid = ++plan.blockSeq;
                plan.blocks.add(new BlockBind(bid, flow.use(unit, code, env, false)));
                return "rawHtml(" + LynJson.quote("<!--pe:b:" + bid + "-->") + " + _renderChild(" + at(((Expr) node).line(), true, replaceStaticJsx(code)) + ") + " + LynJson.quote("<!--/pe:b:" + bid + "-->") + ")";
            }
            if (live) {
                int tid = ++plan.textSeq;
                plan.texts.add(new TextBind(tid, flow.use(unit, code, env, false)));
                // The end marker keeps the value its own text node: text right after it ("{n} total") is not overwritten
                return "rawHtml(" + LynJson.quote("<!--pe:t:" + tid + "-->") + " + _renderChild(" + at(((Expr) node).line(), true, replaceStaticJsx(code)) + ") + "
                    + LynJson.quote("<!--/pe:t:" + tid + "-->") + ")";
            }
            return "_renderChild(" + at(((Expr) node).line(), true, replaceJsx(code, plan, false)) + ")";
        }
        if (node instanceof Element) {
            Element el = (Element) node;
            String permExpr = null;
            for (Attr a : el.attrs()) {
                if (a.name().equals("permission")) {
                    if (a.kind().equals("string")) permExpr = LynJson.quote(a.value());
                    else if (a.kind().equals("expr")) permExpr = value(a);
                }
            }
            List<String> parts = new ArrayList<>();
            parts.add(LynJson.quote("<" + el.tag()));
            if (isRoot && !plan.rootTagged) {
                plan.rootTagged = true;
                parts.add("\" data-pe-id=\\\"\" + __lynId + \"\\\" data-pe-comp=\\\"" + plan.comp.name + "\\\"\"");
            }

            List<Attr> evAttrs = new ArrayList<>();
            List<Attr> reactAttrs = new ArrayList<>();
            for (Attr a : el.attrs()) {
                if (a.name().equals("permission")) continue;
                if (a.name().matches("on[A-Z].*")) evAttrs.add(a);
                else if (a.kind().equals("expr") && flow.live(a.value(), env) && !flow.stays(a.value(), env)) reactAttrs.add(a);
            }
            if (!evAttrs.isEmpty() || !reactAttrs.isEmpty()) {
                int elId = ++plan.elSeq;
                parts.add(LynJson.quote(" data-pe-e=\"" + elId + "\""));
                for (Attr ea : evAttrs) {
                    String evName = ea.name().substring(2).toLowerCase(Locale.ROOT);
                    plan.events.add(new EventBind(elId, evName, ea.kind().equals("expr") ? flow.use(unit, ea.value(), env, true) : ea.value()));
                }
                for (Attr ra : reactAttrs) {
                    plan.attrs.add(new AttrBind(elId, ra.name(), flow.use(unit, ra.value(), env, false)));
                }
            }

            String htmlAttr = null;
            String fieldValue = null;
            for (Attr a : el.attrs()) {
                if (a.name().equals("permission")) continue;
                if (a.name().matches("on[A-Z].*")) continue;
                if (isFieldValue(el, a)) {
                    fieldValue = a.kind().equals("string") ? LynJson.quote(a.value()) : value(a);
                    continue;
                }
                if (a.name().equals("html")) {
                    htmlAttr = a.kind().equals("string") ? LynJson.quote(a.value()) : value(a);
                    parts.add(HTML_MARK);
                    continue;
                }
                if (a.kind().equals("bool")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name())));
                } else if (a.kind().equals("string")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name()) + "=\"" + escapeAttrStatic(a.value()) + "\""));
                } else {
                    parts.add("_renderAttr(" + LynJson.quote(a.name()) + ", " + value(a) + ")");
                }
            }
            parts.add(LynJson.quote(">"));
            if (!VOID_TAGS.contains(el.tag().toLowerCase(Locale.ROOT))) {
                List<String> inner = new ArrayList<>();
                if (htmlAttr != null) inner.add("str(" + htmlAttr + ")");
                else if (fieldValue == null || !el.tag().equalsIgnoreCase("textarea")) for (JsxNode c : el.children()) inner.add(emitInteractiveJsx(c, plan, false));
                addContent(parts, el, fieldValue, inner);
                parts.add(LynJson.quote("</" + el.tag() + ">"));
            }
            String rendered = "rawHtml(" + String.join(" + ", parts) + ")";
            return permExpr != null ? ("(isAllowed(str(" + permExpr + ")) ? " + rendered + " : rawHtml(\"\"))") : rendered;
        }
        if (node instanceof Component) {
            return emitComponentCall((Component) node, plan, true);
        }
        return "rawHtml(\"\")";
    }

    private String emitComponentCall(Component cp, BindingPlan plan, boolean interactive) {
        String permExpr = null;
        List<String> kv = new ArrayList<>();
        for (Attr a : cp.attrs()) {
            if (a.name().equals("permission")) {
                if (a.kind().equals("string")) permExpr = LynJson.quote(a.value());
                else if (a.kind().equals("expr")) permExpr = value(a);
                continue;
            }
            String k = LynJson.quote(a.name());
            String v = a.kind().equals("bool") ? "Boolean.TRUE"
                : a.kind().equals("string") ? LynJson.quote(a.value())
                : value(a);
            kv.add(k + ", " + v);
        }
        if (!cp.children().isEmpty()) {
            List<String> kids = new ArrayList<>();
            for (JsxNode c : cp.children()) {
                kids.add(interactive ? emitInteractiveJsx(c, plan, false) : emitStaticJsx(c));
            }
            // "" + first: the parts are LynNodes and Strings, which only + of a String joins
            kv.add("\"children\", rawHtml(\"\" + " + String.join(" + ", kids) + ")");
        }
        String rendered = at(cp.line(), false, "renderComponent(" + LynJson.quote(cp.name()) + ", _mapOf(" + String.join(", ", kv) + "))");
        return permExpr != null ? ("(isAllowed(str(" + permExpr + ")) ? " + rendered + " : rawHtml(\"\"))") : rendered;
    }

    private static String[] extractRpcCall(String code) {
        if (code == null) return new String[] { null, null };
        String t = code.trim();
        Matcher m = Pattern.compile("\\A([a-z_][A-Za-z0-9_]*)\\s*\\((.*)\\)\\z", Pattern.DOTALL).matcher(t);
        if (m.matches()) return new String[] { m.group(1), m.group(2).trim() };
        return new String[] { null, null };
    }

    /** What is between an element's tags. A field's value goes there too: a textarea's text, the option a select marks. */
    private static void addContent(List<String> parts, Element el, String fieldValue, List<String> inner) {
        if (fieldValue == null) parts.addAll(inner);
        else if (el.tag().equalsIgnoreCase("textarea")) parts.add("_textareaValue(" + fieldValue + ")");
        else parts.add("_selectOptions(" + fieldValue + ", \"\" + " + (inner.isEmpty() ? "\"\"" : String.join(" + ", inner)) + ")");
    }

    /** HTML has a value only on input, button and the like. */
    private static boolean isFieldValue(Element el, Attr a) {
        return (el.tag().equalsIgnoreCase("textarea") || el.tag().equalsIgnoreCase("select")) && (a.name().equals("value") || a.name().equals("defaultValue"))
            && !a.kind().equals("bool");
    }

    private static String mapAttrName(String name) {
        if ("className".equals(name)) return "class";
        if ("htmlFor".equals(name)) return "for";
        return name;
    }

    private static String escapeStaticText(String text) {
        return text.replaceAll("&(?!#?[A-Za-z0-9]+;)", "&amp;")
                   .replace("<", "&lt;")
                   .replace(">", "&gt;");
    }

    private static String escapeAttrStatic(String text) {
        return escapeStaticText(text).replace("\"", "&quot;");
    }

    private static String defaultForType(String type) {
        String t = type.trim();
        if ("int".equals(t) || "long".equals(t)) return "0";
        if ("double".equals(t) || "float".equals(t)) return "0.0";
        if ("boolean".equals(t)) return "false";
        if ("String".equals(t)) return "\"\"";
        return "null";
    }

    private static String boxedClassExpr(String type) {
        String raw = type.trim();
        int lt = raw.indexOf('<');
        if (lt > 0) raw = raw.substring(0, lt).trim();
        if ("int".equals(raw)) return "Integer.class";
        if ("long".equals(raw)) return "Long.class";
        if ("double".equals(raw)) return "Double.class";
        if ("float".equals(raw)) return "Float.class";
        if ("boolean".equals(raw)) return "Boolean.class";
        return raw + ".class";
    }
}
