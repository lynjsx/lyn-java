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
        private final int line;
        public UnsupportedCode(String message, String needle) { this(message, needle, 0); }
        UnsupportedCode(String message, String needle, int line) { super(message); this.needle = needle; this.line = line; }
        /** The line to look for it from (0: the component's). */
        int line() { return line; }
        /** Source text to locate the problem by, e.g. "new BigDecimal". */
        public String needle() { return needle; }
    }

    private static final Set<String> CALL_SLOTS = Java8.setOf("data", "status", "error", "loading", "progress", "errorData", "code");
    private static final List<String> PAGE_METHODS = Java8.listOf("title", "head", "redirect", "redirectExternal");

    /**
     * Local names the browser code can't use as they are: JavaScript's reserved words, and names the generated code
     * uses itself (a handler is (s, p, e) => ..., Page.title writes document.title, ...). A user's local, parameter or
     * catch variable with one of these names gets another name in the JavaScript.
     */
    static final Set<String> RESERVED_LOCAL_NAMES = Java8.setOf(
        "s", "p", "e", "el", "arguments", "await", "async", "delete", "eval", "export", "function", "in", "let", "of",
        "typeof", "with", "yield", "debugger", "undefined", "NaN", "Infinity", "globalThis", "window", "document",
        "location", "history", "console", "performance", "Math", "JSON", "Object", "Array", "String", "Number", "Error",
        "Date", "Promise", "Symbol", "__pe", "__lyn", "__err", "__args");
    private static final Set<String> RESERVED_LOOP_NAMES = RESERVED_LOCAL_NAMES;
    private static final Set<String> RESERVED_HANDLER_NAMES = without(RESERVED_LOCAL_NAMES, "e");

    private static Set<String> without(Set<String> set, String name) {
        Set<String> out = new HashSet<>(set);
        out.remove(name);
        return Collections.unmodifiableSet(out);
    }

    /** Java words that can't stand in an expression the browser runs. */
    /** Words a declaration may start with (JAVA_EXPR_WORDS has them too: in an expression they are an error). */
    private static final Set<String> PRIMITIVE_TYPES = Java8.setOf(
        "int", "long", "double", "float", "short", "byte", "char", "boolean", "var");

    private static final Set<String> JAVA_EXPR_WORDS = Java8.setOf(
        "int", "long", "double", "float", "short", "byte", "char", "boolean", "void", "final", "static", "class",
        "interface", "enum", "abstract", "synchronized", "volatile", "transient", "native", "strictfp", "throws",
        "implements", "extends", "package", "import", "goto", "const", "case", "default", "do", "while", "for", "if",
        "else", "try", "catch", "finally", "throw", "return", "break", "continue", "assert", "var", "record", "yield");

    /**
     * What browser code may name besides its own locals, state, props and helpers: the browser's globals. A name
     * that is none of these (a Java class, a field, a local the browser never got) is a compile error, not a
     * ReferenceError at the first click.
     */
    private static final Set<String> BROWSER_GLOBALS = Java8.setOf(
        "window", "document", "location", "history", "navigator", "console", "localStorage", "sessionStorage", "globalThis",
        "fetch", "alert", "confirm", "prompt", "setTimeout", "setInterval", "clearTimeout", "clearInterval",
        "requestAnimationFrame", "cancelAnimationFrame", "queueMicrotask", "structuredClone", "encodeURIComponent",
        "decodeURIComponent", "encodeURI", "decodeURI", "parseInt", "parseFloat", "isNaN", "isFinite", "crypto",
        "performance", "screen", "scrollTo", "scrollBy", "scrollX", "scrollY", "innerWidth", "innerHeight",
        "getComputedStyle", "matchMedia", "open", "print", "btoa", "atob", "undefined", "NaN", "Infinity", "__lyn", "__pe",
        "JSON", "Date", "Object", "Array", "Number", "Promise", "Intl", "URL", "URLSearchParams", "Symbol", "Reflect",
        "RegExp", "Error", "BigInt", "Notification", "CSS", "HTMLElement", "Element", "Node", "Event", "CustomEvent",
        "KeyboardEvent", "MouseEvent", "FormData", "Blob", "File", "FileReader", "Image", "Audio", "AbortController",
        "Headers", "Request", "Response", "TextEncoder", "TextDecoder", "IntersectionObserver", "ResizeObserver",
        "MutationObserver", "BroadcastChannel", "Worker", "WebSocket", "EventSource", "DOMParser", "WeakMap", "WeakSet");

    /** LynBase helpers that have no browser version: calling one in browser code is a compile error. */
    private static final Set<String> SERVER_ONLY_HELPERS = Java8.setOf(
        "validate", "rawHtml", "renderComponent", "env", "dispatchJob", "jobProgress", "emitEvent", "liveNotify", "stringMap",
        "state", "context", "live", "call");

    /** Java methods whose browser version is __pe.jv.call(receiver, name, ...): it runs the Java method for strings,
     *  lists, maps, numbers and booleans, and the object's own method for anything else (an element, a URLSearchParams). */
    private static final Set<String> JAVA_METHODS = Java8.setOf(
        "length", "contains", "containsKey", "containsValue", "indexOf", "lastIndexOf", "add", "addAll", "remove",
        "removeIf", "put", "putAll", "putIfAbsent", "getOrDefault", "set", "clear", "keySet", "values", "entrySet",
        "subList", "trim", "strip", "isBlank", "replace", "replaceAll", "replaceFirst", "matches", "split", "toCharArray",
        "charAt", "substring", "startsWith", "endsWith", "toUpperCase", "toLowerCase", "equalsIgnoreCase", "compareTo",
        "compareToIgnoreCase", "concat", "repeat", "toString", "intValue", "longValue", "doubleValue", "floatValue",
        "booleanValue", "hashCode", "sort", "forEach");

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
    /** Server functions this browser code calls: only these are reachable on /_lyn/rpc. */
    private final Set<String> serverCalls = new TreeSet<>();
    private boolean needsAsync = false;
    /** Names must be known (see BROWSER_GLOBALS): set for the code of a component, off for loose expressions. */
    private boolean strictNames = false;
    /** Whether serverFns holds every server function of the project, so an unknown call is an error. */
    private boolean allFunctionsKnown = false;
    /** File-level `static final` constants: name -> initializer, inlined where browser code reads them. */
    private Map<String, String> constants = Collections.emptyMap();
    private Map<String, String> rawNames = Collections.emptyMap();
    private Map<String, Object[]> derivedHints = Collections.emptyMap();
    /** Computed values are written where they are read. When that gets out of hand (each reads others), they are functions: name -> code. */
    private static final int MAX_EXPANSIONS = 1000;
    private int expansions = 0;
    private Map<String, String> shared;
    static final class TooManyExpansions extends RuntimeException {
        TooManyExpansions() { super(null, null, false, false); }
    }
    JavaToJs share() { shared = new LinkedHashMap<>(); return this; }
    /** The declaration of the functions the code made so far calls ("" for none). */
    String sharedCode() {
        if (shared == null || shared.isEmpty()) return "";
        List<String> fns = new ArrayList<>();
        for (Map.Entry<String, String> e : shared.entrySet()) fns.add(LynJson.quote(e.getKey()) + ": (s, p) => " + e.getValue());
        return "const __d = { " + String.join(", ", fns) + " }; ";
    }
    private final Set<String> expandingConstants = new HashSet<>();
    /** > 0 while translating an event handler (where server functions can be awaited). */
    private int handlerDepth = 0;
    /** > 0 inside a lambda: a server call there would be an await in a function that isn't async. */
    private int lambdaDepth = 0;

    public JavaToJs(List<JsxNode> jsxNodes, Set<String> stateVars, Map<String, String> derivedVars,
                    Set<String> propVars, Map<String, Integer> callVars, Set<String> serverFns) {
        this.jsxNodes = jsxNodes;
        this.stateVars = stateVars;
        this.derivedVars = derivedVars;
        this.propVars = propVars;
        this.callVars = callVars;
        this.serverFns = new HashSet<>(serverFns != null ? serverFns : Collections.<String>emptySet());
    }

    /** Component code: every name browser code reads must be one the browser has (see BROWSER_GLOBALS). */
    public JavaToJs strict(Set<String> projectServerFns, Map<String, String> fileConstants) {
        this.strictNames = true;
        this.allFunctionsKnown = projectServerFns != null;
        if (projectServerFns != null) this.serverFns.addAll(projectServerFns);
        this.constants = fileConstants != null ? fileConstants : Collections.<String, String>emptyMap();
        return this;
    }

    /** names: the JavaScript of names the compiler made up; hints: what to say when a derived value can't run in the browser. */
    JavaToJs with(Map<String, String> names, Map<String, Object[]> hints) {
        this.rawNames = names;
        this.derivedHints = hints;
        return this;
    }

    public Set<String> usedJv() { return usedJv; }
    public Set<String> usedModules() { return usedModules; }
    public Set<String> serverCalls() { return serverCalls; }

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
        if (NEW_SET.contains(simple)) {
            if (first == null) return "[]";
            String set = "Array.from(new Set(Array.from((" + first + ") || [])))";
            if (!simple.equals("TreeSet")) return set;
            usedJv.add("sort"); // a TreeSet is in its elements' natural order
            return "__pe.jv.sort(" + set + ")";
        }
        // A copy keeps the map's key order (a JS spread would list integer-like keys first); a TreeMap sorts its keys
        if (NEW_MAP.contains(simple)) {
            if (first == null) return "({})";
            String fn = simple.equals("TreeMap") ? "sortedMap" : "copyMap";
            usedJv.add(fn);
            return "__pe.jv." + fn + "(" + first + ")";
        }
        if (simple.endsWith("Exception") || simple.endsWith("Error") || simple.equals("Throwable")) {
            // An Error that knows its Java type, so a catch clause for another type lets it through
            usedJv.add("exc");
            return "__pe.jv.exc(" + LynJson.quote(simple) + (first == null ? "" : ", " + first) + ")";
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
        return emitHandler(rawCode, defaultParam, false);
    }

    /**
     * A handler's JavaScript. With returnValue (a call() callback: its value is the call's data), a lambda whose body
     * is an expression returns it, as Java's lambda does.
     */
    public HandlerOut emitHandler(String rawCode, String defaultParam, boolean returnValue) {
        return emitHandler(rawCode, defaultParam, returnValue, null);
    }

    /** The handlers translated so far, when their statements are marked for a source map (null: they aren't). */
    private List<int[]> markedHandlers;
    JavaToJs markLines() { markedHandlers = new ArrayList<>(); return this; }
    List<int[]> markedHandlers() { return markedHandlers; }

    /** at: where the handler stands in the source, {from, to, line} (null: not known). */
    HandlerOut emitHandler(String rawCode, String defaultParam, boolean returnValue, int[] at) {
        boolean marks = markedHandlers != null && at != null;
        if (marks) markedHandlers.add(at);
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
        int savedLambdaDepth = lambdaDepth;
        handlerDepth++;
        lambdaDepth = 0;
        try {
            if (bodyRaw.startsWith("{") && bodyRaw.endsWith("}")) {
                String inner = bodyRaw.substring(1, bodyRaw.length() - 1);
                if (marks) inner = JsSourceMap.mark(inner, at[2] + JsSourceMap.newlines(code, code.length() - bodyRaw.length()));
                bodyJs = emitBlockBody(inner, defaultParam.equals("el"));
            } else {
                String exprJs = emitExpr(bodyRaw);
                bodyJs = defaultParam.equals("el") || returnValue ? ("return " + exprJs + ";") : (exprJs + ";");
                if (marks) bodyJs = JsSourceMap.lineMark(at[2] + JsSourceMap.newlines(code, code.length() - bodyRaw.length())) + bodyJs;
            }
            if (marks) bodyJs += "\n";
        } finally {
            handlerDepth--;
            lambdaDepth = savedLambdaDepth;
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

    // ---------------------------------------------------------------------------------------------------------------
    // Statements. Handler bodies and block lambdas are Java statements: each is translated on its own (declarations of
    // any type, if/else, for, for-each, while, do/while, switch, try/catch/finally, labels, break/continue, throw,
    // return), and what has no JavaScript equivalent is an UnsupportedCode, which the compiler reports at its line.

    public String emitBlockBody(String raw, boolean returnLast) {
        String code = raw == null ? "" : raw;
        Set<String> savedLocals = new HashSet<>(locals);
        Map<String, String> savedAliases = new HashMap<>(localAliases);
        try {
            List<String> stmts = new ArrayList<>();
            int pos = 0, len = code.length();
            while (true) {
                pos = Analyzer.skipWsAndComments(code, pos);
                if (pos >= len) break;
                int end = stmtEnd(code, pos);
                if (end <= pos) end = len;
                stmts.add(code.substring(pos, end));
                pos = end;
            }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < stmts.size(); i++) {
                String js = emitStmt(stmts.get(i), returnLast && i == stmts.size() - 1);
                if (js.isEmpty()) continue;
                if (out.length() > 0) out.append(' ');
                out.append(js);
            }
            return out.toString();
        } finally {
            locals.clear();
            locals.addAll(savedLocals);
            localAliases.clear();
            localAliases.putAll(savedAliases);
        }
    }

    private static final Set<String> NO_BROWSER_STATEMENTS = Java8.setOf(
        "synchronized", "assert", "class", "interface", "enum", "record", "yield", "goto", "const", "static", "abstract",
        "native", "transient", "volatile", "strictfp", "import", "package");

    private String emitStmt(String raw, boolean asReturn) {
        if (JsSourceMap.isMark(raw)) return JsSourceMap.translated(raw);
        String st = stripComments(raw).trim();
        while (st.endsWith(";")) st = st.substring(0, st.length() - 1).trim();
        if (st.isEmpty()) return "";
        if (st.charAt(0) == '{') {
            int close = Analyzer.findMatchingBrace(st, 0);
            if (close < 0) throw unsupported("an unclosed `{` block", st);
            return "{ " + emitBlockBody(st.substring(1, close), asReturn) + " }";
        }
        String kw = leadingWord(st);

        switch (kw) {
            case "return": {
                String rest = st.substring(6).trim();
                return rest.isEmpty() ? "return;" : "return " + emitExpr(rest) + ";";
            }
            case "if": return emitIf(st, asReturn);
            case "while": {
                int[] pEnd = new int[1];
                String cond = parensAfter(st, 5, pEnd, "while");
                return "while (" + cond(cond) + ") " + blockify(st.substring(pEnd[0]), false);
            }
            case "do": {
                int bodyStart = Analyzer.skipWsAndComments(st, 2);
                int bodyEnd = stmtEnd(st, bodyStart);
                String body = st.substring(bodyStart, bodyEnd);
                int w = Analyzer.skipWsAndComments(st, bodyEnd);
                if (!"while".equals(leadingWord(st.substring(w)))) throw unsupported("`do` without its `while (...)`", st);
                int[] pEnd = new int[1];
                String cond = parensAfter(st, w + 5, pEnd, "do ... while");
                return "do " + blockify(body, false) + " while (" + cond(cond) + ");";
            }
            case "for": return emitFor(st);
            case "switch": return emitSwitch(st);
            case "try": return emitTry(st);
            case "throw": return "throw " + emitExpr(st.substring(5).trim()) + ";";
            case "break":
            case "continue": {
                String label = st.substring(kw.length()).trim();
                if (label.isEmpty()) return kw + ";";
                if (!label.matches("[A-Za-z_$][A-Za-z0-9_$]*")) throw unsupported("`" + kw + " " + label + "`", st);
                return kw + " " + label + ";";
            }
            case "else":
                throw unsupported("an `else` without its `if` (a statement between them?)", "else");
            case "case":
            case "default":
                throw unsupported("`" + kw + "` outside a switch", kw);
            case "catch":
            case "finally":
                throw unsupported("`" + kw + "` without its `try`", kw);
            default:
                break;
        }
        if (NO_BROWSER_STATEMENTS.contains(kw)) {
            throw unsupported("`" + kw + "` statements", kw);
        }

        // A labeled statement: `outer: for (...) { ... break outer; }`
        Matcher lm = LABEL.matcher(st);
        if (lm.lookingAt() && !kw.equals("default")) {
            return lm.group(1) + ": " + emitStmt(st.substring(lm.end()), asReturn);
        }

        Decl decl = parseDecl(st, false);
        if (decl != null) {
            String js = emitDecl(decl);
            if (asReturn && decl.names.size() == 1 && decl.inits.get(0) != null) {
                return js + " return " + resolveVar(decl.names.get(0)) + ";";
            }
            return js;
        }

        String exprJs = emitExpr(st);
        return asReturn ? ("return " + exprJs + ";") : (exprJs + ";");
    }

    private String emitIf(String st, boolean asReturn) {
        int[] pEnd = new int[1];
        String cond = parensAfter(st, 2, pEnd, "if");
        int bodyStart = Analyzer.skipWsAndComments(st, pEnd[0]);
        int bodyEnd = stmtEnd(st, bodyStart);
        StringBuilder out = new StringBuilder("if (").append(cond(cond)).append(") ")
            .append(blockify(st.substring(bodyStart, bodyEnd), asReturn));
        int e = Analyzer.skipWsAndComments(st, bodyEnd);
        if (e < st.length()) {
            if (!"else".equals(leadingWord(st.substring(e)))) throw unsupported("code after an if statement", st.substring(e).trim());
            String rest = st.substring(e + 4).trim();
            out.append(" else ").append("if".equals(leadingWord(rest)) ? emitStmt(rest, asReturn) : blockify(rest, asReturn));
        }
        return out.toString();
    }

    /** A loop or if body as a JS block: `{ ... }` translated as it is, a single statement wrapped in braces. */
    private String blockify(String body, boolean asReturn) {
        String b = body.trim();
        if (b.startsWith("{")) {
            int close = Analyzer.findMatchingBrace(b, 0);
            if (close >= 0 && Analyzer.skipWsAndComments(b, close + 1) >= b.length()) return emitStmt(b, asReturn);
        }
        String js = emitStmt(b, asReturn);
        return "{ " + js + " }";
    }

    private String cond(String javaCond) {
        usedJv.add("truthy");
        return "__pe.jv.truthy(" + emitExpr(javaCond) + ")";
    }

    private String emitFor(String st) {
        int[] pEnd = new int[1];
        String header = parensAfter(st, 3, pEnd, "for");
        String body = st.substring(pEnd[0]);
        Set<String> savedLocals = new HashSet<>(locals);
        Map<String, String> savedAliases = new HashMap<>(localAliases);
        try {
            List<String> parts = splitTopLevel(header, ';');
            if (parts.size() == 1) {
                // for (Type x : items)
                int colon = topLevelColon(header);
                if (colon < 0) throw unsupported("this `for (...)` header", "for");
                Decl d = parseDecl(header.substring(0, colon).trim(), true);
                if (d == null || d.names.size() != 1) throw unsupported("this for-each variable", header.substring(0, colon).trim());
                String iterJs = emitExpr(header.substring(colon + 1));
                String name = declareLocal(d.names.get(0));
                return "for (let " + name + " of " + iterJs + ") " + blockify(body, false);
            }
            if (parts.size() != 3) throw unsupported("this `for (...)` header", "for");
            String init = parts.get(0).trim();
            String initJs = "";
            if (!init.isEmpty()) {
                Decl d = parseDecl(init, false);
                if (d != null) {
                    initJs = emitDecl(d);
                    initJs = initJs.substring(0, initJs.length() - 1); // without its ';'
                } else {
                    List<String> exprs = new ArrayList<>();
                    for (String e : splitTopLevel(init, ',')) exprs.add(emitExpr(e));
                    initJs = String.join(", ", exprs);
                }
            }
            String test = parts.get(1).trim();
            String testJs = test.isEmpty() ? "" : cond(test);
            List<String> updates = new ArrayList<>();
            for (String u : splitTopLevel(parts.get(2), ',')) if (!u.trim().isEmpty()) updates.add(emitExpr(u));
            return "for (" + initJs + "; " + testJs + "; " + String.join(", ", updates) + ") " + blockify(body, false);
        } finally {
            locals.clear();
            locals.addAll(savedLocals);
            localAliases.clear();
            localAliases.putAll(savedAliases);
        }
    }

    private String emitSwitch(String st) {
        int[] pEnd = new int[1];
        String subject = parensAfter(st, 6, pEnd, "switch");
        int open = Analyzer.skipWsAndComments(st, pEnd[0]);
        if (open >= st.length() || st.charAt(open) != '{') throw unsupported("this switch statement", "switch");
        int close = Analyzer.findMatchingBrace(st, open);
        if (close < 0) throw unsupported("an unclosed switch", "switch");
        String body = st.substring(open + 1, close);
        StringBuilder out = new StringBuilder("switch (").append(emitExpr(subject)).append(") {");
        Set<String> savedLocals = new HashSet<>(locals);
        Map<String, String> savedAliases = new HashMap<>(localAliases);
        try {
            int pos = 0, len = body.length();
            while (true) {
                pos = Analyzer.skipWsAndComments(body, pos);
                if (pos >= len) break;
                String word = leadingWord(body.substring(pos));
                if (word.equals("case") || word.equals("default")) {
                    int labelStart = pos + word.length();
                    int[] arrow = new int[1];
                    int colon = caseLabelEnd(body, labelStart, arrow);
                    if (colon < 0) throw unsupported("this case label", body.substring(pos, Math.min(len, pos + 30)).trim());
                    if (word.equals("default")) {
                        out.append(" default:");
                    } else {
                        for (String label : splitTopLevel(body.substring(labelStart, colon), ',')) {
                            out.append(" case ").append(emitExpr(label)).append(':');
                        }
                    }
                    pos = colon + (arrow[0] == 1 ? 2 : 1);
                    if (arrow[0] == 1) {
                        // case X -> statement; (no fall-through)
                        int s0 = Analyzer.skipWsAndComments(body, pos);
                        int s1 = stmtEnd(body, s0);
                        out.append(" { ").append(emitStmt(body.substring(s0, s1), false)).append(" break; }");
                        pos = s1;
                    }
                    continue;
                }
                int end = stmtEnd(body, pos);
                if (end <= pos) end = len;
                String js = emitStmt(body.substring(pos, end), false);
                if (!js.isEmpty()) out.append(' ').append(js);
                pos = end;
            }
        } finally {
            locals.clear();
            locals.addAll(savedLocals);
            localAliases.clear();
            localAliases.putAll(savedAliases);
        }
        return out.append(" }").toString();
    }

    /** Where a case label ends: its ':' (arrow[0] = 0) or its '->' (arrow[0] = 1), at depth 0; -1 if neither. */
    static int caseLabelEnd(String s, int from, int[] arrow) {
        int pd = 0, bd = 0, sd = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { i = skipQuoted(s, i) - 1; continue; }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (pd == 0 && bd == 0 && sd == 0) {
                if (c == '-' && i + 1 < s.length() && s.charAt(i + 1) == '>') { arrow[0] = 1; return i; }
                if (c == ':' && !(i + 1 < s.length() && s.charAt(i + 1) == ':')) { arrow[0] = 0; return i; }
            }
        }
        return -1;
    }

    /** Java exception types every catch clause of that type takes, whatever was thrown. */
    private static final Set<String> CATCH_ALL = Java8.setOf("Throwable", "Exception", "RuntimeException", "Error");

    private String emitTry(String st) {
        int pos = Analyzer.skipWsAndComments(st, 3);
        if (pos < st.length() && st.charAt(pos) == '(') throw unsupported("try-with-resources", "try (");
        if (pos >= st.length() || st.charAt(pos) != '{') throw unsupported("this try statement", "try");
        int tryEnd = Analyzer.findMatchingBrace(st, pos);
        String tryJs = emitBlockBody(st.substring(pos + 1, tryEnd), false);
        pos = Analyzer.skipWsAndComments(st, tryEnd + 1);

        List<String[]> clauses = new ArrayList<>(); // {types joined by |, name, body}
        String finallyBody = null;
        while (pos < st.length()) {
            String word = leadingWord(st.substring(pos));
            if (word.equals("catch")) {
                int[] pEnd = new int[1];
                String spec = parensAfter(st, pos + 5, pEnd, "catch").trim();
                int sp = Math.max(spec.lastIndexOf(' '), spec.lastIndexOf('|'));
                String name = sp >= 0 ? spec.substring(sp + 1).trim() : spec;
                String types = sp >= 0 ? spec.substring(0, sp).replaceAll("\\bfinal\\b", "").trim() : "Exception";
                int bStart = Analyzer.skipWsAndComments(st, pEnd[0]);
                int bEnd = Analyzer.findMatchingBrace(st, bStart);
                if (bStart >= st.length() || st.charAt(bStart) != '{' || bEnd < 0) throw unsupported("this catch clause", "catch");
                clauses.add(new String[] { types, name, st.substring(bStart + 1, bEnd) });
                pos = Analyzer.skipWsAndComments(st, bEnd + 1);
            } else if (word.equals("finally")) {
                int bStart = Analyzer.skipWsAndComments(st, pos + 7);
                int bEnd = Analyzer.findMatchingBrace(st, bStart);
                if (bStart >= st.length() || st.charAt(bStart) != '{' || bEnd < 0) throw unsupported("this finally clause", "finally");
                finallyBody = st.substring(bStart + 1, bEnd);
                pos = Analyzer.skipWsAndComments(st, bEnd + 1);
            } else {
                throw unsupported("code after a try statement", st.substring(pos).trim());
            }
        }

        StringBuilder out = new StringBuilder("try { ").append(tryJs).append(" }");
        if (clauses.size() == 1 && isCatchAll(clauses.get(0)[0])) {
            String[] c = clauses.get(0);
            out.append(" catch (").append(catchVar(c[1])).append(") { ").append(catchBody(c[1], c[2])).append(" }");
        } else if (!clauses.isEmpty()) {
            // Several clauses (or one for a narrower type): the first whose type the error is takes it, as in Java
            usedJv.add("caught");
            out.append(" catch (__err) { ");
            for (int k = 0; k < clauses.size(); k++) {
                String[] c = clauses.get(k);
                List<String> types = new ArrayList<>();
                for (String t : c[0].split("\\|")) types.add(LynJson.quote(simpleType(t.trim())));
                out.append(k == 0 ? "" : " else ").append("if (__pe.jv.caught(__err, [").append(String.join(", ", types)).append("])) { ")
                   .append("let ").append(catchVar(c[1])).append(" = __err; ").append(catchBody(c[1], c[2])).append(" }");
            }
            out.append(" else { throw __err; } }");
        } else if (finallyBody == null) {
            out.append(" catch (__err) {}");
        }
        if (finallyBody != null) out.append(" finally { ").append(emitBlockBody(finallyBody, false)).append(" }");
        return out.toString();
    }

    private static boolean isCatchAll(String types) {
        for (String t : types.split("\\|")) if (CATCH_ALL.contains(simpleType(t.trim()))) return true;
        return false;
    }

    private static String simpleType(String t) {
        return t.substring(t.lastIndexOf('.') + 1);
    }

    private String catchVar(String name) {
        return RESERVED_LOCAL_NAMES.contains(name) ? "__l_" + name : name;
    }

    private String catchBody(String name, String body) {
        Set<String> savedLocals = new HashSet<>(locals);
        Map<String, String> savedAliases = new HashMap<>(localAliases);
        try {
            declareLocal(name);
            return emitBlockBody(body, false);
        } finally {
            locals.clear();
            locals.addAll(savedLocals);
            localAliases.clear();
            localAliases.putAll(savedAliases);
        }
    }

    /** A local variable declaration: `final List<Map<String, Object>> a = x, b;` */
    static final class Decl {
        String type;
        int nameAt;                                   // where the first name starts
        final List<String> names = new ArrayList<>();
        final List<String> inits = new ArrayList<>(); // null: none
    }

    private static final Pattern DECLARATOR = Pattern.compile("\\A\\s*[A-Za-z_$][\\w$]*\\s*(?:\\[\\s*\\]\\s*)*(?:=(?!=).*)?\\z", Pattern.DOTALL);

    /** `a = 1, m = new HashMap<String, Object>()` in its two parts: the comma between type arguments isn't one. */
    static List<String> declarators(String code) {
        List<String> out = new ArrayList<>();
        for (String part : splitTopLevel(code, ',')) {
            if (out.isEmpty() || DECLARATOR.matcher(part).matches()) out.add(part);
            else out.set(out.size() - 1, out.get(out.size() - 1) + "," + part);
        }
        return out;
    }

    static final Pattern LABEL = Pattern.compile("([A-Za-z_$][A-Za-z0-9_$]*)\\s*:(?!:)");
    private static final Set<String> PRIMITIVES = Java8.setOf("int", "long", "double", "float", "short", "byte", "char", "boolean");

    /** The declaration st is, or null when it is no declaration. headerOnly: a for-each variable (no initializer). */
    static Decl parseDecl(String st, boolean headerOnly) {
        int i = 0, len = st.length();
        while (true) {
            i = Analyzer.skipWsAndComments(st, i);
            if (st.startsWith("final", i) && i + 5 < len && Character.isWhitespace(st.charAt(i + 5))) { i += 5; continue; }
            if (i < len && st.charAt(i) == '@') { // an annotation: @SuppressWarnings("unchecked")
                int j = i + 1;
                while (j < len && (Character.isJavaIdentifierPart(st.charAt(j)) || st.charAt(j) == '.')) j++;
                j = Analyzer.skipWsAndComments(st, j);
                if (j < len && st.charAt(j) == '(') j = Analyzer.findMatchingDelim(st, j, '(', ')') + 1;
                if (j <= i) return null;
                i = j;
                continue;
            }
            break;
        }
        int typeEnd = typeEnd(st, i);
        if (typeEnd < 0) return null;
        String type = st.substring(i, typeEnd).trim();
        if (type.isEmpty() || (JAVA_EXPR_WORDS.contains(type) && !PRIMITIVE_TYPES.contains(type))) return null;
        int n = Analyzer.skipWsAndComments(st, typeEnd);
        if (n >= len || !Character.isJavaIdentifierStart(st.charAt(n))) return null;
        int ne = n;
        while (ne < len && Character.isJavaIdentifierPart(st.charAt(ne))) ne++;
        int after = Analyzer.skipWsAndComments(st, ne);
        while (after + 1 < len && st.charAt(after) == '[' && st.charAt(after + 1) == ']') after = Analyzer.skipWsAndComments(st, after + 2);
        if (after < len && "=,;".indexOf(st.charAt(after)) < 0) return null;
        if (headerOnly) {
            if (after < len) return null;
            Decl d = new Decl();
            d.type = type;
            d.names.add(st.substring(n, ne));
            d.inits.add(null);
            return d;
        }
        Decl d = new Decl();
        d.type = type;
        d.nameAt = n;
        for (String part : declarators(st.substring(n))) {
            String p = part.trim();
            int eq = topLevelAssign(p);
            String lhs = (eq < 0 ? p : p.substring(0, eq)).replaceAll("\\[\\s*\\]", "").trim();
            if (!lhs.matches("[A-Za-z_$][A-Za-z0-9_$]*")) return null;
            d.names.add(lhs);
            d.inits.add(eq < 0 ? null : p.substring(eq + 1).trim());
        }
        return d.names.isEmpty() ? null : d;
    }

    private String emitDecl(Decl d) {
        List<String> parts = new ArrayList<>();
        for (int k = 0; k < d.names.size(); k++) {
            String init = d.inits.get(k);
            // The initializer first: in `int s = s + 1` the right side still sees the outer s
            String initJs = init == null ? null : (init.startsWith("{") ? arrayInit(init) : emitExpr(init));
            String name = declareLocal(d.names.get(k));
            parts.add(initJs == null ? name : name + " = " + initJs);
        }
        return "let " + String.join(", ", parts) + ";";
    }

    /** `{1, 2, {3}}` (an array initializer) as `[1, 2, [3]]`. */
    private String arrayInit(String init) {
        int close = Analyzer.findMatchingBrace(init, 0);
        String inner = init.substring(1, close < 0 ? init.length() : close);
        List<String> items = new ArrayList<>();
        for (String it : splitTopLevel(inner, ',')) {
            String t = it.trim();
            if (t.isEmpty()) continue;
            items.add(t.startsWith("{") ? arrayInit(t) : emitExpr(t));
        }
        return "[" + String.join(", ", items) + "]";
    }

    /**
     * Declares a browser local and returns its JS name. A name JavaScript reserves, or one the generated code uses
     * itself (the handler's s, p, e, document for Page.title, ...), gets another name, so it never collides.
     */
    private String declareLocal(String name) {
        locals.add(name);
        if (RESERVED_LOCAL_NAMES.contains(name)) {
            String alias = "__l_" + name;
            localAliases.put(name, alias);
            return alias;
        }
        localAliases.remove(name);
        return name;
    }

    /** End (exclusive) of the Java statement that starts at pos. */
    static int stmtEnd(String s, int pos) {
        int len = s.length();
        pos = Analyzer.skipWsAndComments(s, pos);
        if (pos >= len) return len;
        char c = s.charAt(pos);
        if (c == '{') {
            int close = Analyzer.findMatchingBrace(s, pos);
            return close < 0 ? len : close + 1;
        }
        if (c == ';') return pos + 1;
        String w = leadingWord(s.substring(pos, Math.min(len, pos + 16)));
        switch (w) {
            case "if": {
                int p = parenEnd(s, pos + 2);
                if (p < 0) return len;
                int body = stmtEnd(s, p);
                int e = Analyzer.skipWsAndComments(s, body);
                if (e < len && "else".equals(leadingWord(s.substring(e, Math.min(len, e + 8))))) return stmtEnd(s, e + 4);
                return body;
            }
            case "while":
            case "for":
            case "synchronized": {
                int p = parenEnd(s, pos + w.length());
                return p < 0 ? len : stmtEnd(s, p);
            }
            case "switch": {
                int p = parenEnd(s, pos + 6);
                if (p < 0) return len;
                int b = Analyzer.skipWsAndComments(s, p);
                if (b < len && s.charAt(b) == '{') {
                    int close = Analyzer.findMatchingBrace(s, b);
                    return close < 0 ? len : close + 1;
                }
                return exprStmtEnd(s, pos);
            }
            case "do": {
                int body = stmtEnd(s, pos + 2);
                int wpos = Analyzer.skipWsAndComments(s, body);
                if (!"while".equals(leadingWord(s.substring(wpos, Math.min(len, wpos + 8))))) return body;
                int p = parenEnd(s, wpos + 5);
                if (p < 0) return len;
                int semi = Analyzer.skipWsAndComments(s, p);
                return semi < len && s.charAt(semi) == ';' ? semi + 1 : p;
            }
            case "try": {
                int p = Analyzer.skipWsAndComments(s, pos + 3);
                if (p < len && s.charAt(p) == '(') p = Analyzer.skipWsAndComments(s, parenEnd(s, p));
                if (p < 0 || p >= len || s.charAt(p) != '{') return exprStmtEnd(s, pos);
                int close = Analyzer.findMatchingBrace(s, p);
                if (close < 0) return len;
                int e = close + 1;
                while (true) {
                    int n = Analyzer.skipWsAndComments(s, e);
                    String nw = leadingWord(s.substring(n, Math.min(len, n + 10)));
                    if (nw.equals("catch")) {
                        int pe = parenEnd(s, n + 5);
                        if (pe < 0) return len;
                        int b = Analyzer.skipWsAndComments(s, pe);
                        int bc = Analyzer.findMatchingBrace(s, b);
                        if (bc < 0) return len;
                        e = bc + 1;
                    } else if (nw.equals("finally")) {
                        int b = Analyzer.skipWsAndComments(s, n + 7);
                        int bc = Analyzer.findMatchingBrace(s, b);
                        if (bc < 0) return len;
                        e = bc + 1;
                    } else {
                        return e;
                    }
                }
            }
            default:
                break;
        }
        Matcher lm = LABEL.matcher(s);
        lm.region(pos, len);
        if (lm.lookingAt() && !w.equals("default") && !w.equals("case")) return stmtEnd(s, lm.end());
        return exprStmtEnd(s, pos);
    }

    /** End of a statement that runs to its ';' (at depth 0: lambdas and anonymous blocks keep theirs). */
    private static int exprStmtEnd(String s, int pos) {
        int pd = 0, bd = 0, sd = 0, len = s.length();
        for (int i = pos; i < len; i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { i = skipQuoted(s, i) - 1; continue; }
            if (c == '/' && i + 1 < len && (s.charAt(i + 1) == '/' || s.charAt(i + 1) == '*')) {
                i = Analyzer.skipWsAndComments(s, i) - 1;
                continue;
            }
            if (c == '(') pd++;
            else if (c == ')') pd = Math.max(0, pd - 1);
            else if (c == '{') bd++;
            else if (c == '}') bd = Math.max(0, bd - 1);
            else if (c == '[') sd++;
            else if (c == ']') sd = Math.max(0, sd - 1);
            else if (c == ';' && pd == 0 && bd == 0 && sd == 0) return i + 1;
        }
        return len;
    }

    /** Index just past the (...) that starts at the first non-space character from pos, or -1. */
    private static int parenEnd(String s, int pos) {
        int p = Analyzer.skipWsAndComments(s, pos);
        if (p >= s.length() || s.charAt(p) != '(') return -1;
        int close = Analyzer.findMatchingDelim(s, p, '(', ')');
        return close < 0 ? -1 : close + 1;
    }

    private String parensAfter(String st, int from, int[] endOut, String what) {
        int p = Analyzer.skipWsAndComments(st, from);
        if (p >= st.length() || st.charAt(p) != '(') throw unsupported("`" + what + "` without its (...)", what);
        return Analyzer.readParens(st, p, endOut);
    }

    private static String leadingWord(String s) {
        int i = 0;
        while (i < s.length() && Character.isJavaIdentifierPart(s.charAt(i))) i++;
        return s.substring(0, i);
    }

    /** Splits at sep where it is at depth 0 (outside (), {}, [] and quotes). */
    static List<String> splitTopLevel(String s, char sep) {
        List<String> out = new ArrayList<>();
        int pd = 0, bd = 0, sd = 0, start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { i = skipQuoted(s, i) - 1; continue; }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (c == sep && pd == 0 && bd == 0 && sd == 0) {
                out.add(s.substring(start, i));
                start = i + 1;
            }
        }
        out.add(s.substring(start));
        return out;
    }

    static int topLevelColon(String s) {
        int pd = 0, bd = 0, sd = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { i = skipQuoted(s, i) - 1; continue; }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (c == ':' && pd == 0 && bd == 0 && sd == 0) {
                if (i + 1 < s.length() && s.charAt(i + 1) == ':') { i++; continue; }
                return i;
            }
        }
        return -1;
    }

    /** The first `=` at depth 0 that assigns (not ==, !=, <=, >=), or -1. */
    private static int topLevelAssign(String s) {
        int pd = 0, bd = 0, sd = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { i = skipQuoted(s, i) - 1; continue; }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (c == '=' && pd == 0 && bd == 0 && sd == 0) {
                char prev = i > 0 ? s.charAt(i - 1) : ' ';
                char next = i + 1 < s.length() ? s.charAt(i + 1) : ' ';
                if (next == '=') { i++; continue; }
                if ("=!<>".indexOf(prev) >= 0) continue;
                return i;
            }
        }
        return -1;
    }

    /** Index just past the closing quote of the string or char literal that starts at i. */
    static int skipQuoted(String s, int i) {
        char q = s.charAt(i);
        int j = i + 1;
        while (j < s.length()) {
            char c = s.charAt(j++);
            if (c == '\\' && j < s.length()) { j++; continue; }
            if (c == q) break;
        }
        return j;
    }

    /**
     * End of a Java type that starts at i (`int`, `String`, `java.util.List<Map<String, Object>>`, `int[][]`,
     * `Map.Entry<K, V>`), or -1 when there is none.
     */
    static int typeEnd(String s, int i) {
        int len = s.length();
        if (i >= len || !Character.isJavaIdentifierStart(s.charAt(i))) return -1;
        int j = i;
        while (true) {
            if (j >= len || !Character.isJavaIdentifierStart(s.charAt(j))) return -1;
            while (j < len && Character.isJavaIdentifierPart(s.charAt(j))) j++;
            if (j + 1 < len && s.charAt(j) == '.' && Character.isJavaIdentifierStart(s.charAt(j + 1))) { j++; continue; }
            break;
        }
        int k = Analyzer.skipWsAndComments(s, j);
        if (k < len && s.charAt(k) == '<') {
            int depth = 0;
            for (; k < len; k++) {
                char c = s.charAt(k);
                if (c == '<') depth++;
                else if (c == '>') { if (--depth == 0) { k++; break; } }
                else if (!(Character.isJavaIdentifierPart(c) || c == ',' || c == '.' || c == '?' || c == '[' || c == ']'
                    || c == '&' || Character.isWhitespace(c))) return -1;
            }
            if (depth != 0) return -1;
            j = k;
        }
        while (true) {
            int b = Analyzer.skipWsAndComments(s, j);
            if (b + 1 < len && s.charAt(b) == '[' && Analyzer.skipWsAndComments(s, b + 1) < len
                && s.charAt(Analyzer.skipWsAndComments(s, b + 1)) == ']') {
                j = Analyzer.skipWsAndComments(s, b + 1) + 1;
                continue;
            }
            break;
        }
        return j;
    }

    /** The code with its // and /* *&#47; comments removed (strings and chars kept as they are). */
    static String stripComments(String code) {
        if (code.indexOf('/') < 0) return code;
        StringBuilder out = new StringBuilder(code.length());
        int len = code.length();
        for (int i = 0; i < len; i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                int e = skipQuoted(code, i);
                out.append(code, i, e);
                i = e - 1;
                continue;
            }
            if (c == '/' && i + 1 < len && code.charAt(i + 1) == '/') {
                while (i < len && code.charAt(i) != '\n') i++;
                out.append('\n');
                continue;
            }
            if (c == '/' && i + 1 < len && code.charAt(i + 1) == '*') {
                int e = code.indexOf("*/", i + 2);
                i = e < 0 ? len : e + 1;
                out.append(' ');
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    private UnsupportedCode unsupported(String what, String needle) {
        String n = needle == null ? "" : needle.trim();
        int nl = n.indexOf('\n');
        if (nl > 0) n = n.substring(0, nl).trim();
        if (n.length() > 40) n = n.substring(0, 40);
        return new UnsupportedCode(what + " cannot run in the browser: Lyn doesn't translate it to JavaScript. In event "
            + "handlers and other browser code use the helpers in docs/browser-stdlib.md, or move this code into a server function.", n);
    }

    public String emitExpr(String raw) {
        String code = raw == null ? "" : stripComments(raw).trim();
        if (code.isEmpty()) return "null";

        while (code.startsWith("(") && code.endsWith(")") && isBalancedParens(code.substring(1, code.length() - 1))
            && castType(code.substring(1, code.length() - 1)) == null) {
            code = code.substring(1, code.length() - 1).trim();
        }

        // A method reference anywhere in the expression: say so before its class name reads as an unknown variable
        for (int i = 0; i + 1 < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') { i = skipQuoted(code, i) - 1; continue; }
            if (c == ':' && code.charAt(i + 1) == ':') throw unsupported("method references (`::`): write a lambda instead, as", "::");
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
            if (!pn.matches("[A-Za-z_$][A-Za-z0-9_$]*")) throw unsupported("this lambda parameter list", lhs);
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
        lambdaDepth++;
        try {
            if (rhs.startsWith("{") && rhs.endsWith("}")) {
                bodyJs = "{ " + emitBlockBody(rhs.substring(1, rhs.length() - 1), true) + " }";
            } else {
                bodyJs = "(" + emitExpr(rhs) + ")";
            }
        } finally {
            lambdaDepth--;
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
        boolean afterOperand = false;

        while (i < len) {
            char c = code.charAt(i);
            if (Character.isWhitespace(c)) { out.append(c); i++; continue; }

            boolean operandStart = c == '"' || c == '\'' || c == '(' || Character.isDigit(c)
                || (c == '.' && i + 1 < len && Character.isDigit(code.charAt(i + 1))) || Character.isJavaIdentifierStart(c);
            if (operandStart) {
                if (afterOperand) {
                    String w = Character.isJavaIdentifierStart(c) ? leadingWord(code.substring(i)) : "";
                    if (w.equals("instanceof")) {
                        i = emitInstanceof(code, i + 10, out);
                        continue;
                    }
                    // `int i`, `String ch`, `x y`: two operands in a row is Java the browser compiler didn't translate
                    throw unsupported("`" + snippet(code, i) + "` (Java that isn't an expression the browser compiler translates)", snippet(code, i));
                }
                i = operand(code, i, out);
                afterOperand = true;
                continue;
            }

            if (code.startsWith("::", i)) throw unsupported("method references (`::`): write a lambda instead, as", "::");
            if (code.startsWith("==", i) && !code.startsWith("===", i)) { out.append("==="); i += 2; afterOperand = false; continue; }
            if (code.startsWith("!=", i) && !code.startsWith("!==", i)) { out.append("!=="); i += 2; afterOperand = false; continue; }
            if (code.startsWith("++", i) || code.startsWith("--", i)) { out.append(code, i, i + 2); i += 2; continue; }
            if (c == '{' || c == '}' || c == ';') throw unsupported("a statement or block inside an expression", snippet(code, i));
            out.append(c);
            i++;
            afterOperand = false;
        }
        return out.toString();
    }

    private static String snippet(String code, int i) {
        int e = Math.min(code.length(), i + 30);
        String s = code.substring(i, e);
        int nl = s.indexOf('\n');
        return (nl >= 0 ? s.substring(0, nl) : s).trim();
    }

    /** x instanceof Type: JS's instanceof with an object that tests the Java type (Symbol.hasInstance). */
    private int emitInstanceof(String code, int i, StringBuilder out) {
        int ts = Analyzer.skipWsAndComments(code, i);
        int te = typeEnd(code, ts);
        if (te < 0) throw unsupported("this instanceof", "instanceof");
        String type = code.substring(ts, te).replaceAll("<.*>", "").trim();
        int after = Analyzer.skipWsAndComments(code, te);
        if (after < code.length() && Character.isJavaIdentifierStart(code.charAt(after))) {
            throw unsupported("instanceof with a pattern variable (`x instanceof T t`)", "instanceof");
        }
        if (!INSTANCEOF_TYPES.contains(simpleType(type))) {
            throw unsupported("`instanceof " + type + "` (the browser can test String, Number, Integer, Long, Double, "
                + "Boolean, Character, List, Map, Set, Collection and exception types)", "instanceof");
        }
        usedJv.add("type");
        out.append(" instanceof __pe.jv.type(").append(LynJson.quote(simpleType(type))).append(')');
        return te;
    }

    private static final Set<String> INSTANCEOF_TYPES = Java8.setOf(
        "Object", "String", "CharSequence", "Number", "Integer", "Long", "Short", "Byte", "Double", "Float", "Boolean",
        "Character", "List", "ArrayList", "LinkedList", "Collection", "Iterable", "Set", "HashSet", "LinkedHashSet",
        "TreeSet", "Map", "HashMap", "LinkedHashMap", "TreeMap", "Throwable", "Exception", "RuntimeException", "Error",
        "IllegalArgumentException", "IllegalStateException", "NumberFormatException", "NullPointerException",
        "ArithmeticException", "IndexOutOfBoundsException", "UnsupportedOperationException");

    /** Translates the operand that starts at i (a literal, a name, a call, a cast, `new ...`, a (...) group) with what
     *  follows it (.member, .method(...), [index]); returns where it ends. */
    private int operand(String code, int i, StringBuilder out) {
        int len = code.length();
        char c = code.charAt(i);

        if (code.startsWith("__lyn_jsx__(", i)) {
            int close = code.indexOf(')', i + 12);
            out.append(emitJsxVnode(jsxNodes.get(Integer.parseInt(code.substring(i + 12, close)))));
            return close + 1;
        }

        if (c == '"' || c == '\'') {
            if (code.startsWith("\"\"\"", i)) throw unsupported("text blocks (\"\"\")", "\"\"\"");
            int e = skipQuoted(code, i);
            StringBuilder ref = new StringBuilder(code.substring(i, e));
            int next = postfix(code, e, ref);
            out.append(ref);
            return next;
        }

        if (c == '(') {
            int close = Analyzer.findMatchingDelim(code, i, '(', ')');
            if (close < 0) throw unsupported("an unclosed (", "(");
            String inner = code.substring(i + 1, close);
            String cast = castType(inner);
            int after = Analyzer.skipWsAndComments(code, close + 1);
            if (cast != null && after < len && castOperandStart(code, after, PRIMITIVES.contains(cast))) {
                int end = unaryEnd(code, after);
                out.append(castJs(cast, emitExpr(code.substring(after, end))));
                return end;
            }
            StringBuilder ref = new StringBuilder("(").append(emitExpr(inner)).append(')');
            int next = postfix(code, close + 1, ref);
            out.append(ref);
            return next;
        }

        // A number literal: Java's suffixes (5L, 1.5d, 2f) and underscores (1_000) go, 0x1F and 0b101 stay, an octal
        // 010 becomes 0o10 (8, which strict-mode JS can't write as 010)
        if (Character.isDigit(c) || c == '.') {
            int s = i++;
            if (c == '0' && i < len && "xXbB".indexOf(code.charAt(i)) >= 0) {
                i++;
                while (i < len && (Character.isLetterOrDigit(code.charAt(i)) || code.charAt(i) == '_')) i++;
                out.append(code.substring(s, i).replace("_", "").replaceAll("[lL]$", ""));
                return i;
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
            return i;
        }

        int s = i++;
        while (i < len && Character.isJavaIdentifierPart(code.charAt(i))) i++;
        String word = code.substring(s, i);
        StringBuilder ref = new StringBuilder();

        if (word.equals("new")) {
            i = emitNewAt(code, i, ref);
            int next = postfix(code, i, ref);
            out.append(ref);
            return next;
        }
        if (word.equals("this") || word.equals("super")) {
            throw unsupported("`" + word + "` (browser code has no object of its own: use state, props and locals)", word);
        }
        if (word.equals("switch")) throw unsupported("switch expressions (use a switch statement, or if/else)", "switch");
        if (JAVA_EXPR_WORDS.contains(word)) throw unsupported("`" + snippet(code, s) + "`", snippet(code, s));

        // `List.of(...)` / `Arrays.asList(...)` / `listOf(...)` -> `[...]`
        if ((word.equals("List") && code.startsWith(".of(", i)) || (word.equals("Arrays") && code.startsWith(".asList(", i))
            || (word.equals("listOf") && i < len && code.charAt(i) == '(')) {
            int open = word.equals("List") ? i + 3 : word.equals("Arrays") ? i + 7 : i;
            int[] pEnd = new int[1];
            String inner = Analyzer.readParens(code, open, pEnd);
            List<String> elems = new ArrayList<>();
            for (String a : Analyzer.splitArgs(inner)) elems.add(emitExpr(a));
            ref.append('[').append(String.join(", ", elems)).append(']');
            int next = postfix(code, pEnd[0], ref);
            out.append(ref);
            return next;
        }

        // `Map.of(k1, v1, ...)` / `mapOf(k1, v1, ...)` -> `({k1: v1, ...})`
        if ((word.equals("Map") && code.startsWith(".of(", i)) || (word.equals("mapOf") && i < len && code.charAt(i) == '(')) {
            int[] pEnd = new int[1];
            String inner = Analyzer.readParens(code, word.equals("Map") ? i + 3 : i, pEnd);
            ref.append(emitMapLiteral(Analyzer.splitArgs(inner)));
            int next = postfix(code, pEnd[0], ref);
            out.append(ref);
            return next;
        }

        // `Permissions.allowed(k)` -> `__pe.jv.is_allowed(k)`
        if (word.equals("Permissions") && code.startsWith(".allowed(", i)) {
            usedJv.add("is_allowed");
            int[] pEnd = new int[1];
            List<String> args = Analyzer.splitArgs(Analyzer.readParens(code, i + 8, pEnd));
            out.append("__pe.jv.is_allowed(").append(args.isEmpty() ? "\"\"" : emitExpr(args.get(0))).append(')');
            return pEnd[0];
        }

        // `Page.path`, `Page.title(...)`, `Page.head(...)`, `Page.redirect(...)`
        if (word.equals("Page") && i < len && code.charAt(i) == '.' && !isLocal(word)) {
            if (code.startsWith(".path", i)) {
                usedModules.add("nav");
                i += 5;
                if (code.startsWith("()", i)) i += 2;
                ref.append("location.pathname");
                int next = postfix(code, i, ref);
                out.append(ref);
                return next;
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
                    return pEnd[0];
                }
            }
            throw unsupported("`Page" + snippet(code, i) + "` (the browser has Page.path(), Page.title(...), Page.head(...), "
                + "Page.redirect(...) and Page.redirectExternal(...))", "Page.");
        }

        // `navigate(url, mapOf("shallow", true))`
        if (word.equals("navigate") && i < len && code.charAt(i) == '(' && !isLocal(word)) {
            usedModules.add("nav");
            int[] pEnd = new int[1];
            List<String> args = Analyzer.splitArgs(Analyzer.readParens(code, i, pEnd));
            String urlJs = args.isEmpty() ? "\"\"" : emitExpr(args.get(0));
            String optsJs = args.size() > 1 ? emitExpr(args.get(1)) : "{}";
            out.append("__lyn.navigate(").append(urlJs).append(", ").append(optsJs).append(')');
            return pEnd[0];
        }

        // `callVar.data` / `callVar.status` / `callVar.progress` / `callVar.run(...)`
        if (callVars.containsKey(word) && i < len && code.charAt(i) == '.' && !isLocal(word)) {
            int callIdx = callVars.get(word);
            if (code.startsWith(".run(", i)) {
                usedModules.add("call");
                needsAsync = true;
                if (handlerDepth == 0 || lambdaDepth > 0) throw unsupported("`" + word + ".run(...)` outside an event handler's own body", word + ".run");
                int[] pEnd = new int[1];
                List<String> aJs = new ArrayList<>();
                aJs.add(String.valueOf(callIdx));
                for (String a : Analyzer.splitArgs(Analyzer.readParens(code, i + 4, pEnd))) aJs.add(emitExpr(a));
                out.append("await s.__call(").append(String.join(", ", aJs)).append(')');
                return pEnd[0];
            }
            int ps = i + 1, pe = ps;
            while (pe < len && Character.isJavaIdentifierPart(code.charAt(pe))) pe++;
            String slot = code.substring(ps, pe);
            if (CALL_SLOTS.contains(slot)) {
                ref.append("s.").append(word).append('_').append(slot);
                int next = postfix(code, pe, ref);
                out.append(ref);
                return next;
            }
        }

        // Java's own classes: Integer.parseInt, Math.floorMod, String.join, Collections.emptyList, ...
        if (Character.isUpperCase(word.charAt(0)) && i < len && code.charAt(i) == '.' && !isLocal(word)
            && !stateVars.contains(word) && !propVars.contains(word) && !derivedVars.containsKey(word) && !constants.containsKey(word)) {
            int[] next = new int[1];
            String js = javaStatic(word, code, i, next);
            if (js != null) {
                ref.append(js);
                int n = postfix(code, next[0], ref);
                out.append(ref);
                return n;
            }
            if (strictNames && !BROWSER_GLOBALS.contains(word)) {
                throw unsupported("`" + word + snippet(code, i).replaceAll("\\(.*", "") + "` (the class " + word
                    + " isn't in the browser)", word + ".");
            }
        }

        // Function call `fn(...)`
        int wsAfter = Analyzer.skipWsAndComments(code, i);
        if (wsAfter < len && code.charAt(wsAfter) == '(') {
            int[] pEnd = new int[1];
            String inner = Analyzer.readParens(code, wsAfter, pEnd);
            List<String> aJs = new ArrayList<>();
            for (String a : Analyzer.splitArgs(inner)) aJs.add(emitExpr(a));
            ref.append(emitCall(word, aJs));
            int next = postfix(code, pEnd[0], ref);
            out.append(ref);
            return next;
        }

        ref.append(resolveVar(word));
        int next = postfix(code, i, ref);
        out.append(ref);
        return next;
    }

    private boolean isLocal(String word) {
        return locals.contains(word) || localAliases.containsKey(word);
    }

    /** A call of a function by its bare name. */
    private String emitCall(String word, List<String> aJs) {
        if (isLocal(word)) return resolveVar(word) + "(" + String.join(", ", aJs) + ")";
        if (serverFns.contains(word) || (strictNames && !allFunctionsKnown && !JV_FUNCS.contains(word) && !BROWSER_GLOBALS.contains(word)
            && !SERVER_ONLY_HELPERS.contains(word) && !word.equals("isAllowed") && !word.equals("is_allowed")
            && Character.isLowerCase(word.charAt(0)))) {
            // A server function (one of this project's; compiled on its own, an unknown name is taken for one)
            if (handlerDepth == 0) {
                throw unsupported("Calling the server function " + word + "() while rendering in the browser (call it in an "
                    + "event handler and keep its result in state, or compute the value on the server)", word + "(");
            }
            if (lambdaDepth > 0) {
                throw unsupported("Calling the server function " + word + "() inside a lambda (call it in the handler's own "
                    + "body, where it can be awaited)", word + "(");
            }
            usedModules.add("server");
            serverCalls.add(word);
            needsAsync = true;
            return "await __lyn.callServer(" + LynJson.quote(word) + ", [" + String.join(", ", aJs) + "])";
        }
        if (word.equals("isAllowed") || word.equals("is_allowed")) {
            usedJv.add("is_allowed");
            return "__pe.jv.is_allowed(" + (aJs.isEmpty() ? "\"\"" : aJs.get(0)) + ")";
        }
        if (JV_FUNCS.contains(word)) {
            usedJv.add(word);
            return "__pe.jv." + word + "(" + String.join(", ", aJs) + ")";
        }
        if (strictNames) {
            if (SERVER_ONLY_HELPERS.contains(word)) {
                throw unsupported("`" + word + "(...)` (it runs on the server only)", word + "(");
            }
            if (!BROWSER_GLOBALS.contains(word)) {
                throw unsupported("`" + word + "(...)`: no server function, browser helper or local of that name exists", word + "(");
            }
        }
        return word + "(" + String.join(", ", aJs) + ")";
    }

    /** `new X...` from just after the word new: collections, exceptions, arrays and the browser's own constructors. */
    private int emitNewAt(String code, int i, StringBuilder ref) {
        int len = code.length();
        int j = Analyzer.skipWsAndComments(code, i);
        int ts = j;
        while (j < len && (Character.isJavaIdentifierPart(code.charAt(j)) || code.charAt(j) == '.')) j++;
        String type = code.substring(ts, j);
        if (type.isEmpty()) throw unsupported("`new` without a type", "new");
        j = Analyzer.skipWsAndComments(code, j);
        if (j < len && code.charAt(j) == '<') {
            int depth = 0;
            for (; j < len; j++) {
                char g = code.charAt(j);
                if (g == '<') depth++;
                else if (g == '>' && --depth == 0) { j++; break; }
            }
            j = Analyzer.skipWsAndComments(code, j);
        }
        if (j < len && code.charAt(j) == '(') {
            int[] pEnd = new int[1];
            List<String> args = Analyzer.splitArgs(Analyzer.readParens(code, j, pEnd));
            String js = emitNew(type, args);
            if (js == null) {
                throw new UnsupportedCode("`new " + type + "(...)` cannot run in the browser. In event handlers and other "
                    + "browser code, use listOf(...) / mapOf(...) and the helpers in docs/browser-stdlib.md, or move "
                    + "this code into a server function.", "new " + type);
            }
            int after = Analyzer.skipWsAndComments(code, pEnd[0]);
            if (after < len && code.charAt(after) == '{') throw unsupported("anonymous classes (`new " + type + "() { ... }`)", "new " + type);
            ref.append(js);
            return pEnd[0];
        }
        if (j < len && code.charAt(j) == '[') {
            // new int[n] -> an array of n zeros; new String[] {"a", "b"} -> ["a", "b"]
            int close = Analyzer.findMatchingDelim(code, j, '[', ']');
            if (close < 0) throw unsupported("this array creation", "new " + type);
            String size = code.substring(j + 1, close).trim();
            int after = Analyzer.skipWsAndComments(code, close + 1);
            if (after < len && code.charAt(after) == '[') throw unsupported("arrays of arrays (`new " + type + "[][]`)", "new " + type);
            if (size.isEmpty()) {
                if (after >= len || code.charAt(after) != '{') throw unsupported("this array creation", "new " + type);
                int bClose = Analyzer.findMatchingBrace(code, after);
                ref.append(arrayInit(code.substring(after, bClose + 1)));
                return bClose + 1;
            }
            usedJv.add("newArray");
            String fill = PRIMITIVES.contains(type) ? (type.equals("boolean") ? "false" : type.equals("char") ? "\"\\u0000\"" : "0") : "null";
            ref.append("__pe.jv.newArray(").append(emitExpr(size)).append(", ").append(fill).append(')');
            return close + 1;
        }
        throw unsupported("`new " + type + "` here", "new " + type);
    }

    /** Member accesses and calls after an operand: .name, .method(...), [index]. */
    private int postfix(String code, int i, StringBuilder ref) {
        int len = code.length();
        while (true) {
            int j = i;
            while (j < len && Character.isWhitespace(code.charAt(j))) j++;
            if (j + 1 < len && code.charAt(j) == '.' && Character.isJavaIdentifierStart(code.charAt(j + 1))) {
                int ms = j + 1, me = ms;
                while (me < len && Character.isJavaIdentifierPart(code.charAt(me))) me++;
                String member = code.substring(ms, me);
                int open = Analyzer.skipWsAndComments(code, me);
                if (open < len && code.charAt(open) == '(') {
                    int[] pEnd = new int[1];
                    List<String> aJs = new ArrayList<>();
                    for (String a : Analyzer.splitArgs(Analyzer.readParens(code, open, pEnd))) aJs.add(emitExpr(a));
                    String recv = ref.toString();
                    ref.setLength(0);
                    ref.append(memberCall(recv, member, aJs));
                    i = pEnd[0];
                } else {
                    ref.append('.').append(member);
                    i = me;
                }
                continue;
            }
            if (j == i && j < len && code.charAt(j) == '[') {
                int close = Analyzer.findMatchingDelim(code, j, '[', ']');
                if (close < 0) throw unsupported("an unclosed [", "[");
                ref.append('[').append(emitExpr(code.substring(j + 1, close))).append(']');
                i = close + 1;
                continue;
            }
            return i;
        }
    }

    /** recv.member(args) as the browser runs it. */
    private String memberCall(String recv, String member, List<String> aJs) {
        if (member.equals("size") && aJs.isEmpty()) { usedJv.add("size"); return "__pe.jv.size(" + recv + ")"; }
        if (member.equals("isEmpty") && aJs.isEmpty()) { usedJv.add("isEmpty"); return "__pe.jv.isEmpty(" + recv + ")"; }
        if (member.equals("get") && aJs.size() == 1) { usedJv.add("get"); return "__pe.jv.get(" + recv + ", " + aJs.get(0) + ")"; }
        if (member.equals("getMessage") && aJs.isEmpty()) {
            return "(" + recv + " && " + recv + ".message ? " + recv + ".message : String(" + recv + "))";
        }
        if (member.equals("equals") && aJs.size() == 1) { usedJv.add("eq"); return "__pe.jv.eq(" + recv + ", " + aJs.get(0) + ")"; }
        if (member.equals("stream") || member.equals("parallelStream")) {
            throw unsupported("Java streams (`." + member + "()`): use map(...), filter(...), sum(...) and the other helpers", "." + member + "(");
        }
        if (JAVA_METHODS.contains(member)) {
            usedJv.add("call");
            StringBuilder sb = new StringBuilder("__pe.jv.call(").append(recv).append(", ").append(LynJson.quote(member));
            for (String a : aJs) sb.append(", ").append(a);
            return sb.append(')').toString();
        }
        return recv + "." + member + "(" + String.join(", ", aJs) + ")";
    }

    /**
     * cls.member... for Java's own classes, as the browser runs it; null when cls is none of them. next[0] is set to
     * where the expression ends. A member the browser has no version of is an UnsupportedCode.
     */
    private String javaStatic(String cls, String code, int i, int[] next) {
        if (!JAVA_STATIC_CLASSES.contains(cls)) return null;
        int len = code.length();
        int ms = i + 1, me = ms;
        while (me < len && Character.isJavaIdentifierPart(code.charAt(me))) me++;
        String member = code.substring(ms, me);
        String full = cls + "." + member;
        int open = Analyzer.skipWsAndComments(code, me);
        boolean isCall = open < len && code.charAt(open) == '(';
        List<String> a = new ArrayList<>();
        if (isCall) {
            int[] pEnd = new int[1];
            for (String arg : Analyzer.splitArgs(Analyzer.readParens(code, open, pEnd))) a.add(emitExpr(arg));
            next[0] = pEnd[0];
        } else {
            next[0] = me;
        }
        String a0 = a.isEmpty() ? "null" : a.get(0);
        String a1 = a.size() > 1 ? a.get(1) : "undefined";
        if (!isCall) {
            String field = JAVA_STATIC_FIELDS.get(full);
            if (field != null) return field;
            if (cls.equals("System") && member.equals("out") && (code.startsWith(".println(", me) || code.startsWith(".print(", me))) {
                int po = code.indexOf('(', me);
                int[] pEnd = new int[1];
                List<String> args = Analyzer.splitArgs(Analyzer.readParens(code, po, pEnd));
                next[0] = pEnd[0];
                usedJv.add("str");
                return "console.log(__pe.jv.str(" + (args.isEmpty() ? "\"\"" : emitExpr(args.get(0))) + "))";
            }
            throw unsupported("`" + full + "`", full);
        }
        switch (full) {
            case "Integer.parseInt": case "Integer.valueOf": case "Long.parseLong": case "Long.valueOf":
            case "Short.parseShort": case "Short.valueOf": case "Byte.parseByte": case "Byte.valueOf":
                usedJv.add("parseInt");
                return "__pe.jv.parseInt(" + a0 + ", " + a1 + ", " + LynJson.quote(cls.equals("Integer") ? "int" : cls.toLowerCase(Locale.ROOT)) + ")";
            case "Double.parseDouble": case "Double.valueOf": case "Float.parseFloat": case "Float.valueOf":
                usedJv.add("parseDouble");
                return "__pe.jv.parseDouble(" + a0 + ")";
            case "Integer.toString": case "Long.toString": case "Double.toString": case "Float.toString":
            case "Short.toString": case "Byte.toString": case "Boolean.toString": case "Character.toString":
            case "String.valueOf":
                if (a.size() != 1) break;
                usedJv.add("str");
                return "__pe.jv.str(" + a0 + ")";
            case "Objects.toString":
                if (a.size() != 1) break;
                usedJv.add("key");
                return "__pe.jv.key(" + a0 + ")";
            case "Integer.compare": case "Long.compare": case "Double.compare": case "Float.compare":
            case "Short.compare": case "Byte.compare": case "Character.compare": case "Boolean.compare":
                usedJv.add("compare");
                return "__pe.jv.compare(" + a0 + ", " + a1 + ")";
            case "Integer.max": case "Long.max": case "Double.max": case "Float.max": return "Math.max(" + a0 + ", " + a1 + ")";
            case "Integer.min": case "Long.min": case "Double.min": case "Float.min": return "Math.min(" + a0 + ", " + a1 + ")";
            case "Integer.sum": case "Long.sum": case "Double.sum": case "Float.sum": return "((" + a0 + ") + (" + a1 + "))";
            case "Integer.signum": case "Long.signum": case "Math.signum": return "Math.sign(" + a0 + ")";
            case "Double.isNaN": case "Float.isNaN": return "Number.isNaN(" + a0 + ")";
            case "Double.isFinite": case "Float.isFinite": return "Number.isFinite(" + a0 + ")";
            case "Double.isInfinite": case "Float.isInfinite": return "(Math.abs(" + a0 + ") === Infinity)";
            case "Boolean.parseBoolean": case "Boolean.valueOf":
                usedJv.add("lower");
                return "(__pe.jv.lower(" + a0 + ") === \"true\")";
            case "String.join":
                usedJv.add("join");
                if (a.size() == 2) return "__pe.jv.join(" + a0 + ", Array.isArray(" + a1 + ") ? " + a1 + " : [" + a1 + "])";
                return "__pe.jv.join(" + a0 + ", [" + String.join(", ", a.subList(Math.min(1, a.size()), a.size())) + "])";
            case "Objects.equals": usedJv.add("eq"); return "__pe.jv.eq(" + a0 + ", " + a1 + ")";
            case "Objects.isNull": return "((" + a0 + ") == null)";
            case "Objects.nonNull": return "((" + a0 + ") != null)";
            case "Objects.requireNonNull": return "(" + a0 + ")";
            case "Objects.requireNonNullElse": return "((" + a0 + ") ?? (" + a1 + "))";
            case "Collections.emptyList": case "Collections.emptySet": case "List.of": case "Set.of" :
                if (a.isEmpty()) return "[]";
                if (full.equals("Set.of")) return "Array.from(new Set([" + String.join(", ", a) + "]))";
                break;
            case "Collections.emptyMap": return "({})";
            case "Collections.singletonList": case "Collections.singleton": return "[" + a0 + "]";
            case "Collections.unmodifiableList": case "Collections.unmodifiableSet": case "Collections.unmodifiableMap":
            case "Collections.unmodifiableCollection":
                return "(" + a0 + ")";
            case "Collections.sort": case "Arrays.sort": case "List.sort":
                usedJv.add("call");
                return "__pe.jv.call(" + a0 + ", \"sort\", " + (a.size() > 1 ? a1 : "null") + ")";
            case "Collections.reverse": return "(" + a0 + ").reverse()";
            case "Collections.max": usedJv.add("max"); return "__pe.jv.max(" + a0 + ")";
            case "Collections.min": usedJv.add("min"); return "__pe.jv.min(" + a0 + ")";
            case "Arrays.toString": usedJv.add("str"); return "__pe.jv.str(" + a0 + ")";
            case "List.copyOf": return "Array.from(" + a0 + ")";
            case "Set.copyOf": return "Array.from(new Set(" + a0 + "))";
            case "Map.copyOf": usedJv.add("copyMap"); return "__pe.jv.copyMap(" + a0 + ")";
            case "System.currentTimeMillis": return "Date.now()";
            case "System.nanoTime": return "Math.round(performance.now() * 1e6)";
            case "Math.round": usedJv.add("round"); return "__pe.jv.round(" + a0 + ")";
            case "Math.floorDiv": usedJv.add("floorDiv"); return "__pe.jv.floorDiv(" + a0 + ", " + a1 + ")";
            case "Math.floorMod": usedJv.add("floorMod"); return "__pe.jv.floorMod(" + a0 + ", " + a1 + ")";
            case "Math.toRadians": return "((" + a0 + ") * Math.PI / 180)";
            case "Math.toDegrees": return "((" + a0 + ") * 180 / Math.PI)";
            default:
                if (cls.equals("Math") && JS_MATH.contains(member)) return "Math." + member + "(" + String.join(", ", a) + ")";
                if (cls.equals("Character") && CHARACTER_TESTS.contains(member) && a.size() == 1) {
                    usedJv.add("character");
                    return "__pe.jv.character(" + LynJson.quote(member) + ", " + a0 + ")";
                }
                break;
        }
        String hint = full.equals("String.format") ? " (format on the server, or build the text with + and helpers such as toInt(...))" : "";
        throw unsupported("`" + full + "(...)`" + hint, full);
    }

    private static final Set<String> JAVA_STATIC_CLASSES = Java8.setOf(
        "Integer", "Long", "Short", "Byte", "Double", "Float", "Boolean", "Character", "String", "Math", "Objects",
        "Collections", "Arrays", "List", "Set", "Map", "System");
    private static final Set<String> JS_MATH = Java8.setOf(
        "abs", "ceil", "floor", "max", "min", "pow", "sqrt", "cbrt", "exp", "log", "log10", "log1p", "expm1", "sin", "cos",
        "tan", "asin", "acos", "atan", "atan2", "sinh", "cosh", "tanh", "hypot", "random");
    private static final Set<String> CHARACTER_TESTS = Java8.setOf(
        "isDigit", "isLetter", "isLetterOrDigit", "isAlphabetic", "isWhitespace", "isSpaceChar", "isUpperCase",
        "isLowerCase", "toUpperCase", "toLowerCase");
    private static final Map<String, String> JAVA_STATIC_FIELDS = Java8.stringMap(
        "Integer.MAX_VALUE", "2147483647", "Integer.MIN_VALUE", "(-2147483648)",
        "Long.MAX_VALUE", "9223372036854775807", "Long.MIN_VALUE", "(-9223372036854775808)",
        "Short.MAX_VALUE", "32767", "Short.MIN_VALUE", "(-32768)", "Byte.MAX_VALUE", "127", "Byte.MIN_VALUE", "(-128)",
        "Double.MAX_VALUE", "1.7976931348623157e308", "Double.MIN_VALUE", "5e-324", "Double.NaN", "NaN",
        "Double.POSITIVE_INFINITY", "Infinity", "Double.NEGATIVE_INFINITY", "(-Infinity)",
        "Float.MAX_VALUE", "3.4028234663852886e38", "Float.NaN", "NaN", "Float.POSITIVE_INFINITY", "Infinity",
        "Float.NEGATIVE_INFINITY", "(-Infinity)", "Math.PI", "Math.PI", "Math.E", "Math.E",
        "Boolean.TRUE", "true", "Boolean.FALSE", "false");

    /** The type of a cast, if inner (what is between the parentheses) is one: a primitive, or "ref" for a class. */
    private static String castType(String inner) {
        String t = inner.trim();
        if (PRIMITIVES.contains(t)) return t;
        if (t.isEmpty() || !Character.isJavaIdentifierStart(t.charAt(0))) return null;
        int end = typeEnd(t, 0);
        if (end != t.length()) return null;
        String simple = t.replaceAll("<.*", "").replaceAll("\\[.*", "").trim();
        simple = simple.substring(simple.lastIndexOf('.') + 1);
        return !simple.isEmpty() && Character.isUpperCase(simple.charAt(0)) && !simple.matches("[A-Z0-9_]+") ? "ref" : null;
    }

    /** Whether what starts at i can be the operand of a cast (a primitive cast also takes -x and +x). */
    private static boolean castOperandStart(String code, int i, boolean primitive) {
        char c = code.charAt(i);
        if (Character.isJavaIdentifierStart(c) || Character.isDigit(c) || c == '"' || c == '\'' || c == '(' || c == '!' || c == '~') {
            if (Character.isJavaIdentifierStart(c)) {
                String w = leadingWord(code.substring(i));
                if (w.equals("instanceof")) return false;
            }
            return true;
        }
        return primitive && (c == '-' || c == '+' || c == '.');
    }

    /** End of the unary expression that starts at i: prefix operators, then an operand with its .member / (...) / [...]. */
    private static int unaryEnd(String code, int i) {
        int len = code.length();
        i = Analyzer.skipWsAndComments(code, i);
        while (i < len && "-+!~".indexOf(code.charAt(i)) >= 0) i = Analyzer.skipWsAndComments(code, i + 1);
        if (i >= len) return i;
        char c = code.charAt(i);
        boolean callable = false;
        if (c == '(') {
            int close = Analyzer.findMatchingDelim(code, i, '(', ')');
            if (close < 0) return len;
            String cast = castType(code.substring(i + 1, close));
            int after = Analyzer.skipWsAndComments(code, close + 1);
            if (cast != null && after < len && castOperandStart(code, after, PRIMITIVES.contains(cast))) return unaryEnd(code, after);
            i = close + 1;
        } else if (c == '"' || c == '\'') {
            i = skipQuoted(code, i);
        } else if (Character.isDigit(c) || c == '.') {
            while (i < len && (Character.isJavaIdentifierPart(code.charAt(i)) || code.charAt(i) == '.'
                || ((code.charAt(i) == '+' || code.charAt(i) == '-') && (code.charAt(i - 1) == 'e' || code.charAt(i - 1) == 'E')))) i++;
        } else if (Character.isJavaIdentifierStart(c)) {
            int s = i;
            while (i < len && Character.isJavaIdentifierPart(code.charAt(i))) i++;
            if (code.substring(s, i).equals("new")) {
                int t = Analyzer.skipWsAndComments(code, i);
                int te = typeEnd(code, t);
                i = te < 0 ? i : te;
                int p = Analyzer.skipWsAndComments(code, i);
                if (p < len && (code.charAt(p) == '(' || code.charAt(p) == '[')) {
                    int close = Analyzer.findMatchingDelim(code, p, code.charAt(p), code.charAt(p) == '(' ? ')' : ']');
                    i = close < 0 ? len : close + 1;
                    int b = Analyzer.skipWsAndComments(code, i);
                    if (b < len && code.charAt(b) == '{') { int bc = Analyzer.findMatchingBrace(code, b); i = bc < 0 ? len : bc + 1; }
                }
            } else {
                callable = true;
            }
        } else {
            return i;
        }
        while (i < len) {
            int j = i;
            while (j < len && Character.isWhitespace(code.charAt(j))) j++;
            if (j + 1 < len && code.charAt(j) == '.' && Character.isJavaIdentifierStart(code.charAt(j + 1))) {
                i = j + 1;
                while (i < len && Character.isJavaIdentifierPart(code.charAt(i))) i++;
                callable = true;
                continue;
            }
            if (j < len && code.charAt(j) == '(' && callable) {
                int close = Analyzer.findMatchingDelim(code, j, '(', ')');
                i = close < 0 ? len : close + 1;
                callable = false;
                continue;
            }
            if (j == i && j < len && code.charAt(j) == '[') {
                int close = Analyzer.findMatchingDelim(code, j, '[', ']');
                i = close < 0 ? len : close + 1;
                callable = false;
                continue;
            }
            if (code.startsWith("++", j) || code.startsWith("--", j)) return j + 2;
            break;
        }
        return i;
    }

    /** (type) x as the browser runs it: a number conversion for primitives, nothing for a class (JS has no checked casts). */
    private String castJs(String type, String operandJs) {
        if (type.equals("ref") || type.equals("boolean")) return "(" + operandJs + ")";
        usedJv.add("cast");
        return "__pe.jv.cast(" + operandJs + ", " + LynJson.quote(type) + ")";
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

    private String derived(String word) {
        // Its own function in the browser, not the handler's: nothing can be awaited in it
        int handler = handlerDepth, lambda = lambdaDepth;
        handlerDepth = lambdaDepth = 0;
        try {
            return "__pe.d(s, " + LynJson.quote(word) + ", () => (" + emitExpr(derivedVars.get(word)) + "))";
        } catch (UnsupportedCode u) {
            Object[] hint = derivedHints.get(word);
            if (hint == null || u.line() > 0) throw u;
            throw new UnsupportedCode(hint[1] + ": " + u.getMessage(), u.needle(), (Integer) hint[0]);
        } finally {
            handlerDepth = handler;
            lambdaDepth = lambda;
        }
    }

    private String resolveVar(String word) {
        if (word.equals("true") || word.equals("false") || word.equals("null")) return word;
        if (localAliases.containsKey(word)) return localAliases.get(word);
        if (locals.contains(word)) return word;
        if (rawNames.containsKey(word)) return rawNames.get(word);
        if (stateVars.contains(word)) return "s." + word;
        // computed once per update (and again after a state change) however many bindings read it: see __pe.d
        if (derivedVars.containsKey(word)) {
            if (shared == null) {
                if (++expansions > MAX_EXPANSIONS) throw new TooManyExpansions();
                return derived(word);
            }
            if (!shared.containsKey(word)) {
                shared.put(word, "");
                shared.put(word, derived(word));
            }
            return "__d[" + LynJson.quote(word) + "](s, p)";
        }
        if (propVars.contains(word)) return "p." + word;
        if (constants.containsKey(word) && expandingConstants.add(word)) {
            // A file-level static final constant: its value, written where it is read
            try {
                return "(" + emitExpr(constants.get(word)) + ")";
            } finally {
                expandingConstants.remove(word);
            }
        }
        if (strictNames && !BROWSER_GLOBALS.contains(word)) {
            throw unsupported("`" + word + "`: the browser has no variable of that name (a component's locals reach it "
                + "when browser code reads them; fields, other than static final constants, never do)", word);
        }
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
                        ? emitHandler(a.value(), a.name().equals("onMount") ? "el" : "e", false, a.at()).code()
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
            // The browser renders this markup itself (a condition, a loop, ...), and Lyn Java doesn't compile components
            // for the browser: a compile error at its line rather than JavaScript that can't run
            Component cp = (Component) node;
            throw new UnsupportedCode("<" + cp.name() + "> is inside markup the browser renders (a condition, a loop or "
                + "another {...} expression of a component with state), and Lyn Java renders components on the server "
                + "only. Write its markup inline here, or move the state this markup depends on into <" + cp.name()
                + "> (a component with state is an island that updates itself) and put <" + cp.name() + "> outside the "
                + "{...}. See docs/components.md, \"Components in markup the browser renders\".", "<" + cp.name());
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
    static int findTopLevelAssignment(String code) {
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

    static int findLambdaArrow(String code) {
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

    static String[] splitTernary(String code) {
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
