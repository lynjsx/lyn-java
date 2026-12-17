package dev.lyn.compiler;

import dev.lyn.compiler.JsxAst.*;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.LynBase;
import dev.lyn.util.Java8;

import java.util.*;
import java.util.regex.*;

/**
 * Compiles Java 8+ reactive expressions, lambdas, event handlers, and inline JSX vnodes
 * into clean, minimal ES2020 JavaScript backed by tree-shaken `__pe.jv.*` helpers.
 */
public final class JavaToJs {
    private static final Set<String> JV_FUNCS = Java8.setOf(
        "truthy", "str", "num", "eq", "ne", "get", "size", "len", "isEmpty",
        "upper", "lower", "trim", "contains", "startsWith", "endsWith", "join", "split",
        "map", "filter", "find", "any", "count", "sort", "reverse", "concat",
        "keys", "values", "min", "max", "sum", "zIndex", "zIndexNext", "zIndexRelease",
        "toInt", "ceilDiv", "range", "slice", "sortBy", "withKey", "without", "fieldErrors",
        "is_allowed", "isAllowed"
    );

    private static final Map<String, String> HTML_ENTITIES = Java8.stringMap(
        "amp", "&", "lt", "<", "gt", ">",
        "quot", "\"", "apos", "'", "nbsp", "\u00A0",
        "rarr", "\u2192", "larr", "\u2190", "times", "\u00D7",
        "mdash", "\u2014", "ndash", "\u2013", "hellip", "\u2026"
    );

    // `new X(...)` in browser code: Java collections become JS arrays/objects, exceptions become Error, and
    // constructors the browser has run as they are. Anything else is a compile error rather than a ReferenceError
    // the first time someone clicks.
    private static final Set<String> NEW_LIST = Java8.setOf("ArrayList", "LinkedList", "Vector", "CopyOnWriteArrayList");
    private static final Set<String> NEW_SET = Java8.setOf("HashSet", "LinkedHashSet", "TreeSet");
    private static final Set<String> NEW_MAP = Java8.setOf("HashMap", "LinkedHashMap", "TreeMap", "ConcurrentHashMap", "Hashtable");
    private static final Set<String> NEW_BROWSER = Java8.setOf(
        "Date", "URL", "URLSearchParams", "RegExp", "Set", "Map", "WeakMap", "WeakSet", "Promise", "FormData",
        "Blob", "File", "FileReader", "Image", "AbortController", "Headers", "Request", "Response", "TextEncoder",
        "TextDecoder", "Intl.NumberFormat", "Intl.DateTimeFormat", "CustomEvent", "Event", "IntersectionObserver",
        "ResizeObserver", "MutationObserver", "BroadcastChannel", "Worker", "WebSocket", "EventSource", "Audio");

    /** Java the browser cannot run, found while translating; FileCompiler reports it at its .lynj line. */
    public static final class UnsupportedCode extends RuntimeException {
        private final String needle;
        public UnsupportedCode(String message, String needle) { super(message); this.needle = needle; }
        /** Source text to locate the problem by, e.g. "new BigDecimal". */
        public String needle() { return needle; }
    }

    private static final Set<String> CALL_SLOTS = Java8.setOf("data", "status", "error", "loading", "progress");
    private static final List<String> PAGE_METHODS = Java8.listOf("title", "head", "redirect", "redirectExternal");
    private static final Set<String> RESERVED_LOOP_NAMES = Java8.setOf("s", "p", "e");
    private static final Set<String> RESERVED_HANDLER_NAMES = Java8.setOf("s", "p");

    private final List<JsxNode> jsxNodes;
    private final Set<String> stateVars;
    private final Map<String, String> derivedVars;
    private final Set<String> propVars;
    private final Map<String, Integer> callVars;
    private final Set<String> serverFns;
    private final Set<String> locals = new HashSet<>();
    private final Map<String, String> localAliases = new HashMap<>();
    private final Set<String> usedJv = new LinkedHashSet<>();
    private final Set<String> usedModules = new LinkedHashSet<>();
    private boolean needsAsync = false;

    public JavaToJs(List<JsxNode> jsxNodes, Set<String> stateVars, Map<String, String> derivedVars,
                    Set<String> propVars, Map<String, Integer> callVars, Set<String> serverFns) {
        this.jsxNodes = jsxNodes;
        this.stateVars = stateVars;
        this.derivedVars = derivedVars;
        this.propVars = propVars;
        this.callVars = callVars;
        this.serverFns = serverFns;
    }

    public Set<String> usedJv() { return usedJv; }
    public Set<String> usedModules() { return usedModules; }

    public static final class HandlerOut {
        private final String code;
        private final boolean isAsync;
        public HandlerOut(String code, boolean isAsync) { this.code = code; this.isAsync = isAsync; }
        public String code() { return code; }
        public boolean isAsync() { return isAsync; }
    }

    /** JS for `new type(args)`, or null when the browser has no equivalent. */
    private String emitNew(String type, List<String> args) {
        String simple = type.substring(type.lastIndexOf('.') + 1);
        String first = args.isEmpty() ? null : emitExpr(args.get(0));
        // A number argument is a Java initial capacity: Array.from(16) and {...16} are empty, as intended
        if (NEW_LIST.contains(simple)) return first == null ? "[]" : "Array.from((" + first + ") || [])";
        if (NEW_SET.contains(simple)) return first == null ? "[]" : "Array.from(new Set(Array.from((" + first + ") || [])))";
        // A copy keeps the map's key order (a JS spread would list integer-like keys first); a TreeMap sorts its keys
        if (NEW_MAP.contains(simple)) {
            if (first == null) return "({})";
            String fn = simple.equals("TreeMap") ? "sortedMap" : "copyMap";
            usedJv.add(fn);
            return "__pe.jv." + fn + "(" + first + ")";
        }
        if (simple.endsWith("Exception") || simple.endsWith("Error") || simple.equals("Throwable")) {
            if (first == null) return "new Error()";
            usedJv.add("str");
            return "new Error(__pe.jv.str(" + first + "))";
        }
        if (NEW_BROWSER.contains(type) || NEW_BROWSER.contains(simple) && type.equals(simple)) {
            List<String> js = new ArrayList<>();
            for (String a : args) js.add(emitExpr(a));
            return "new " + type + "(" + String.join(", ", js) + ")";
        }
        return null;
    }

    /** Emits `(s, p, e) => { ... }` (3-arg signature matching runtime/lyn.js and runtime/blocks.js!). */
    public HandlerOut emitHandler(String rawCode, String defaultParam) {
        String code = rawCode == null ? "" : rawCode.trim();
        boolean prevAsync = needsAsync;
        needsAsync = false;

        List<String> rawParams = new ArrayList<>();
        String bodyRaw = code;
        int arrow = findLambdaArrow(code);
        if (arrow >= 0) {
            String lhs = code.substring(0, arrow).trim();
            String rhs = code.substring(arrow + 2).trim();
            if (lhs.startsWith("(") && lhs.endsWith(")")) lhs = lhs.substring(1, lhs.length() - 1).trim();
            if (!lhs.isEmpty()) {
                for (String part : lhs.split(",")) {
                    String t = part.trim();
                    if (t.isEmpty()) continue;
                    int sp = t.lastIndexOf(' ');
                    rawParams.add(sp >= 0 ? t.substring(sp + 1).trim() : t);
                }
            }
            bodyRaw = rhs;
        }

        Set<String> saved = new HashSet<>(locals);
        Map<String, String> savedAliases = new HashMap<>(localAliases);
        List<String> jsParams = new ArrayList<>();
        if (rawParams.isEmpty()) {
            locals.add(defaultParam);
            localAliases.remove(defaultParam);
            jsParams.add(defaultParam);
        } else {
            for (String pn : rawParams) {
                locals.add(pn);
                if (RESERVED_HANDLER_NAMES.contains(pn)) {
                    String alias = "__hp_" + pn;
                    localAliases.put(pn, alias);
                    jsParams.add(alias);
                } else {
                    localAliases.remove(pn);
                    jsParams.add(pn);
                }
            }
        }
        String bodyJs;
        if (bodyRaw.startsWith("{") && bodyRaw.endsWith("}")) {
            String inner = bodyRaw.substring(1, bodyRaw.length() - 1);
            bodyJs = emitBlockBody(inner, defaultParam.equals("el"));
        } else {
            String exprJs = emitExpr(bodyRaw);
            bodyJs = defaultParam.equals("el") ? ("return " + exprJs + ";") : (exprJs + ";");
        }
        locals.clear();
        locals.addAll(saved);
        localAliases.clear();
        localAliases.putAll(savedAliases);

        boolean wasAsync = needsAsync;
        needsAsync = prevAsync || wasAsync;
        String prefix = wasAsync ? "async " : "";
        return new HandlerOut(prefix + "(s, p, " + String.join(", ", jsParams) + ") => { " + bodyJs + " }", wasAsync);
    }

    public String emitBlockBody(String raw, boolean returnLast) {
        List<String> stmts = Analyzer.splitTopStatements(raw);
        if (stmts.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < stmts.size(); i++) {
            if (i > 0) out.append(' ');
            out.append(emitStmt(stmts.get(i), returnLast && i == stmts.size() - 1));
        }
        return out.toString();
    }

    private String emitStmt(String raw, boolean asReturn) {
        String st = raw.trim();
        if (st.endsWith(";")) st = st.substring(0, st.length() - 1).trim();
        if (st.isEmpty()) return "";

        if (st.equals("return")) return "return;";
        if (st.startsWith("return ") || st.startsWith("return(")) {
            return "return " + emitExpr(st.substring(6).trim()) + ";";
        }

        if (st.startsWith("if") && st.substring(2).trim().startsWith("(")) {
            return emitIfChain(st, asReturn);
        }

        if (st.startsWith("try") && st.substring(3).trim().startsWith("{")) {
            return emitTryCatch(st);
        }

        Matcher vm = Pattern.compile("\\A(?:var|String|int|long|double|boolean|Object|List<[^>]+>|Map<[^>]+>)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(.+)\\z", Pattern.DOTALL).matcher(st);
        if (vm.matches()) {
            String vn = vm.group(1);
            String valJs = emitExpr(vm.group(2));
            locals.add(vn);
            return asReturn ? ("let " + vn + " = " + valJs + "; return " + vn + ";") : ("let " + vn + " = " + valJs + ";");
        }

        String exprJs = emitExpr(st);
        return asReturn ? ("return " + exprJs + ";") : (exprJs + ";");
    }

    private String emitIfChain(String st, boolean asReturn) {
        StringBuilder out = new StringBuilder();
        int pos = 0, len = st.length();
        while (pos < len) {
            pos = Analyzer.skipWsAndComments(st, pos);
            if (pos >= len) break;
            String rest = st.substring(pos);
            if (rest.startsWith("else if")) {
                int pOpen = st.indexOf('(', pos + 7);
                int[] pEnd = new int[1];
                String cond = Analyzer.readParens(st, pOpen, pEnd);
                int bStart = Analyzer.skipWsAndComments(st, pEnd[0]);
                int bEnd = Analyzer.findMatchingBrace(st, bStart);
                usedJv.add("truthy");
                out.append(" else if (__pe.jv.truthy(").append(emitExpr(cond)).append(")) { ")
                   .append(emitBlockBody(st.substring(bStart + 1, bEnd), asReturn)).append(" }");
                pos = bEnd + 1;
            } else if (rest.startsWith("if")) {
                int pOpen = st.indexOf('(', pos + 2);
                int[] pEnd = new int[1];
                String cond = Analyzer.readParens(st, pOpen, pEnd);
                int bStart = Analyzer.skipWsAndComments(st, pEnd[0]);
                usedJv.add("truthy");
                if (bStart < len && st.charAt(bStart) == '{') {
                    int bEnd = Analyzer.findMatchingBrace(st, bStart);
                    out.append("if (__pe.jv.truthy(").append(emitExpr(cond)).append(")) { ")
                       .append(emitBlockBody(st.substring(bStart + 1, bEnd), asReturn)).append(" }");
                    pos = bEnd + 1;
                } else {
                    out.append("if (__pe.jv.truthy(").append(emitExpr(cond)).append(")) { ")
                       .append(emitStmt(st.substring(bStart), asReturn)).append(" }");
                    break;
                }
            } else if (rest.startsWith("else")) {
                int bStart = Analyzer.skipWsAndComments(st, pos + 4);
                int bEnd = Analyzer.findMatchingBrace(st, bStart);
                out.append(" else { ").append(emitBlockBody(st.substring(bStart + 1, bEnd), asReturn)).append(" }");
                pos = bEnd + 1;
            } else {
                break;
            }
        }
        return out.toString();
    }

    private String emitTryCatch(String st) {
        int bStart = st.indexOf('{');
        int bEnd = Analyzer.findMatchingBrace(st, bStart);
        String tryJs = emitBlockBody(st.substring(bStart + 1, bEnd), false);
        int cur = Analyzer.skipWsAndComments(st, bEnd + 1);
        if (cur < st.length() && st.startsWith("catch", cur)) {
            int pOpen = st.indexOf('(', cur + 5);
            int[] pEnd = new int[1];
            String catchSpec = Analyzer.readParens(st, pOpen, pEnd).trim();
            int sp = catchSpec.lastIndexOf(' ');
            String errVar = sp >= 0 ? catchSpec.substring(sp + 1).trim() : "err";
            int cbStart = Analyzer.skipWsAndComments(st, pEnd[0]);
            int cbEnd = Analyzer.findMatchingBrace(st, cbStart);
            Set<String> saved = new HashSet<>(locals);
            locals.add(errVar);
            String catchJs = emitBlockBody(st.substring(cbStart + 1, cbEnd), false);
            locals.clear();
            locals.addAll(saved);
            return "try { " + tryJs + " } catch (" + errVar + ") { " + catchJs + " }";
        }
        return "try { " + tryJs + " } catch (__err) {}";
    }

    public String emitExpr(String raw) {
        String code = raw == null ? "" : raw.trim();
        if (code.isEmpty()) return "null";

        while (code.startsWith("(") && code.endsWith(")") && isBalancedParens(code.substring(1, code.length() - 1))) {
            code = code.substring(1, code.length() - 1).trim();
        }

        Matcher jm = Pattern.compile("\\A__lyn_jsx__\\((\\d+)\\)\\z").matcher(code);
        if (jm.matches()) {
            return emitJsxVnode(jsxNodes.get(Integer.parseInt(jm.group(1))));
        }

        // Assignment binds loosest: `x = c ? a : b` must assign the ternary, not test an assignment
        int asg = findTopLevelAssignment(code);
        if (asg >= 0) {
            int opStart = asg > 0 && "+-*/%".indexOf(code.charAt(asg - 1)) >= 0 ? asg - 1 : asg;
            String lhs = code.substring(0, opStart).trim();
            if (ASSIGN_TARGET.matcher(lhs).matches()) {
                return transpileTokens(lhs) + " " + code.substring(opStart, asg + 1) + " " + emitExpr(code.substring(asg + 1));
            }
        }

        int arrow = findLambdaArrow(code);
        if (arrow >= 0) {
            return emitLambdaExpr(code, arrow);
        }

        String[] tern = splitTernary(code);
        if (tern != null) {
            usedJv.add("truthy");
            return "(__pe.jv.truthy(" + emitExpr(tern[0]) + ") ? (" + emitExpr(tern[1]) + ") : (" + emitExpr(tern[2]) + "))";
        }

        return transpileTokens(code);
    }

    private String emitLambdaExpr(String code, int arrow) {
        String lhs = code.substring(0, arrow).trim();
        String rhs = code.substring(arrow + 2).trim();
        if (lhs.startsWith("(") && lhs.endsWith(")")) lhs = lhs.substring(1, lhs.length() - 1).trim();
        List<String> params = new ArrayList<>();
        if (!lhs.isEmpty()) {
            for (String p : lhs.split(",")) {
                String t = p.trim();
                int sp = t.lastIndexOf(' ');
                params.add(sp >= 0 ? t.substring(sp + 1).trim() : t);
            }
        }
        Set<String> saved = new HashSet<>(locals);
        Map<String, String> savedAliases = new HashMap<>(localAliases);
        List<String> jsParams = new ArrayList<>();
        for (String pn : params) {
            locals.add(pn);
            if (RESERVED_LOOP_NAMES.contains(pn)) {
                String alias = "__lv_" + pn;
                localAliases.put(pn, alias);
                jsParams.add(alias);
            } else {
                localAliases.remove(pn);
                jsParams.add(pn);
            }
        }
        String bodyJs;
        if (rhs.startsWith("{") && rhs.endsWith("}")) {
            bodyJs = "{ " + emitBlockBody(rhs.substring(1, rhs.length() - 1), true) + " }";
        } else {
            bodyJs = "(" + emitExpr(rhs) + ")";
        }
        locals.clear();
        locals.addAll(saved);
        localAliases.clear();
        localAliases.putAll(savedAliases);
        return "(" + String.join(", ", jsParams) + ") => " + bodyJs;
    }

    private String transpileTokens(String code) {
        StringBuilder out = new StringBuilder();
        int len = code.length(), i = 0;

        while (i < len) {
            char c = code.charAt(i);
            if (Character.isWhitespace(c)) { out.append(c); i++; continue; }

            if (code.startsWith("__lyn_jsx__(", i)) {
                int close = code.indexOf(')', i + 12);
                int idx = Integer.parseInt(code.substring(i + 12, close));
                out.append(emitJsxVnode(jsxNodes.get(idx)));
                i = close + 1;
                continue;
            }

            if (c == '"' || c == '\'') {
                int s = i++;
                while (i < len) {
                    char cc = code.charAt(i++);
                    if (cc == '\\' && i < len) { i++; continue; }
                    if (cc == c) break;
                }
                out.append(code, s, i);
                continue;
            }

            if (c == '(') {
                int[] pEnd = new int[1];
                String inner = Analyzer.readParens(code, i, pEnd);
                out.append('(').append(emitExpr(inner)).append(')');
                i = pEnd[0];
                continue;
            }

            // A number literal: Java's suffixes (5L, 1.5d, 2f) and underscores (1_000) go, 0x1F and 0b101 stay, an octal
            // 010 becomes 0o10 (8, which strict-mode JS can't write as 010)
            if (Character.isDigit(c)) {
                int s = i++;
                if (c == '0' && i < len && "xXbB".indexOf(code.charAt(i)) >= 0) {
                    i++;
                    while (i < len && (Character.isLetterOrDigit(code.charAt(i)) || code.charAt(i) == '_')) i++;
                    out.append(code.substring(s, i).replace("_", "").replaceAll("[lL]$", ""));
                    continue;
                }
                while (i < len && (Character.isDigit(code.charAt(i)) || code.charAt(i) == '.' || code.charAt(i) == '_')) i++;
                if (i < len && (code.charAt(i) == 'e' || code.charAt(i) == 'E')) {
                    int j = i + 1;
                    if (j < len && (code.charAt(j) == '+' || code.charAt(j) == '-')) j++;
                    if (j < len && Character.isDigit(code.charAt(j))) {
                        i = j;
                        while (i < len && (Character.isDigit(code.charAt(i)) || code.charAt(i) == '_')) i++;
                    }
                }
                String lit = code.substring(s, i).replace("_", "");
                if (i < len && "lLdDfF".indexOf(code.charAt(i)) >= 0
                    && (i + 1 >= len || !Character.isJavaIdentifierPart(code.charAt(i + 1)))) i++;
                if (lit.matches("0[0-7]+")) lit = "0o" + lit.substring(1);
                out.append(lit);
                continue;
            }

            if (Character.isJavaIdentifierStart(c)) {
                int s = i++;
                while (i < len && Character.isJavaIdentifierPart(code.charAt(i))) i++;
                String word = code.substring(s, i);

                // `new ArrayList<>()` -> `[]`, `new HashMap<>(m)` -> `({ ...(m) })`, `new IllegalStateException(msg)` -> `new Error(msg)`
                if (word.equals("new") && i < len && Character.isWhitespace(code.charAt(i))) {
                    int j = i;
                    while (j < len && Character.isWhitespace(code.charAt(j))) j++;
                    int ts = j;
                    while (j < len && (Character.isJavaIdentifierPart(code.charAt(j)) || code.charAt(j) == '.')) j++;
                    String type = code.substring(ts, j);
                    int afterType = j;
                    while (j < len && Character.isWhitespace(code.charAt(j))) j++;
                    if (j < len && code.charAt(j) == '<') {
                        int depth = 0;
                        for (; j < len; j++) {
                            char g = code.charAt(j);
                            if (g == '<') depth++;
                            else if (g == '>' && --depth == 0) { j++; break; }
                        }
                        while (j < len && Character.isWhitespace(code.charAt(j))) j++;
                    }
                    if (!type.isEmpty() && j < len && code.charAt(j) == '(') {
                        int[] pEnd = new int[1];
                        List<String> args = Analyzer.splitArgs(Analyzer.readParens(code, j, pEnd));
                        String js = emitNew(type, args);
                        if (js != null) {
                            out.append(js);
                            i = pEnd[0];
                            continue;
                        }
                        throw new UnsupportedCode("`new " + type + "(...)` cannot run in the browser. In event handlers and other "
                            + "browser code, use listOf(...) / mapOf(...) and the helpers in docs/browser-stdlib.md, or move "
                            + "this code into a server function.", "new " + type);
                    }
                    out.append(code, s, afterType);
                    i = afterType;
                    continue;
                }

                // `List.of(...)` / `Arrays.asList(...)` / `listOf(...)` -> `[...]`
                if ((word.equals("List") && code.startsWith(".of(", i))
                    || (word.equals("Arrays") && code.startsWith(".asList(", i))) {
                    int openOff = word.equals("List") ? 3 : 7;
                    int[] pEnd = new int[1];
                    String inner = Analyzer.readParens(code, i + openOff, pEnd);
                    List<String> elems = new ArrayList<>();
                    for (String a : Analyzer.splitArgs(inner)) elems.add(emitExpr(a));
                    out.append('[').append(String.join(", ", elems)).append(']');
                    i = pEnd[0];
                    continue;
                }
                if (word.equals("listOf") && i < len && code.charAt(i) == '(') {
                    int[] pEnd = new int[1];
                    String inner = Analyzer.readParens(code, i, pEnd);
                    List<String> elems = new ArrayList<>();
                    for (String a : Analyzer.splitArgs(inner)) elems.add(emitExpr(a));
                    out.append('[').append(String.join(", ", elems)).append(']');
                    i = pEnd[0];
                    continue;
                }

                // `Map.of(k1, v1, ...)` / `mapOf(k1, v1, ...)` -> `({k1: v1, ...})`
                if (word.equals("Map") && code.startsWith(".of(", i)) {
                    int[] pEnd = new int[1];
                    String inner = Analyzer.readParens(code, i + 3, pEnd);
                    out.append(emitMapLiteral(Analyzer.splitArgs(inner)));
                    i = pEnd[0];
                    continue;
                }
                if (word.equals("mapOf") && i < len && code.charAt(i) == '(') {
                    int[] pEnd = new int[1];
                    String inner = Analyzer.readParens(code, i, pEnd);
                    out.append(emitMapLiteral(Analyzer.splitArgs(inner)));
                    i = pEnd[0];
                    continue;
                }

                // `Permissions.allowed(k)` -> `__pe.jv.is_allowed(k)`
                if (word.equals("Permissions") && code.startsWith(".allowed(", i)) {
                    usedJv.add("is_allowed");
                    int[] pEnd = new int[1];
                    String inner = Analyzer.readParens(code, i + 8, pEnd);
                    List<String> args = Analyzer.splitArgs(inner);
                    String kJs = args.isEmpty() ? "\"\"" : emitExpr(args.get(0));
                    out.append("__pe.jv.is_allowed(").append(kJs).append(')');
                    i = pEnd[0];
                    continue;
                }

                // `String.valueOf(x)` -> `__pe.jv.str(x)`
                if (word.equals("String") && code.startsWith(".valueOf(", i)) {
                    usedJv.add("str");
                    int[] pEnd = new int[1];
                    String inner = Analyzer.readParens(code, i + 8, pEnd);
                    out.append("__pe.jv.str(").append(emitExpr(inner)).append(')');
                    i = pEnd[0];
                    continue;
                }

                // `Page.path`, `Page.title(...)`, `Page.head(...)`, `Page.redirect(...)`
                if (word.equals("Page") && i < len && code.charAt(i) == '.') {
                    if (code.startsWith(".path", i)) {
                        usedModules.add("nav");
                        out.append("location.pathname");
                        i += 5;
                        if (code.startsWith("()", i)) i += 2;
                        continue;
                    }
                    for (String pm : PAGE_METHODS) {
                        if (code.startsWith("." + pm + "(", i)) {
                            int[] pEnd = new int[1];
                            String aJs = emitExpr(Analyzer.readParens(code, i + 1 + pm.length(), pEnd));
                            if (pm.equals("title")) out.append("(document.title = ").append(aJs).append(')');
                            else if (pm.equals("head")) out.append("__lyn.head(").append(aJs).append(')');
                            else if (pm.equals("redirectExternal")) { usedModules.add("nav"); out.append("__lyn.navigate(").append(aJs).append(", { replace: true })"); }
                            // Page.redirect stays on this site (as on the server): another origin is refused
                            else { usedModules.add("nav"); out.append("__lyn.navigate(").append(aJs).append(", { replace: true, sameOrigin: true })"); }
                            i = pEnd[0];
                            break;
                        }
                    }
                    continue;
                }

                // `navigate(url, mapOf("shallow", true))`
                if (word.equals("navigate") && i < len && code.charAt(i) == '(') {
                    usedModules.add("nav");
                    int[] pEnd = new int[1];
                    List<String> args = Analyzer.splitArgs(Analyzer.readParens(code, i, pEnd));
                    String urlJs = args.isEmpty() ? "\"\"" : emitExpr(args.get(0));
                    String optsJs = args.size() > 1 ? emitExpr(args.get(1)) : "{}";
                    out.append("__lyn.navigate(").append(urlJs).append(", ").append(optsJs).append(')');
                    i = pEnd[0];
                    continue;
                }

                // `callVar.data` / `callVar.status` / `callVar.progress` / `callVar.run(...)`
                if (callVars.containsKey(word) && i < len && code.charAt(i) == '.') {
                    int callIdx = callVars.get(word);
                    if (code.startsWith(".run(", i)) {
                        usedModules.add("call");
                        needsAsync = true;
                        int[] pEnd = new int[1];
                        List<String> aJs = new ArrayList<>();
                        aJs.add(String.valueOf(callIdx));
                        for (String a : Analyzer.splitArgs(Analyzer.readParens(code, i + 4, pEnd))) aJs.add(emitExpr(a));
                        out.append("await s.__call(").append(String.join(", ", aJs)).append(')');
                        i = pEnd[0];
                        continue;
                    }
                    int ps = i + 1, pe = ps;
                    while (pe < len && Character.isJavaIdentifierPart(code.charAt(pe))) pe++;
                    String slot = code.substring(ps, pe);
                    if (CALL_SLOTS.contains(slot)) {
                        out.append("s.").append(word).append('_').append(slot);
                        i = pe;
                        continue;
                    }
                }

                // Function call `fn(...)`
                int wsAfter = Analyzer.skipWsAndComments(code, i);
                if (wsAfter < len && code.charAt(wsAfter) == '(') {
                    int[] pEnd = new int[1];
                    String inner = Analyzer.readParens(code, wsAfter, pEnd);
                    List<String> aJs = new ArrayList<>();
                    for (String a : Analyzer.splitArgs(inner)) aJs.add(emitExpr(a));

                    if (serverFns.contains(word)) {
                        usedModules.add("server");
                        needsAsync = true;
                        out.append("await __lyn.callServer(").append(LynJson.quote(word)).append(", [")
                           .append(String.join(", ", aJs)).append("])");
                    } else if (word.equals("isAllowed") || word.equals("is_allowed")) {
                        usedJv.add("is_allowed");
                        String kJs = aJs.isEmpty() ? "\"\"" : aJs.get(0);
                        out.append("__pe.jv.is_allowed(").append(kJs).append(')');
                    } else if (JV_FUNCS.contains(word)) {
                        usedJv.add(word);
                        out.append("__pe.jv.").append(word).append('(').append(String.join(", ", aJs)).append(')');
                    } else {
                        out.append(word).append('(').append(String.join(", ", aJs)).append(')');
                    }
                    i = pEnd[0];
                    continue;
                }

                // Variable / member chains
                String ref = resolveVar(word);
                while (i < len && code.charAt(i) == '.') {
                    int ms = i + 1, me = ms;
                    while (me < len && Character.isJavaIdentifierPart(code.charAt(me))) me++;
                    String member = code.substring(ms, me);
                    if (me < len && code.charAt(me) == '(') {
                        int[] pEnd = new int[1];
                        String inner = Analyzer.readParens(code, me, pEnd);
                        List<String> aJs = new ArrayList<>();
                        for (String a : Analyzer.splitArgs(inner)) aJs.add(emitExpr(a));
                        if (member.equals("size") && aJs.isEmpty()) {
                            usedJv.add("size");
                            ref = "__pe.jv.size(" + ref + ")";
                        } else if (member.equals("isEmpty") && aJs.isEmpty()) {
                            usedJv.add("isEmpty");
                            ref = "__pe.jv.isEmpty(" + ref + ")";
                        } else if (member.equals("get") && aJs.size() == 1) {
                            usedJv.add("get");
                            ref = "__pe.jv.get(" + ref + ", " + aJs.get(0) + ")";
                        } else if (member.equals("getMessage") && aJs.isEmpty()) {
                            ref = "(" + ref + " && " + ref + ".message ? " + ref + ".message : String(" + ref + "))";
                        } else if (member.equals("equals") && aJs.size() == 1) {
                            usedJv.add("eq");
                            ref = "__pe.jv.eq(" + ref + ", " + aJs.get(0) + ")";
                        } else {
                            ref = ref + "." + member + "(" + String.join(", ", aJs) + ")";
                        }
                        i = pEnd[0];
                    } else {
                        ref = ref + "." + member;
                        i = me;
                    }
                }
                out.append(ref);
                continue;
            }

            if (code.startsWith("==", i) && !code.startsWith("===", i)) { out.append("==="); i += 2; continue; }
            if (code.startsWith("!=", i) && !code.startsWith("!==", i)) { out.append("!=="); i += 2; continue; }

            out.append(c);
            i++;
        }
        return out.toString();
    }

    /**
     * mapOf(k1, v1, ...) / Map.of(...) as JS. On the server mapOf is a LinkedHashMap with String.valueOf keys, in
     * the order written; a JS object lists integer-like keys ("10", "2") first, ascending. So a plain object literal
     * when every key is a literal that JS keeps in place (most maps), else __pe.php.object([[k, v], ...]), which
     * keeps the order. Literal keys are written as String.valueOf writes them (1 is "1", 1.5 is "1.5", null is
     * "null"); computed ones go through __pe.jv.key(), its browser equivalent.
     */
    private String emitMapLiteral(List<String> args) {
        List<String> keys = new ArrayList<>();
        List<String> values = new ArrayList<>();
        List<String> literal = new ArrayList<>();
        boolean allLiteral = true;
        for (int k = 0; k + 1 < args.size(); k += 2) {
            String lit = literalKey(args.get(k).trim());
            if (lit == null) {
                allLiteral = false;
                usedJv.add("key");
                keys.add("__pe.jv.key(" + emitExpr(args.get(k)) + ")");
            } else {
                literal.add(lit);
                keys.add(LynJson.quote(lit));
            }
            values.add(emitExpr(args.get(k + 1)));
        }
        List<String> pairs = new ArrayList<>();
        if (allLiteral && keptInJsOrder(literal)) {
            for (int k = 0; k < keys.size(); k++) pairs.add(keys.get(k) + ": " + values.get(k));
            return "({" + String.join(", ", pairs) + "})";
        }
        for (int k = 0; k < keys.size(); k++) pairs.add("[" + keys.get(k) + ", " + values.get(k) + "]");
        return "__pe.php.object([" + String.join(", ", pairs) + "])";
    }

    private static final Pattern INT_LITERAL = Pattern.compile("-?(?:0|[1-9][0-9]*)[lL]?");
    private static final Pattern DOUBLE_LITERAL = Pattern.compile("-?(?:[0-9]+\\.[0-9]*|\\.[0-9]+|[0-9]+)(?:[eE][+-]?[0-9]+)?[dDfF]?");
    private static final Pattern JS_INDEX_KEY = Pattern.compile("0|[1-9][0-9]*");

    /** The key a literal gives a mapOf on the server (String.valueOf of it), or null when it isn't a simple literal. */
    static String literalKey(String a) {
        if (a.length() >= 2 && a.charAt(0) == '"' && a.charAt(a.length() - 1) == '"' && a.indexOf('\\') < 0
            && a.indexOf('"', 1) == a.length() - 1) {
            return a.substring(1, a.length() - 1);
        }
        if (a.length() == 3 && a.charAt(0) == '\'' && a.charAt(2) == '\'' && a.charAt(1) != '\\') return a.substring(1, 2);
        if (a.equals("true") || a.equals("false") || a.equals("null")) return a;
        try {
            if (INT_LITERAL.matcher(a).matches()) {
                String digits = a.replaceAll("[lL]$", "");
                return a.length() == digits.length() ? String.valueOf(Integer.parseInt(digits)) : String.valueOf(Long.parseLong(digits));
            }
            if (DOUBLE_LITERAL.matcher(a).matches() && a.matches(".*[.eEdDfF].*")) {
                char last = Character.toLowerCase(a.charAt(a.length() - 1));
                return last == 'f' ? String.valueOf(Float.parseFloat(a)) : String.valueOf(Double.parseDouble(a));
            }
        } catch (NumberFormatException e) {
            return null; // out of int's range without L: javac says so on the server
        }
        return null;
    }

    /** Whether a JS object literal with these keys lists them in this order (and none is "__proto__", which a literal can't hold). */
    static boolean keptInJsOrder(List<String> keys) {
        boolean pastIndex = false;
        long last = -1;
        Set<String> seen = new HashSet<>();
        for (String k : keys) {
            if (k.equals("__proto__")) return false;
            if (!seen.add(k)) continue; // a repeated key keeps its first place, in Java and in JS
            boolean index = JS_INDEX_KEY.matcher(k).matches() && (k.length() < 10 || Long.parseLong(k) < 4294967295L);
            if (index) {
                long n = Long.parseLong(k);
                if (pastIndex || n <= last) return false;
                last = n;
            } else {
                pastIndex = true;
            }
        }
        return true;
    }

    private String resolveVar(String word) {
        if (word.equals("true") || word.equals("false") || word.equals("null")) return word;
        if (localAliases.containsKey(word)) return localAliases.get(word);
        if (locals.contains(word)) return word;
        if (stateVars.contains(word)) return "s." + word;
        // computed once per update (and again after a state change) however many bindings read it: see __pe.d
        if (derivedVars.containsKey(word)) return "__pe.d(s, " + LynJson.quote(word) + ", () => (" + emitExpr(derivedVars.get(word)) + "))";
        if (propVars.contains(word)) return "p." + word;
        return word;
    }

    public String emitJsxVnode(JsxNode node) {
        usedModules.add("blocks");
        if (node instanceof Text) {
            return LynJson.quote(decodeEntities(((Text) node).text()));
        }
        if (node instanceof Expr) {
            return emitExpr(((Expr) node).code());
        }
        if (node instanceof Fragment) {
            Fragment fr = (Fragment) node;
            List<String> kids = new ArrayList<>();
            for (JsxNode c : fr.children()) kids.add(emitJsxVnode(c));
            return "__pe.frag(" + String.join(", ", kids) + ")";
        }
        if (node instanceof Element) {
            Element el = (Element) node;
            String permJs = null;
            List<String> pairs = new ArrayList<>();
            for (Attr a : el.attrs()) {
                if (a.name().equals("permission")) {
                    if (a.kind().equals("string")) permJs = LynJson.quote(a.value());
                    else if (a.kind().equals("expr")) permJs = emitExpr(a.value());
                    continue;
                }
                String k = LynJson.quote(a.name());
                String v;
                if (a.name().matches("on[A-Z].*")) {
                    v = a.kind().equals("expr")
                        ? emitHandler(a.value(), a.name().equals("onMount") ? "el" : "e").code()
                        : "null";
                } else if (a.kind().equals("string")) {
                    v = LynJson.quote(a.value());
                } else if (a.kind().equals("bool")) {
                    // <a download>: the server writes no value, and true would be the value "true"
                    v = LynBase._isBooleanAttr(a.name()) ? "true" : "\"\"";
                } else {
                    v = emitExpr(a.value());
                }
                pairs.add(k + ": " + v);
            }
            String attrsJs = pairs.isEmpty() ? "null" : ("{ " + String.join(", ", pairs) + " }");
            List<String> args = new ArrayList<>();
            args.add(LynJson.quote(el.tag()));
            args.add(attrsJs);
            for (JsxNode c : el.children()) args.add(emitJsxVnode(c));
            String vnode = "__pe.h(" + String.join(", ", args) + ")";
            if (permJs != null) {
                usedJv.add("is_allowed");
                return "(__pe.jv.is_allowed(" + permJs + ") ? " + vnode + " : null)";
            }
            return vnode;
        }
        if (node instanceof Component) {
            Component cp = (Component) node;
            usedModules.add("components");
            String permJs = null;
            List<String> pairs = new ArrayList<>();
            for (Attr a : cp.attrs()) {
                if (a.name().equals("permission")) {
                    if (a.kind().equals("string")) permJs = LynJson.quote(a.value());
                    else if (a.kind().equals("expr")) permJs = emitExpr(a.value());
                    continue;
                }
                String k = LynJson.quote(a.name());
                String v = a.kind().equals("string") ? LynJson.quote(a.value())
                    : a.kind().equals("bool") ? "true"
                    : (a.name().matches("on[A-Z].*") ? emitHandler(a.value(), "e").code() : emitExpr(a.value()));
                pairs.add(k + ": " + v);
            }
            if (!cp.children().isEmpty()) {
                List<String> kids = new ArrayList<>();
                for (JsxNode c : cp.children()) kids.add(emitJsxVnode(c));
                pairs.add("\"children\": __pe.frag(" + String.join(", ", kids) + ")");
            }
            String vnode = "__pe.comp(" + LynJson.quote(cp.name()) + ", { " + String.join(", ", pairs) + " })";
            if (permJs != null) {
                usedJv.add("is_allowed");
                return "(__pe.jv.is_allowed(" + permJs + ") ? " + vnode + " : null)";
            }
            return vnode;
        }
        return "null";
    }

    private static String decodeEntities(String s) {
        String out = s;
        Matcher mNum = Pattern.compile("&#(\\d+);").matcher(out);
        StringBuffer sb = new StringBuffer();
        while (mNum.find()) mNum.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(mNum.group(1)))));
        mNum.appendTail(sb);
        out = sb.toString();

        Matcher mHex = Pattern.compile("&#x([0-9a-fA-F]+);").matcher(out);
        sb = new StringBuffer();
        while (mHex.find()) mHex.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(mHex.group(1), 16))));
        mHex.appendTail(sb);
        out = sb.toString();

        Matcher mNamed = Pattern.compile("&([A-Za-z]+);").matcher(out);
        sb = new StringBuffer();
        while (mNamed.find()) {
            String rep = HTML_ENTITIES.get(mNamed.group(1));
            mNamed.appendReplacement(sb, Matcher.quoteReplacement(rep != null ? rep : mNamed.group(0)));
        }
        mNamed.appendTail(sb);
        return sb.toString();
    }

    /** A variable, field chain or indexed element: what may stand left of `=` (`x`, `a.b`, `xs[i]`). */
    private static final Pattern ASSIGN_TARGET = Pattern.compile("\\A[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*|\\[[^\\]]*\\])*\\z");

    /** Index of the first `=` at depth 0 that assigns (not `==`, `!=`, `<=`, `>=` or `->`), or -1. */
    private static int findTopLevelAssignment(String code) {
        int pd = 0, bd = 0, sd = 0;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                i++;
                while (i < code.length() && code.charAt(i) != c) { if (code.charAt(i) == '\\') i++; i++; }
                continue;
            }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (c == '=' && pd == 0 && bd == 0 && sd == 0) {
                char prev = i > 0 ? code.charAt(i - 1) : ' ';
                char next = i + 1 < code.length() ? code.charAt(i + 1) : ' ';
                if (next == '=') { i++; continue; }
                if (prev == '=' || prev == '!' || prev == '<' || prev == '>') continue;
                return i;
            } else if (pd == 0 && bd == 0 && sd == 0 && (c == '?' || (c == '-' && i + 1 < code.length() && code.charAt(i + 1) == '>'))) {
                return -1; // a ternary or lambda comes first: any `=` after it belongs to an operand
            }
        }
        return -1;
    }

    private static int findLambdaArrow(String code) {
        int pd = 0, bd = 0, sd = 0;
        for (int i = 0; i + 1 < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                i++;
                while (i < code.length() && code.charAt(i) != c) { if (code.charAt(i) == '\\') i++; i++; }
                continue;
            }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (c == '-' && code.charAt(i + 1) == '>' && pd == 0 && bd == 0 && sd == 0) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isBalancedParens(String s) {
        int d = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') {
                i++;
                while (i < s.length() && s.charAt(i) != c) { if (s.charAt(i) == '\\') i++; i++; }
                continue;
            }
            if (c == '(') d++;
            else if (c == ')') { d--; if (d < 0) return false; }
        }
        return d == 0;
    }

    private static String[] splitTernary(String code) {
        int pd = 0, bd = 0, sd = 0, qPos = -1, td = 0;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                i++;
                while (i < code.length() && code.charAt(i) != c) { if (code.charAt(i) == '\\') i++; i++; }
                continue;
            }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (pd == 0 && bd == 0 && sd == 0) {
                if (c == '?') {
                    if (qPos < 0) qPos = i;
                    td++;
                } else if (c == ':' && qPos >= 0) {
                    td--;
                    if (td == 0) {
                        return new String[] {
                            code.substring(0, qPos),
                            code.substring(qPos + 1, i),
                            code.substring(i + 1)
                        };
                    }
                }
            }
        }
        return null;
    }
}
