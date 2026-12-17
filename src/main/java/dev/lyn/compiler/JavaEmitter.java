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
    private static final Pattern JSX_REF = Pattern.compile("__lyn_jsx__\\((\\d+)\\)");
    private static final List<String> CALL_SLOT_NAMES = Java8.listOf("data", "status", "error", "loading", "progress", "errorData", "code");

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

        public BindingPlan(CompDef comp) {
            this.comp = comp;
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
            for (DerivedVar dv : comp.derivedVars) derivedVars.put(dv.name(), dv.exprCode());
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
    private final List<JsxNode> jsx;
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
        mark(sb, fn.bodyLine, true);
        sb.append(body).append("\n    }\n");
    }

    private void emitComponent(StringBuilder sb, CompDef comp, BindingPlan plan) {
        boolean interactive = comp.isInteractive;
        Set<String> reactive = new HashSet<>(plan.stateVars);
        reactive.addAll(plan.derivedVars.keySet());
        reactive.addAll(plan.callVars.keySet());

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
        }

        Pattern pVar = Pattern.compile("\\A((?:var|[A-Za-z_][A-Za-z0-9_.<>?,\\[\\]\\s]*?))\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(.+)\\z", Pattern.DOTALL);

        StringBuilder bodyBuf = sb; // statements go straight into sb so each can be mapped to its source line
        Map<String, String> plainLocals = new LinkedHashMap<>(); // name -> initializer, of the body's other locals
        for (int i = 0; i < comp.stmts.size(); i++) {
            String s = comp.stmts.get(i).trim();
            if (s.isEmpty()) continue;
            int stmtLine = i < comp.stmtLines.size() ? comp.stmtLines.get(i) : comp.line;
            mark(sb, stmtLine, false);
            String noSemi = s.endsWith(";") ? s.substring(0, s.length() - 1).trim() : s;

            if (noSemi.startsWith("return ") || noSemi.startsWith("return(")) {
                String retExpr = noSemi.substring(6).trim();
                String compiledRet = replaceJsx(retExpr, plan, reactive, interactive, true);
                if (interactive) {
                    emitStatePopulators(bodyBuf, comp);
                    for (String local : browserLocals(plan, plainLocals)) {
                        bodyBuf.append("        __lynState.put(").append(LynJson.quote(local)).append(", ").append(local).append(");\n");
                    }
                    bodyBuf.append("        String __html = _renderChild(").append(compiledRet).append(");\n");
                    if (!plan.rootTagged) {
                        bodyBuf.append("        __html = \"<div data-pe-id=\\\"\" + __lynId + \"\\\" data-pe-comp=\\\"").append(comp.name).append("\\\">\" + __html + \"</div>\";\n");
                    }
                    bodyBuf.append("        if (__ctx != null) {\n");
                    bodyBuf.append("            Map<String, Object> __pMap = new LinkedHashMap<String, Object>();\n");
                    for (Param p : comp.params) {
                        if (!p.name().equals("children")) {
                            bodyBuf.append("            __pMap.put(").append(LynJson.quote(p.name())).append(", ").append(p.name()).append(");\n");
                        }
                    }
                    bodyBuf.append("            __ctx.registerIsland(__lynId, ").append(LynJson.quote(comp.name))
                           .append(", __lynState, __pMap, __lynLive, __metaModules(").append(LynJson.quote(comp.name))
                           .append("), __metaJv(").append(LynJson.quote(comp.name)).append("));\n");
                    bodyBuf.append("        }\n");
                    bodyBuf.append("        return rawHtml(__html);\n");
                } else {
                    bodyBuf.append("        return rawHtml(_renderChild(").append(compiledRet).append("));\n");
                }
                continue;
            }

            Matcher vm = pVar.matcher(noSemi);
            if (vm.matches()) {
                String declType = vm.group(1).trim();
                String vn = vm.group(2).trim();
                String rhs = vm.group(3).trim();

                if (Analyzer.isWholeCall(rhs, "state")) {
                    String init = replaceStaticJsx(Analyzer.extractCallArgs(rhs));
                    if (init.isEmpty()) init = "null";
                    String resolvedType = declType.equals("var") ? inferJava8Type(init) : declType;
                    bodyBuf.append("        ").append(resolvedType).append(' ').append(vn).append(" = (").append(init).append(");\n");
                    continue;
                }
                if (Analyzer.isWholeCall(rhs, "context")) {
                    List<String> args = Analyzer.splitArgs(Analyzer.extractCallArgs(rhs));
                    String k = args.get(0);
                    String def = args.size() > 1 ? args.get(1) : "null";
                    String resolvedType = declType.equals("var") ? inferJava8Type(def) : declType;
                    bodyBuf.append("        ").append(resolvedType).append(' ').append(vn)
                           .append(" = _contextGet(").append(k).append(", ").append(def).append(");\n");
                    continue;
                }
                if (Analyzer.isWholeCall(rhs, "live")) {
                    List<String> args = Analyzer.splitArgs(Analyzer.extractCallArgs(rhs));
                    String chCode = args.size() >= 2 ? args.get(0) : null;
                    String initCode = args.size() >= 2 ? args.get(1) : args.get(0);
                    String[] rpcInfo = extractRpcCall(initCode);
                    String chExpr = chCode != null ? chCode : (rpcInfo[0] != null ? LynJson.quote(rpcInfo[0]) : LynJson.quote(vn));
                    String rpcLit = rpcInfo[0] != null ? LynJson.quote(rpcInfo[0]) : "null";
                    String argsList = (rpcInfo[1] != null && !Java8.isBlank(rpcInfo[1])) ? ("Java8.listOf(" + rpcInfo[1] + ")") : "Collections.emptyList()";
                    String resolvedType = declType.equals("var") ? inferJava8LiveType(initCode, rpcInfo[0]) : declType;
                    bodyBuf.append("        ").append(resolvedType).append(' ').append(vn).append(" = (").append(initCode).append(");\n");
                    if (interactive) {
                        bodyBuf.append("        __lynLive.put(").append(LynJson.quote(vn)).append(", _liveSpec(")
                               .append(chExpr).append(", ").append(rpcLit).append(", ").append(argsList).append("));\n");
                    }
                    continue;
                }
                if (Analyzer.isWholeCall(rhs, "call")) {
                    bodyBuf.append("        LynCall ").append(vn).append(" = new LynCall();\n");
                    continue;
                }
                if (!plan.derivedVars.containsKey(vn)) plainLocals.put(vn, rhs);
                if (declType.equals("var")) {
                    String resolvedType = inferJava8Type(rhs);
                    String compiledRhs = replaceStaticJsx(rhs);
                    bodyBuf.append("        ").append(resolvedType).append(' ').append(vn).append(" = ").append(compiledRhs).append(";\n");
                    continue;
                }
            }

            String compiled = replaceStaticJsx(s);
            if (!compiled.endsWith(";") && !compiled.endsWith("}")) compiled += ";";
            mark(sb, stmtLine, true); // copied as written: a multi-line statement keeps its line structure
            bodyBuf.append("        ").append(compiled).append('\n');
        }

        mark(sb, comp.line, false);
        sb.append("    }\n");
    }

    /**
     * The component's plain locals (not state, not derived from it) that its browser code reads: the browser gets the
     * value the server computed, in the island's state (a local holding JSX is computed in the browser instead).
     * Without this, `List<String> ids = loadIds();` read in a handler or a reactive block is a ReferenceError there.
     */
    private List<String> browserLocals(BindingPlan plan, Map<String, String> plainLocals) {
        List<String> code = new ArrayList<>();
        for (EventBind ev : plan.events) code.add(ev.code());
        for (TextBind tx : plan.texts) code.add(tx.code());
        for (AttrBind at : plan.attrs) code.add(at.code());
        for (BlockBind bl : plan.blocks) code.add(bl.code());
        code.addAll(plan.derivedVars.values());
        for (PageBinding pb : plan.comp.pageBindings) code.add(pb.exprCode());
        for (CallSpec cs : plan.comp.callSpecs) {
            code.add(cs.targetCode());
            code.addAll(cs.options().values());
        }
        // Handlers and blocks can hold JSX, whose own expressions read locals too
        List<String> expanded = new ArrayList<>();
        for (String c : code) expandJsxCode(c, expanded, 0);

        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : plainLocals.entrySet()) {
            String name = e.getKey();
            if (plan.stateVars.contains(name) || plan.propVars.contains(name) || plan.callVars.containsKey(name)) continue;
            Set<String> one = Collections.singleton(name);
            boolean read = false;
            for (String c : expanded) if (Analyzer.readsAny(c, one)) { read = true; break; }
            if (!read) continue;
            if (JSX_REF.matcher(e.getValue()).find()) {
                plan.derivedVars.put(name, e.getValue());
            } else {
                plan.stateVars.add(name);
                out.add(name);
            }
        }
        return out;
    }

    private void expandJsxCode(String code, List<String> out, int depth) {
        out.add(code);
        if (depth > 50) return;
        Matcher m = JSX_REF.matcher(code);
        while (m.find()) collectJsxCode(jsx.get(Integer.parseInt(m.group(1))), out, depth + 1);
    }

    private void collectJsxCode(JsxNode node, List<String> out, int depth) {
        if (node instanceof Element) {
            for (Attr a : ((Element) node).attrs()) if (a.kind().equals("expr")) expandJsxCode(a.value(), out, depth);
            for (JsxNode c : ((Element) node).children()) collectJsxCode(c, out, depth);
        } else if (node instanceof Component) {
            for (Attr a : ((Component) node).attrs()) if (a.kind().equals("expr")) expandJsxCode(a.value(), out, depth);
            for (JsxNode c : ((Component) node).children()) collectJsxCode(c, out, depth);
        } else if (node instanceof Fragment) {
            for (JsxNode c : ((Fragment) node).children()) collectJsxCode(c, out, depth);
        } else if (node instanceof Expr) {
            expandJsxCode(((Expr) node).code(), out, depth);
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

    private void emitStatePopulators(StringBuilder out, CompDef comp) {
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
    }

    private String replaceStaticJsx(String code) {
        Matcher m = JSX_REF.matcher(code);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(emitStaticJsx(jsx.get(idx))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String replaceJsx(String code, BindingPlan plan, Set<String> reactive, boolean interactive, boolean isRoot) {
        Matcher m = JSX_REF.matcher(code);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            String rep = interactive
                ? emitInteractiveJsx(jsx.get(idx), plan, reactive, isRoot)
                : emitStaticJsx(jsx.get(idx));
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
            return "_renderChild(" + replaceStaticJsx(rawChildren(((Expr) node).code())) + ")";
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
            String textareaValue = null;
            for (Attr a : el.attrs()) {
                if (a.name().matches("on[A-Z].*")) continue;
                if (a.name().equals("permission")) {
                    if (a.kind().equals("string")) permExpr = LynJson.quote(a.value());
                    else if (a.kind().equals("expr")) permExpr = replaceStaticJsx(a.value());
                    continue;
                }
                if (isTextareaValue(el, a)) {
                    textareaValue = a.kind().equals("string") ? LynJson.quote(a.value()) : replaceStaticJsx(a.value());
                    continue;
                }
                if (a.name().equals("html")) {
                    htmlAttr = a.kind().equals("string") ? LynJson.quote(a.value()) : replaceStaticJsx(a.value());
                    parts.add(HTML_MARK);
                    continue;
                }
                if (a.kind().equals("bool")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name())));
                } else if (a.kind().equals("string")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name()) + "=\"" + escapeAttrStatic(a.value()) + "\""));
                } else {
                    parts.add("_renderAttr(" + LynJson.quote(a.name()) + ", " + replaceStaticJsx(a.value()) + ")");
                }
            }
            parts.add(LynJson.quote(">"));
            if (!VOID_TAGS.contains(el.tag().toLowerCase(Locale.ROOT))) {
                if (textareaValue != null) {
                    parts.add("_textareaValue(" + textareaValue + ")");
                } else if (htmlAttr != null) {
                    parts.add("str(" + htmlAttr + ")");
                } else {
                    for (JsxNode c : el.children()) parts.add(emitStaticJsx(c));
                }
                parts.add(LynJson.quote("</" + el.tag() + ">"));
            }
            String rendered = "rawHtml(" + String.join(" + ", parts) + ")";
            return permExpr != null ? ("(isAllowed(str(" + permExpr + ")) ? " + rendered + " : rawHtml(\"\"))") : rendered;
        }
        if (node instanceof Component) {
            return emitComponentCall((Component) node, null, null, false);
        }
        return "rawHtml(\"\")";
    }

    private String emitInteractiveJsx(JsxNode node, BindingPlan plan, Set<String> reactive, boolean isRoot) {
        if (node instanceof Text) {
            return "rawHtml(" + LynJson.quote(escapeStaticText(((Text) node).text())) + ")";
        }
        if (node instanceof Fragment) {
            Fragment fr = (Fragment) node;
            List<String> parts = new ArrayList<>();
            for (JsxNode c : fr.children()) parts.add(emitInteractiveJsx(c, plan, reactive, false));
            return parts.isEmpty() ? "rawHtml(\"\")" : ("rawHtml(\"\" + " + String.join(" + ", parts) + ")");
        }
        if (node instanceof Expr) {
            String code = rawChildren(((Expr) node).code());
            boolean hasJsx = JSX_REF.matcher(code).find();
            boolean isReact = exprReactive(code, reactive);
            if (hasJsx) {
                if (isReact || exprHasEvents(code)) {
                    int bid = ++plan.blockSeq;
                    plan.blocks.add(new BlockBind(bid, code));
                    return "rawHtml(" + LynJson.quote("<!--pe:b:" + bid + "-->") + " + _renderChild(" + replaceStaticJsx(code) + ") + " + LynJson.quote("<!--/pe:b:" + bid + "-->") + ")";
                }
                return "_renderChild(" + replaceJsx(code, plan, reactive, true, false) + ")";
            }
            if (isReact) {
                int tid = ++plan.textSeq;
                plan.texts.add(new TextBind(tid, code));
                // The end marker keeps the value its own text node: text right after it ("{n} total") is not overwritten
                return "rawHtml(" + LynJson.quote("<!--pe:t:" + tid + "-->") + " + _renderChild(" + code + ") + "
                    + LynJson.quote("<!--/pe:t:" + tid + "-->") + ")";
            }
            return "_renderChild(" + code + ")";
        }
        if (node instanceof Element) {
            Element el = (Element) node;
            String permExpr = null;
            for (Attr a : el.attrs()) {
                if (a.name().equals("permission")) {
                    if (a.kind().equals("string")) permExpr = LynJson.quote(a.value());
                    else if (a.kind().equals("expr")) permExpr = replaceStaticJsx(a.value());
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
                else if (a.kind().equals("expr") && exprReactive(a.value(), reactive)) reactAttrs.add(a);
            }
            if (!evAttrs.isEmpty() || !reactAttrs.isEmpty()) {
                int elId = ++plan.elSeq;
                parts.add(LynJson.quote(" data-pe-e=\"" + elId + "\""));
                for (Attr ea : evAttrs) {
                    String evName = ea.name().substring(2).toLowerCase(Locale.ROOT);
                    plan.events.add(new EventBind(elId, evName, ea.value()));
                }
                for (Attr ra : reactAttrs) {
                    plan.attrs.add(new AttrBind(elId, ra.name(), ra.value()));
                }
            }

            String htmlAttr = null;
            String textareaValue = null;
            for (Attr a : el.attrs()) {
                if (a.name().equals("permission")) continue;
                if (a.name().matches("on[A-Z].*")) continue;
                if (isTextareaValue(el, a)) {
                    textareaValue = a.kind().equals("string") ? LynJson.quote(a.value()) : replaceStaticJsx(a.value());
                    continue;
                }
                if (a.name().equals("html")) {
                    htmlAttr = a.kind().equals("string") ? LynJson.quote(a.value()) : replaceStaticJsx(a.value());
                    parts.add(HTML_MARK);
                    continue;
                }
                if (a.kind().equals("bool")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name())));
                } else if (a.kind().equals("string")) {
                    parts.add(LynJson.quote(" " + mapAttrName(a.name()) + "=\"" + escapeAttrStatic(a.value()) + "\""));
                } else {
                    parts.add("_renderAttr(" + LynJson.quote(a.name()) + ", " + replaceStaticJsx(a.value()) + ")");
                }
            }
            parts.add(LynJson.quote(">"));
            if (!VOID_TAGS.contains(el.tag().toLowerCase(Locale.ROOT))) {
                if (textareaValue != null) {
                    parts.add("_textareaValue(" + textareaValue + ")");
                } else if (htmlAttr != null) {
                    parts.add("str(" + htmlAttr + ")");
                } else {
                    for (JsxNode c : el.children()) parts.add(emitInteractiveJsx(c, plan, reactive, false));
                }
                parts.add(LynJson.quote("</" + el.tag() + ">"));
            }
            String rendered = "rawHtml(" + String.join(" + ", parts) + ")";
            return permExpr != null ? ("(isAllowed(str(" + permExpr + ")) ? " + rendered + " : rawHtml(\"\"))") : rendered;
        }
        if (node instanceof Component) {
            return emitComponentCall((Component) node, plan, reactive, true);
        }
        return "rawHtml(\"\")";
    }

    private String emitComponentCall(Component cp, BindingPlan plan, Set<String> reactive, boolean interactive) {
        String permExpr = null;
        List<String> kv = new ArrayList<>();
        for (Attr a : cp.attrs()) {
            if (a.name().equals("permission")) {
                if (a.kind().equals("string")) permExpr = LynJson.quote(a.value());
                else if (a.kind().equals("expr")) permExpr = replaceStaticJsx(a.value());
                continue;
            }
            String k = LynJson.quote(a.name());
            String v = a.kind().equals("bool") ? "Boolean.TRUE"
                : a.kind().equals("string") ? LynJson.quote(a.value())
                : replaceStaticJsx(a.value());
            kv.add(k + ", " + v);
        }
        if (!cp.children().isEmpty()) {
            List<String> kids = new ArrayList<>();
            for (JsxNode c : cp.children()) {
                kids.add(interactive ? emitInteractiveJsx(c, plan, reactive, false) : emitStaticJsx(c));
            }
            // "" + first: the parts are LynNodes and Strings, which only + of a String joins
            kv.add("\"children\", rawHtml(\"\" + " + String.join(" + ", kids) + ")");
        }
        String rendered = "renderComponent(" + LynJson.quote(cp.name()) + ", _mapOf(" + String.join(", ", kv) + "))";
        return permExpr != null ? ("(isAllowed(str(" + permExpr + ")) ? " + rendered + " : rawHtml(\"\"))") : rendered;
    }

    private boolean exprReactive(String code, Set<String> reactive) {
        if (code.contains("Page.path") || code.contains("isAllowed(") || code.contains("is_allowed(") || code.contains("Permissions.allowed(")) return true;
        if (Analyzer.readsAny(code, reactive)) return true;
        Matcher m = JSX_REF.matcher(code);
        while (m.find()) {
            if (jsxReactive(jsx.get(Integer.parseInt(m.group(1))), reactive)) return true;
        }
        return false;
    }

    private boolean jsxReactive(JsxNode node, Set<String> reactive) {
        if (node instanceof Element) {
            Element el = (Element) node;
            for (Attr a : el.attrs()) if (a.kind().equals("expr") && exprReactive(a.value(), reactive)) return true;
            for (JsxNode c : el.children()) if (jsxReactive(c, reactive)) return true;
        } else if (node instanceof Component) {
            Component cp = (Component) node;
            for (Attr a : cp.attrs()) if (a.kind().equals("expr") && exprReactive(a.value(), reactive)) return true;
            for (JsxNode c : cp.children()) if (jsxReactive(c, reactive)) return true;
        } else if (node instanceof Fragment) {
            for (JsxNode c : ((Fragment) node).children()) if (jsxReactive(c, reactive)) return true;
        } else if (node instanceof Expr) {
            return exprReactive(((Expr) node).code(), reactive);
        }
        return false;
    }

    private boolean exprHasEvents(String code) {
        Matcher m = JSX_REF.matcher(code);
        while (m.find()) {
            if (jsxHasEvents(jsx.get(Integer.parseInt(m.group(1))))) return true;
        }
        return false;
    }

    private boolean jsxHasEvents(JsxNode node) {
        if (node instanceof Element) {
            Element el = (Element) node;
            for (Attr a : el.attrs()) if (a.name().matches("on[A-Z].*")) return true;
            for (JsxNode c : el.children()) if (jsxHasEvents(c)) return true;
        } else if (node instanceof Component) {
            Component cp = (Component) node;
            for (Attr a : cp.attrs()) if (a.name().matches("on[A-Z].*")) return true;
            for (JsxNode c : cp.children()) if (jsxHasEvents(c)) return true;
        } else if (node instanceof Fragment) {
            for (JsxNode c : ((Fragment) node).children()) if (jsxHasEvents(c)) return true;
        } else if (node instanceof Expr) {
            return exprHasEvents(((Expr) node).code());
        }
        return false;
    }

    private static String[] extractRpcCall(String code) {
        if (code == null) return new String[] { null, null };
        String t = code.trim();
        Matcher m = Pattern.compile("\\A([a-z_][A-Za-z0-9_]*)\\s*\\((.*)\\)\\z", Pattern.DOTALL).matcher(t);
        if (m.matches()) return new String[] { m.group(1), m.group(2).trim() };
        return new String[] { null, null };
    }

    /** A textarea shows its content, not a value attribute: <textarea value={x}> renders x between its tags. */
    private static boolean isTextareaValue(Element el, Attr a) {
        return el.tag().equalsIgnoreCase("textarea") && (a.name().equals("value") || a.name().equals("defaultValue"))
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
