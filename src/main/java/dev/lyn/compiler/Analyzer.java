package dev.lyn.compiler;

import dev.lyn.Admin;
import dev.lyn.AdminRegistry;
import dev.lyn.AdminRegistry.AdminMeta;
import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.JsxAst.*;
import dev.lyn.util.Java8;

import java.util.*;
import java.util.regex.*;

/** Analyzes parsed .lynj files into components, server functions, endpoints, and reactive state (Java 8+). */
public final class Analyzer {
    public static final class RouteAnn {
        private final String path;
        private final List<String> methods;
        public RouteAnn(String path, List<String> methods) { this.path = path; this.methods = methods; }
        public String path() { return path; }
        public List<String> methods() { return methods; }
    }

    public static final class AuthAnn {
        private final String ability;
        public AuthAnn(String ability) { this.ability = ability; }
        public String ability() { return ability; }
    }

    public static final class RateLimitAnn {
        private final int max;
        private final int perSeconds;
        public RateLimitAnn(int max, int perSeconds) { this.max = max; this.perSeconds = perSeconds; }
        public int max() { return max; }
        public int perSeconds() { return perSeconds; }
    }

    public static final class PermissionAnn {
        private final String key;
        private final String label;
        private final String group;
        private final String description;
        private final String fallback;
        private final boolean enforce;

        public PermissionAnn(String key, String label, String group, String description, String fallback, boolean enforce) {
            String clean = key == null ? "" : key.trim();
            if (clean.isEmpty()) throw new IllegalArgumentException("@Permission key cannot be empty");
            this.key = clean;
            this.label = label == null ? "" : label.trim();
            this.group = group == null ? "" : group.trim();
            this.description = description == null ? "" : description.trim();
            this.fallback = fallback == null ? "" : fallback;
            this.enforce = enforce;
        }

        public String key() { return key; }
        public String label() { return label; }
        public String group() { return group; }
        public String description() { return description; }
        public String fallback() { return fallback; }
        public boolean enforce() { return enforce; }
    }

    public static final class Param {
        private final String type;
        private final String name;
        private final String defaultExpr;
        public Param(String type, String name, String defaultExpr) { this.type = type; this.name = name; this.defaultExpr = defaultExpr; }
        public String type() { return type; }
        public String name() { return name; }
        public String defaultExpr() { return defaultExpr; }
    }

    public static final class StateVar {
        private final String name;
        private final String initCode;
        public StateVar(String name, String initCode) { this.name = name; this.initCode = initCode; }
        public String name() { return name; }
        public String initCode() { return initCode; }
    }

    public static final class ContextVar {
        private final String name;
        private final String keyCode;
        private final String defaultCode;
        public ContextVar(String name, String keyCode, String defaultCode) { this.name = name; this.keyCode = keyCode; this.defaultCode = defaultCode; }
        public String name() { return name; }
        public String keyCode() { return keyCode; }
        public String defaultCode() { return defaultCode; }
    }

    public static final class LiveVar {
        private final String name;
        private final String channelCode;
        private final String initCode;
        public LiveVar(String name, String channelCode, String initCode) { this.name = name; this.channelCode = channelCode; this.initCode = initCode; }
        public String name() { return name; }
        public String channelCode() { return channelCode; }
        public String initCode() { return initCode; }
    }

    public static final class CallSpec {
        private final String varName;
        private final String targetCode;
        private final Map<String, String> options;
        private final boolean isCallback;
        public CallSpec(String varName, String targetCode, Map<String, String> options, boolean isCallback) {
            this.varName = varName; this.targetCode = targetCode; this.options = options; this.isCallback = isCallback;
        }
        public String varName() { return varName; }
        public String targetCode() { return targetCode; }
        public Map<String, String> options() { return options; }
        public boolean isCallback() { return isCallback; }
    }

    public static final class PageBinding {
        private final String kind;
        private final String exprCode;
        public PageBinding(String kind, String exprCode) { this.kind = kind; this.exprCode = exprCode; }
        public String kind() { return kind; }
        public String exprCode() { return exprCode; }
    }

    public static final class CompDef {
        /** Source line of the body's opening brace: body line k (0-based) is source line bodyLine + k (0: not known). */
        public int bodyLine;
        public final String name;
        public final List<Param> params;
        public final String body;
        public final List<String> stmts;
        public final int line;
        public final RouteAnn route;
        public final AuthAnn auth;
        public final RateLimitAnn rateLimit;
        public final List<PermissionAnn> permissions;
        public final List<StateVar> stateVars = new ArrayList<>();
        public final List<ContextVar> contextVars = new ArrayList<>();
        public final List<LiveVar> liveVars = new ArrayList<>();
        public final List<CallSpec> callSpecs = new ArrayList<>();
        public boolean usesPagePath;
        public boolean usesNav;
        public boolean isInteractive;
        public boolean usesServer;
        /** @Middleware names on this component (a page or layout), outermost first. */
        public List<String> middleware = new ArrayList<>();

        public CompDef(String name, List<Param> params, String body, List<String> stmts, int line,
                       RouteAnn route, AuthAnn auth, RateLimitAnn rateLimit) {
            this(name, params, body, stmts, line, route, auth, rateLimit, Collections.<PermissionAnn>emptyList());
        }

        public CompDef(String name, List<Param> params, String body, List<String> stmts, int line,
                       RouteAnn route, AuthAnn auth, RateLimitAnn rateLimit, List<PermissionAnn> permissions) {
            this.name = name;
            this.params = params;
            this.body = body;
            this.stmts = stmts;
            this.line = line;
            this.route = route;
            this.auth = auth;
            this.rateLimit = rateLimit;
            this.permissions = permissions != null ? new ArrayList<>(permissions) : Collections.<PermissionAnn>emptyList();
        }
    }

    public static final class FnDef {
        /** Source line of the body's opening brace: body line k (0-based) is source line bodyLine + k. */
        public int bodyLine;
        public final String returnType;
        public final String name;
        public final List<Param> params;
        public final String body;
        public final int line;
        public final RouteAnn route;
        public final AuthAnn auth;
        public final RateLimitAnn rateLimit;
        public final List<PermissionAnn> permissions;
        public final AdminMeta admin;
        public final String docSummary;
        public boolean calledFromHandlers;
        /** Declared private/protected: callable from server code only, never registered as an RPC. */
        public boolean isPrivate;
        /** @Middleware names on this function (an endpoint or server function), outermost first. */
        public List<String> middleware = new ArrayList<>();
        /** @Service name: which service's process runs this function under --split (null: the one that is asked). */
        public String service;

        public FnDef(String returnType, String name, List<Param> params, String body, int line,
                     RouteAnn route, AuthAnn auth, RateLimitAnn rateLimit) {
            this(returnType, name, params, body, line, route, auth, rateLimit, Collections.<PermissionAnn>emptyList(), null, "");
        }

        public FnDef(String returnType, String name, List<Param> params, String body, int line,
                     RouteAnn route, AuthAnn auth, RateLimitAnn rateLimit,
                     List<PermissionAnn> permissions, AdminMeta admin, String docSummary) {
            this.returnType = returnType;
            this.name = name;
            this.params = params;
            this.body = body;
            this.line = line;
            this.route = route;
            this.auth = auth;
            this.rateLimit = rateLimit;
            this.permissions = permissions != null ? new ArrayList<>(permissions) : Collections.<PermissionAnn>emptyList();
            this.admin = admin;
            this.docSummary = docSummary == null ? "" : docSummary;
        }
    }

    public static final class Analysis {
        private final String file;
        private final String rawSource;
        private final String javaSource;
        private final List<JsxNode> jsxNodes;
        private final List<String> imports;
        private final List<String> fields;
        private final List<CompDef> components;
        private final List<FnDef> functions;

        public Analysis(String file, String rawSource, String javaSource, List<JsxNode> jsxNodes,
                        List<String> imports, List<String> fields, List<CompDef> components, List<FnDef> functions) {
            this.file = file;
            this.rawSource = rawSource;
            this.javaSource = javaSource;
            this.jsxNodes = jsxNodes;
            this.imports = imports;
            this.fields = fields;
            this.components = components;
            this.functions = functions;
        }

        public String file() { return file; }
        public String rawSource() { return rawSource; }
        public String javaSource() { return javaSource; }
        public List<JsxNode> jsxNodes() { return jsxNodes; }
        public List<String> imports() { return imports; }
        public List<String> fields() { return fields; }
        public List<CompDef> components() { return components; }
        public List<FnDef> functions() { return functions; }
    }

    private static final Pattern METHOD_HEAD = Pattern.compile(
        "\\A(?:public|private|protected)?\\s*(?:static\\s+)?([A-Za-z_][A-Za-z0-9_.<>?,\\[\\]\\s]*?)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\("
    );
    private static final Pattern PACKAGE_WORD = Pattern.compile("\\Apackage\\b");
    private static final Pattern PACKAGE_LINE = Pattern.compile("\\Apackage\\s+([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*;");
    private static final Pattern PRIVATE_HEAD = Pattern.compile("\\A(?:private|protected)\\b");
    private static final Pattern JSX_REF = Pattern.compile("__lyn_jsx__\\((\\d+)\\)");
    private static final Pattern CALL_RE = Pattern.compile("\\b([a-z_][A-Za-z0-9_]*)\\s*\\(");

    private final String raw;
    private final String file;

    public Analyzer(String source, String file) {
        this.raw = source == null ? "" : source;
        this.file = file == null ? "<eval>" : file;
    }

    public Analysis analyze() {
        JsxParser.ParseResult parsed = new JsxParser(raw, file).parse();
        String src = parsed.javaSource();
        List<JsxNode> jsx = parsed.nodes();

        List<String> imports = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        List<CompDef> components = new ArrayList<>();
        List<FnDef> functions = new ArrayList<>();

        RouteAnn pendingRoute = null;
        AuthAnn pendingAuth = null;
        RateLimitAnn pendingRate = null;
        AdminMeta pendingAdmin = null;
        List<PermissionAnn> pendingPerms = new ArrayList<>();
        List<String> pendingMw = new ArrayList<>();
        String pendingService = null;
        String pendingDoc = "";
        String guardName = null; // the last guard seen and its line, until a method takes it
        int guardLine = 0;
        String filePackage = null;

        int pos = 0;
        int len = src.length();
        while (pos < len) {
            int beforeSkip = pos;
            pos = skipWsAndComments(src, pos);
            String docFound = extractLastJavadocSummary(src, beforeSkip, pos);
            if (!docFound.isEmpty()) pendingDoc = docFound;
            if (pos >= len) break;
            int line = lineAt(src, pos);
            String rest = src.substring(pos);

            // The file's namespace, `package shop.ui.pages;`. The generated class stays in dev.lyn.compiled, where methods
            // are found by name.
            if (PACKAGE_WORD.matcher(rest).find()) {
                if (filePackage != null) throw new CompileError("A file has one package: this one is in " + filePackage + " already", file, line, 1);
                if (!imports.isEmpty() || !fields.isEmpty() || !components.isEmpty() || !functions.isEmpty() || pendingRoute != null
                    || pendingAuth != null || pendingRate != null || pendingAdmin != null || !pendingPerms.isEmpty()
                    || !pendingMw.isEmpty() || pendingService != null)
                    throw new CompileError("package goes first in a .lynj file, above everything but comments", file, line, 1);
                java.util.regex.Matcher pkg = PACKAGE_LINE.matcher(rest);
                if (!pkg.find()) throw new CompileError("Write the namespace as package shop.ui.pages;", file, line, 1);
                filePackage = pkg.group(1);
                if (filePackage.equals("dev.lyn") || filePackage.startsWith("dev.lyn."))
                    throw new CompileError("dev.lyn is the framework's package: give the file your own", file, line, 1);
                pendingDoc = "";
                pos += pkg.end();
                continue;
            }

            if (rest.startsWith("import ") || rest.startsWith("import\t")) {
                int[] end = new int[1];
                String stmt = readStatement(src, pos, end).trim();
                imports.add(stmt);
                pendingDoc = "";
                pos = end[0];
                continue;
            }

            if (rest.startsWith("@Route") || rest.startsWith("@Auth") || rest.startsWith("@RateLimit")
                || rest.startsWith("@Permission") || rest.startsWith("@Admin") || rest.startsWith("@Middleware")
                || rest.startsWith("@Service")) {
                int nameEnd = pos + 1;
                while (nameEnd < len && Character.isJavaIdentifierPart(src.charAt(nameEnd))) nameEnd++;
                String annName = src.substring(pos + 1, nameEnd);
                if (annName.equals("Route") || annName.equals("Auth") || annName.equals("RateLimit")
                    || annName.equals("Permission") || annName.equals("Admin") || annName.equals("Middleware")
                    || annName.equals("Service")) {
                    int cur = skipWsAndComments(src, nameEnd);
                    String inner = "";
                    if (cur < len && src.charAt(cur) == '(') {
                        int[] pEnd = new int[1];
                        inner = readParens(src, cur, pEnd);
                        cur = pEnd[0];
                    }
                    try {
                        if (annName.equals("Route")) pendingRoute = parseRouteAnn(inner);
                        else if (annName.equals("Auth")) {
                            if (pendingAuth != null) throw new IllegalArgumentException("@Auth is given twice for one method, and only one would count: use @Permission for more");
                            pendingAuth = parseAuthAnn(inner);
                        } else if (annName.equals("RateLimit")) {
                            if (pendingRate != null) throw new IllegalArgumentException("@RateLimit is given twice for one method, and only one would count");
                            pendingRate = parseRateAnn(inner);
                        }
                        else if (annName.equals("Permission")) pendingPerms.add(parsePermissionAnn(inner));
                        else if (annName.equals("Admin")) pendingAdmin = parseAdminAnn(inner);
                        else if (annName.equals("Middleware")) pendingMw.addAll(parseMiddlewareAnn(inner));
                        else if (annName.equals("Service")) pendingService = parseServiceAnn(inner);
                    } catch (IllegalArgumentException iae) {
                        throw new CompileError(iae.getMessage(), file, line, 1);
                    }
                    if (!annName.equals("Route")) { // a method that loses its @Admin becomes a public RPC
                        guardName = annName;
                        guardLine = line;
                    }
                    pos = cur;
                    continue;
                }
            }

            Matcher m = METHOD_HEAD.matcher(rest);
            if (m.find()) {
                String retType = m.group(1).trim();
                String name = m.group(2).trim();
                int pOpen = pos + m.end() - 1;
                int[] pEnd = new int[1];
                String rawParams = readParens(src, pOpen, pEnd);
                int cur = skipWsAndComments(src, pEnd[0]);
                if (cur < len && src.startsWith("throws", cur) && (cur + 6 >= len || Character.isWhitespace(src.charAt(cur + 6)))) {
                    while (cur < len && src.charAt(cur) != '{') cur++;
                }
                if (cur < len && src.charAt(cur) == '{') {
                    int bEnd = findMatchingBrace(src, cur);
                    if (bEnd < 0) throw new CompileError("Unclosed method block for " + name, file, line, 1);
                    String body = src.substring(cur + 1, bEnd);
                    List<Param> params = parseParams(rawParams);

                    int bodyLine = lineAt(src, cur);
                    if (Character.isUpperCase(name.charAt(0))) {
                        if (pendingAdmin != null) {
                            throw new CompileError("@Admin has no effect on the component " + name + ": it lists functions in the Admin Console. "
                                + "To protect a page, use @Auth or @Permission", file, line, 1);
                        }
                        if (pendingService != null) {
                            throw new CompileError("@Service has no effect on the component " + name + ": it names the service a server function runs in", file, line, 1);
                        }
                        CompDef cd = analyzeComponent(name, params, body, line, bodyLine, pendingRoute, pendingAuth, pendingRate, pendingPerms, jsx);
                        cd.middleware = pendingMw;
                        components.add(cd);
                    } else {
                        FnDef fd = new FnDef(retType, name, params, body, line, pendingRoute, pendingAuth, pendingRate,
                            pendingPerms, pendingAdmin, pendingDoc);
                        fd.bodyLine = bodyLine;
                        fd.isPrivate = PRIVATE_HEAD.matcher(rest).find();
                        fd.middleware = pendingMw;
                        fd.service = pendingService;
                        if (pendingService != null && (fd.isPrivate || pendingRoute != null || pendingAdmin != null)) {
                            throw new CompileError("@Service has no effect on " + name + "(): " + (fd.isPrivate ? "it is private, so it runs where it is called"
                                : "an @" + (pendingRoute != null ? "Route" : "Admin") + " function runs on the node that got the request")
                                + ". Put it on a public function that browser code or LynService.call calls", file, line, 1);
                        }
                        functions.add(fd);
                    }
                    pendingRoute = null;
                    pendingAuth = null;
                    pendingRate = null;
                    pendingAdmin = null;
                    pendingPerms = new ArrayList<>();
                    pendingMw = new ArrayList<>();
                    pendingService = null;
                    pendingDoc = "";
                    guardName = null;
                    pos = bEnd + 1;
                    continue;
                }
            }

            if (guardName != null) throw looseGuard(guardName, guardLine);
            pendingRoute = null;
            pendingAuth = null;
            pendingRate = null;
            pendingAdmin = null;
            pendingPerms = new ArrayList<>();
            pendingMw = new ArrayList<>();
            pendingDoc = "";
            int[] end = new int[1];
            String stmt = readStatement(src, pos, end).trim();
            if (!stmt.isEmpty()) fields.add(stmt);
            pos = end[0] > pos ? end[0] : pos + 1;
        }

        if (guardName != null) throw looseGuard(guardName, guardLine);

        Map<String, FnDef> fnByName = new HashMap<>();
        for (FnDef fn : functions) fnByName.put(fn.name, fn);
        for (CompDef c : components) markServerCalls(c, fnByName, jsx);

        return new Analysis(file, raw, src, jsx, imports, fields, components, functions);
    }

    private CompDef analyzeComponent(String name, List<Param> params, String body, int line, int bodyLine,
                                     RouteAnn route, AuthAnn auth, RateLimitAnn rate, List<PermissionAnn> perms, List<JsxNode> jsx) {
        body = Flow.computedStates(name, body, file, line, bodyLine, jsx);
        List<String> stmts = splitTopStatements(body);
        CompDef cd = new CompDef(name, params, body, stmts, line, route, auth, rate, perms);
        cd.bodyLine = bodyLine;

        Pattern pVar = Pattern.compile("\\A(?:var|[A-Za-z_][A-Za-z0-9_.<>?,\\[\\]\\s]*?)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(.+)\\z", Pattern.DOTALL);

        for (String rawStmt : stmts) {
            String s = rawStmt.trim();
            if (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();
            if (s.isEmpty() || s.startsWith("return ") || s.startsWith("return(")) continue;

            Matcher vm = pVar.matcher(s);
            if (!vm.matches()) continue;
            String vName = vm.group(1);
            String rhs = vm.group(2).trim();

            if (Analyzer.isWholeCall(rhs, "state")) {
                String inner = extractCallArgs(rhs);
                cd.stateVars.add(new StateVar(vName, inner.isEmpty() ? "null" : inner));
            } else if (Analyzer.isWholeCall(rhs, "context")) {
                List<String> args = splitArgs(extractCallArgs(rhs));
                if (args.isEmpty()) throw new CompileError("context() requires a key", file, line, 1);
                cd.contextVars.add(new ContextVar(vName, args.get(0), args.size() > 1 ? args.get(1) : "null"));
            } else if (Analyzer.isWholeCall(rhs, "live")) {
                List<String> args = splitArgs(extractCallArgs(rhs));
                if (args.isEmpty()) throw new CompileError("live() requires at least 1 argument", file, line, 1);
                if (args.size() >= 2) cd.liveVars.add(new LiveVar(vName, args.get(0), args.get(1)));
                else cd.liveVars.add(new LiveVar(vName, null, args.get(0)));
            } else if (Analyzer.isWholeCall(rhs, "call")) {
                List<String> args = splitArgs(extractCallArgs(rhs));
                if (args.isEmpty()) throw new CompileError("call() requires a URL or callback", file, line, 1);
                String target = args.get(0);
                Map<String, String> opts = new LinkedHashMap<>();
                if (args.size() >= 2) {
                    String optArg = args.get(1).trim();
                    if (optArg.startsWith("Map.of") || optArg.startsWith("mapOf") || optArg.startsWith("Java8.mapOf")) {
                        List<String> kv = splitArgs(extractCallArgs(optArg));
                        for (int k = 0; k + 1 < kv.size(); k += 2) {
                            opts.put(unquote(kv.get(k)), kv.get(k + 1));
                        }
                    }
                }
                boolean isCb = target.contains("->");
                cd.callSpecs.add(new CallSpec(vName, target, opts, isCb));
            }
        }

        cd.usesPagePath = body.contains("Page.path");
        cd.usesNav = cd.usesPagePath || body.contains("navigate(");
        boolean hasEvents = bodyHasEvents(body, jsx);
        cd.isInteractive = !cd.stateVars.isEmpty() || !cd.contextVars.isEmpty() || !cd.liveVars.isEmpty()
            || !cd.callSpecs.isEmpty() || hasEvents || cd.usesPagePath;
        return cd;
    }

    private boolean bodyHasEvents(String code, List<JsxNode> jsx) {
        Matcher m = JSX_REF.matcher(code);
        while (m.find()) {
            if (jsxHasEvents(jsx.get(Integer.parseInt(m.group(1))), jsx)) return true;
        }
        return false;
    }

    private boolean jsxHasEvents(JsxNode node, List<JsxNode> jsx) {
        if (node instanceof Element) {
            Element el = (Element) node;
            for (Attr a : el.attrs()) if (a.name().matches("on[A-Z].*")) return true;
            for (JsxNode c : el.children()) if (jsxHasEvents(c, jsx)) return true;
        } else if (node instanceof Component) {
            Component cp = (Component) node;
            for (Attr a : cp.attrs()) if (a.name().matches("on[A-Z].*")) return true;
            for (JsxNode c : cp.children()) if (jsxHasEvents(c, jsx)) return true;
        } else if (node instanceof Fragment) {
            Fragment fr = (Fragment) node;
            for (JsxNode c : fr.children()) if (jsxHasEvents(c, jsx)) return true;
        } else if (node instanceof Expr) {
            Expr ex = (Expr) node;
            return bodyHasEvents(ex.code(), jsx);
        }
        return false;
    }

    /**
     * Links a file's browser code to the server functions of the whole project (the file's own come first): a call of
     * one defined in another file goes to the server like a call of one in this file, and a private one is an error.
     */
    public static void linkProject(Analysis a, Map<String, FnDef> projectFns) {
        Map<String, FnDef> merged = new HashMap<>(projectFns);
        for (FnDef fn : a.functions()) merged.put(fn.name, fn);
        Analyzer an = new Analyzer(a.rawSource(), a.file());
        for (CompDef c : a.components()) an.markServerCalls(c, merged, a.jsxNodes());
    }

    private void markServerCalls(CompDef comp, Map<String, FnDef> fnByName, List<JsxNode> jsx) {
        for (LiveVar lv : comp.liveVars) scanServerCalls(lv.initCode(), comp, fnByName);
        for (CallSpec cs : comp.callSpecs) if (cs.isCallback()) scanServerCalls(cs.targetCode(), comp, fnByName);
        Matcher m = JSX_REF.matcher(comp.body);
        while (m.find()) walkJsxServerCalls(jsx.get(Integer.parseInt(m.group(1))), comp, fnByName, jsx);
    }

    private void walkJsxServerCalls(JsxNode node, CompDef comp, Map<String, FnDef> fnByName, List<JsxNode> jsx) {
        if (node instanceof Element) {
            Element el = (Element) node;
            for (Attr a : el.attrs()) {
                checkUnsafeAttr(el, a, comp);
                if (a.name().matches("on[A-Z].*") && a.kind().equals("expr")) scanServerCalls(a.value(), comp, fnByName);
            }
            if (el.tag().equalsIgnoreCase("script")) for (JsxNode c : el.children()) checkScriptText(c, comp, el);
            for (JsxNode c : el.children()) walkJsxServerCalls(c, comp, fnByName, jsx);
        } else if (node instanceof Component) {
            Component cp = (Component) node;
            for (Attr a : cp.attrs()) if (a.name().matches("on[A-Z].*") && a.kind().equals("expr")) scanServerCalls(a.value(), comp, fnByName);
            for (JsxNode c : cp.children()) walkJsxServerCalls(c, comp, fnByName, jsx);
        } else if (node instanceof Fragment) {
            Fragment fr = (Fragment) node;
            for (JsxNode c : fr.children()) walkJsxServerCalls(c, comp, fnByName, jsx);
        } else if (node instanceof Expr) {
            Expr ex = (Expr) node;
            Matcher m = JSX_REF.matcher(ex.code());
            while (m.find()) walkJsxServerCalls(jsx.get(Integer.parseInt(m.group(1))), comp, fnByName, jsx);
        }
    }

    /**
     * A data value must never become an inline event handler or a same-origin iframe document: an expression on a
     * lowercase on* attribute (onclick={...}) or on srcdoc is a compile error. Events are camelCase (onClick={...}).
     */
    private void checkUnsafeAttr(Element el, Attr a, CompDef comp) {
        if (!a.kind().equals("expr")) return;
        String lower = a.name().toLowerCase(Locale.ROOT);
        if (lower.startsWith("on") && !a.name().matches("on[A-Z].*")) {
            throw new CompileError("<" + el.tag() + " " + a.name() + "={...}> in <" + comp.name + "> would put data into an inline script; "
                + "use the camelCase event prop (on" + (a.name().length() > 2 ? Character.toUpperCase(a.name().charAt(2)) + a.name().substring(3) : "Click")
                + "={...}) for a handler", file, el.line(), columnOf(el.line(), a.name() + "="));
        }
        if (lower.equals("srcdoc")) {
            throw new CompileError("<" + el.tag() + " srcdoc={...}> in <" + comp.name + "> would render data as a same-origin document; "
                + "use a literal srcdoc=\"...\" or a sandboxed src URL", file, el.line(), columnOf(el.line(), a.name() + "="));
        }
    }

    private static final Pattern STRING_LITERAL = Pattern.compile("\\s*\"(?:[^\"\\\\\\n]|\\\\.)*+\"\\s*");

    /**
     * HTML escaping means nothing to a script: in {@code <script>var id = {id};</script>} the value runs as code
     * ("alert(1)" has no character to escape). Only a literal, or rawHtml(...) as an explicit decision, is allowed.
     */
    private void checkScriptText(JsxNode node, CompDef comp, Element script) {
        if (node instanceof Fragment) {
            for (JsxNode c : ((Fragment) node).children()) checkScriptText(c, comp, script);
        } else if (node instanceof Expr) {
            String code = ((Expr) node).code();
            if (STRING_LITERAL.matcher(code).matches() || code.trim().startsWith("rawHtml(")) return;
            throw new CompileError("<script>{...}</script> in <" + comp.name + "> would run a value as JavaScript (HTML escaping doesn't "
                + "help inside a script); put the value in a data- attribute and read it from there, or write the whole script yourself "
                + "with <script html={...}>", file, ((Expr) node).line() > 0 ? ((Expr) node).line() : script.line(),
                columnOf(((Expr) node).line() > 0 ? ((Expr) node).line() : script.line(), "{"));
        }
    }

    /** 1-based column of needle on a source line, or 1. */
    private int columnOf(int line, String needle) {
        String[] lines = raw.split("\n", -1);
        if (line < 1 || line > lines.length) return 1;
        int col = lines[line - 1].indexOf(needle);
        return col < 0 ? 1 : col + 1;
    }

    private void scanServerCalls(String code, CompDef comp, Map<String, FnDef> fnByName) {
        Matcher m = CALL_RE.matcher(code);
        while (m.find()) {
            FnDef fn = fnByName.get(m.group(1));
            if (fn != null) {
                if (fn.isPrivate) {
                    throw new CompileError("Server function " + fn.name + "() is private and cannot be called from browser code in <"
                        + comp.name + ">; make it public (it becomes a /_lyn/rpc endpoint) or call it from a public function",
                        file, comp.line, 1);
                }
                fn.calledFromHandlers = true;
                comp.usesServer = true;
            }
        }
    }

    /** A guard that ends up on no method would leave the function below it open to everyone without a word. */
    private CompileError looseGuard(String name, int line) {
        return new CompileError("@" + name + " has no effect here: put it directly above the method it is for, "
            + "with only other Lyn annotations in between (no field, class, ';' or other annotation)", file, line, 1);
    }

    /** @Service("billing") */
    static String parseServiceAnn(String inner) {
        Matcher m = Pattern.compile("\\s*(?:value\\s*=\\s*)?\"([a-z][a-z0-9_\\-]*)\"\\s*").matcher(inner);
        if (!m.matches()) throw new IllegalArgumentException("@Service takes a name written out in lowercase, as in @Service(\"billing\")");
        return m.group(1);
    }

    /**
     * @Middleware("audit"), @Middleware({"audit", "tenant"}) or @Middleware(AuditLog.class): names registered with
     * app.middleware(name, mw), or classes (in src/) that implement LynApp.Middleware. Written out, like guards.
     */
    static List<String> parseMiddlewareAnn(String inner) {
        String v = inner.trim();
        int eq = v.indexOf('=');
        if (eq > 0 && v.substring(0, eq).trim().equals("value")) v = v.substring(eq + 1).trim();
        if (v.startsWith("{") && v.endsWith("}")) v = v.substring(1, v.length() - 1);
        List<String> out = new ArrayList<>();
        for (String part : splitArgs(v)) {
            String t = part.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("\"") && t.endsWith("\"") && t.length() >= 2) {
                String name = unquote(t);
                if (!name.matches("[A-Za-z_][A-Za-z0-9_.:-]*")) {
                    throw new IllegalArgumentException("@Middleware takes names such as \"audit\", not " + t);
                }
                out.add(name);
            } else if (t.matches("[A-Za-z_][A-Za-z0-9_.]*\\.class")) {
                out.add(t);
            } else {
                throw new IllegalArgumentException("@Middleware takes a name written out, as in @Middleware(\"audit\"), "
                    + "or a class, as in @Middleware(AuditLog.class), not " + t);
            }
        }
        if (out.isEmpty()) throw new IllegalArgumentException("@Middleware needs a name or a class, as in @Middleware(\"audit\")");
        return out;
    }

    private static RouteAnn parseRouteAnn(String inner) {
        List<String> parts = splitArgs(inner);
        String path = "/";
        List<String> methods = new ArrayList<>(Java8.listOf("GET"));
        for (String p : parts) {
            String t = p.trim();
            if (t.startsWith("\"")) {
                path = unquote(t);
            } else if (t.startsWith("value") || t.startsWith("path")) {
                path = unquote(t.substring(t.indexOf('=') + 1));
            } else if (t.startsWith("methods") || t.startsWith("method")) {
                String v = t.substring(t.indexOf('=') + 1).trim();
                if (v.startsWith("{") && v.endsWith("}")) v = v.substring(1, v.length() - 1);
                methods = new ArrayList<>();
                for (String mp : splitArgs(v)) methods.add(unquote(mp).toUpperCase(Locale.ROOT));
            }
        }
        return new RouteAnn(path, methods);
    }

    private static AuthAnn parseAuthAnn(String inner) {
        List<String> parts = splitArgs(inner);
        if (parts.isEmpty()) return new AuthAnn(null);
        String p = parts.get(0).trim();
        int eq = findTopLevelChar(p, '=');
        String name = eq < 0 ? "value" : p.substring(0, eq).trim();
        if (parts.size() > 1 || !(name.equals("value") || name.equals("ability"))) {
            throw new IllegalArgumentException("@Auth takes one ability, as in @Auth(\"admin\"), not (" + inner.trim() + ")");
        }
        return new AuthAnn(guardText("Auth", eq < 0 ? p : p.substring(eq + 1)));
    }

    private static final Pattern GUARD_TEXT = Pattern.compile("\"(?:[^\"\\\\\\n]|\\\\.)*+\"|'[^'\\n]*+'");

    /**
     * What a guard asks for has to be written out: the compiler reads the source, so a constant would be taken for its
     * own name and the guard would check something else than it says.
     */
    private static String guardText(String ann, String v) {
        String t = v.trim();
        if (!GUARD_TEXT.matcher(t).matches() || unquote(t).trim().isEmpty()) {
            throw new IllegalArgumentException("@" + ann + " needs a text in quotes that isn't empty, not " + t + " (constants and expressions aren't evaluated here)");
        }
        return unquote(t);
    }

    private static RateLimitAnn parseRateAnn(String inner) {
        int max = 60, per = 60;
        for (String p : splitArgs(inner)) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            String v = t.substring(t.indexOf('=') + 1).trim();
            boolean isMax = t.startsWith("max"), isPer = t.startsWith("per") || t.startsWith("window");
            // Skipping what isn't understood would quietly mean the default of 60 calls a minute
            if (t.indexOf('=') < 0 || !(isMax || isPer)) {
                throw new IllegalArgumentException("@RateLimit takes max = N and per = SECONDS, not '" + t + "'");
            }
            int n;
            try { n = Integer.parseInt(v); } catch (NumberFormatException e) {
                throw new IllegalArgumentException("@RateLimit needs a plain number for '" + t + "'");
            }
            if (isMax) max = n; else per = n;
        }
        if (per <= 0) throw new IllegalArgumentException("@RateLimit per must be at least 1 second");
        return new RateLimitAnn(max, per);
    }

    private static PermissionAnn parsePermissionAnn(String inner) {
        String key = "";
        String label = "";
        String group = "";
        String description = "";
        String fallback = "";
        boolean enforce = true;
        for (String p : splitArgs(inner)) {
            String t = p.trim();
            int eq = findTopLevelChar(t, '=');
            if (eq < 0) {
                if (!key.isEmpty()) throw new IllegalArgumentException("@Permission takes one key: repeat the annotation to ask for several, or use \"a|b\" for either");
                key = guardText("Permission", t);
            } else {
                String k = t.substring(0, eq).trim();
                String v = t.substring(eq + 1).trim();
                if ("value".equals(k) || "key".equals(k)) key = guardText("Permission", v);
                else if ("label".equals(k)) label = unquote(v);
                else if ("group".equals(k) || "category".equals(k)) group = unquote(v);
                else if ("description".equals(k)) description = unquote(v);
                else if ("fallback".equals(k)) fallback = unquote(v);
                else if ("enforce".equals(k)) enforce = !"false".equalsIgnoreCase(unquote(v));
                else throw new IllegalArgumentException("@Permission has no option '" + k + "'");
            }
        }
        return new PermissionAnn(key, label, group, description, fallback, enforce);
    }

    private static AdminMeta parseAdminAnn(String inner) {
        String group = "General";
        String type = Admin.ACTION;
        String title = null;
        String description = "";
        String icon = "";
        int order = 100;
        Integer groupOrder = null;
        String ability = null;
        Map<String, Map<String, Object>> fields = new LinkedHashMap<>();
        List<String> columns = new ArrayList<>();
        String confirm = null;
        boolean danger = false;
        Boolean autoLoad = null;
        String submitLabel = null;
        boolean hidden = false;

        for (String p : splitArgs(inner)) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            int eq = findTopLevelChar(t, '=');
            if (eq < 0) throw new IllegalArgumentException("@Admin takes named options such as ability = \"...\", not " + t);
            String k = t.substring(0, eq).trim();
            String v = t.substring(eq + 1).trim();
            if ("group".equals(k)) group = unquote(v);
            else if ("type".equals(k)) type = resolveAdminTypeExpr(v);
            else if ("title".equals(k)) title = unquote(v);
            else if ("description".equals(k)) description = unquote(v);
            else if ("icon".equals(k)) icon = unquote(v);
            else if ("order".equals(k)) order = Integer.parseInt(unquote(v));
            else if ("groupOrder".equals(k)) groupOrder = Integer.valueOf(Integer.parseInt(unquote(v)));
            else if ("ability".equals(k)) ability = guardText("Admin", v);
            else if ("confirm".equals(k)) confirm = unquote(v);
            else if ("danger".equals(k)) danger = "true".equalsIgnoreCase(unquote(v));
            else if ("hidden".equals(k)) hidden = "true".equalsIgnoreCase(unquote(v));
            else if ("submitLabel".equals(k)) submitLabel = unquote(v);
            else if ("autoLoad".equals(k)) {
                String uv = unquote(v);
                if ("true".equalsIgnoreCase(uv)) autoLoad = Boolean.TRUE;
                else if ("false".equalsIgnoreCase(uv)) autoLoad = Boolean.FALSE;
            } else if ("columns".equals(k)) {
                String body = v.startsWith("{") && v.endsWith("}") ? v.substring(1, v.length() - 1) : v;
                for (String c : splitArgs(body)) {
                    String uc = unquote(c).trim();
                    if (!uc.isEmpty()) columns.add(uc);
                }
            } else if ("fields".equals(k)) {
                String body = v.startsWith("{") && v.endsWith("}") ? v.substring(1, v.length() - 1) : v;
                for (String item : splitArgs(body)) {
                    parseAdminFieldSpec(item.trim(), fields);
                }
            } else {
                throw new IllegalArgumentException("@Admin has no option '" + k + "'");
            }
        }
        return new AdminMeta(group, type, title, description, icon, order, groupOrder, ability,
            fields, columns, confirm, danger, autoLoad, submitLabel, hidden);
    }

    private static String resolveAdminTypeExpr(String raw) {
        String t = raw.trim();
        if (t.startsWith("\"") || t.startsWith("'")) return unquote(t);
        int dot = t.lastIndexOf('.');
        String constName = dot >= 0 ? t.substring(dot + 1).trim() : t;
        if ("TABLE".equals(constName)) return Admin.TABLE;
        if ("STATS".equals(constName)) return Admin.STATS;
        if ("FORM".equals(constName)) return Admin.FORM;
        if ("ACTION".equals(constName)) return Admin.ACTION;
        if ("LOG".equals(constName)) return Admin.LOG;
        if ("DETAIL".equals(constName)) return Admin.DETAIL;
        if ("CHART".equals(constName)) return Admin.CHART;
        if ("IMPORT".equals(constName)) return Admin.IMPORT;
        if ("CUSTOM".equals(constName)) return Admin.CUSTOM;
        return unquote(t);
    }

    private static void parseAdminFieldSpec(String item, Map<String, Map<String, Object>> out) {
        int open = item.indexOf('(');
        if (open < 0) return;
        int[] end = new int[1];
        String inner = readParens(item, open, end);
        String name = null;
        Map<String, Object> spec = new LinkedHashMap<>();
        for (String arg : splitArgs(inner)) {
            int eq = findTopLevelChar(arg, '=');
            if (eq < 0) continue;
            String k = arg.substring(0, eq).trim();
            String v = arg.substring(eq + 1).trim();
            if ("name".equals(k)) name = unquote(v);
            else if ("type".equals(k)) spec.put("type", unquote(v));
            else if ("label".equals(k)) spec.put("label", unquote(v));
            else if ("placeholder".equals(k)) spec.put("placeholder", unquote(v));
            else if ("help".equals(k)) spec.put("help", unquote(v));
            else if ("defaultValue".equals(k) || "default".equals(k)) {
                String uv = unquote(v);
                if ("true".equals(v)) spec.put("default", Boolean.TRUE);
                else if ("false".equals(v)) spec.put("default", Boolean.FALSE);
                else spec.put("default", uv);
            } else if ("required".equals(k)) {
                String uv = unquote(v);
                if ("true".equalsIgnoreCase(uv)) spec.put("required", Boolean.TRUE);
                else if ("false".equalsIgnoreCase(uv)) spec.put("required", Boolean.FALSE);
            } else if ("min".equals(k)) spec.put("min", unquote(v));
            else if ("max".equals(k)) spec.put("max", unquote(v));
            else if ("step".equals(k)) spec.put("step", unquote(v));
            else if ("rows".equals(k)) {
                try { spec.put("rows", Integer.parseInt(unquote(v))); } catch (NumberFormatException ignored) {}
            } else if ("options".equals(k)) {
                String body = v.startsWith("{") && v.endsWith("}") ? v.substring(1, v.length() - 1) : v;
                List<Map<String, Object>> opts = new ArrayList<>();
                for (String o : splitArgs(body)) {
                    String uo = unquote(o);
                    int eqPos = uo.indexOf('=');
                    if (eqPos > 0) {
                        opts.add(Java8.linkedMap("value", uo.substring(0, eqPos), "label", uo.substring(eqPos + 1)));
                    } else {
                        opts.add(Java8.linkedMap("value", uo, "label", uo));
                    }
                }
                spec.put("options", opts);
            }
        }
        if (name != null && !name.isEmpty()) {
            out.put(name, spec);
        }
    }

    private static String extractLastJavadocSummary(String src, int from, int to) {
        if (to <= from) return "";
        String chunk = src.substring(from, to);
        int start = chunk.lastIndexOf("/**");
        if (start < 0) return "";
        int end = chunk.indexOf("*/", start + 3);
        if (end < 0) return "";
        String body = chunk.substring(start + 3, end);
        for (String line : body.split("\\r?\\n")) {
            String clean = line.replaceAll("^[\\s*]+", "").trim();
            if (clean.isEmpty() || clean.startsWith("@")) continue;
            return clean;
        }
        return "";
    }

    private static List<Param> parseParams(String raw) {
        List<Param> out = new ArrayList<>();
        if (Java8.isBlank(raw)) return out;
        for (String part : splitArgs(raw)) {
            String p = part.trim();
            String defExpr = null;
            int eq = findTopLevelChar(p, '=');
            if (eq >= 0) {
                defExpr = p.substring(eq + 1).trim();
                p = p.substring(0, eq).trim();
            }
            int lastSp = p.lastIndexOf(' ');
            if (lastSp > 0) {
                String type = p.substring(0, lastSp).trim();
                String name = p.substring(lastSp + 1).trim();
                out.add(new Param(type, name, defExpr));
            } else if (!p.isEmpty()) {
                out.add(new Param("Object", p, defExpr));
            }
        }
        return out;
    }

    /**
     * Whether code is one call of fn and nothing else: `state(5)`, also over several lines (`state(\n 5)`) or with a
     * line separator in a string, never `state(1) + other(2)`.
     */
    public static boolean isWholeCall(String code, String fn) {
        String t = code.trim();
        if (!t.startsWith(fn)) return false;
        int open = skipWsAndComments(t, fn.length());
        if (open >= t.length() || t.charAt(open) != '(') return false;
        return findMatchingDelim(t, open, '(', ')') == t.length() - 1;
    }

    public static String extractCallArgs(String callExpr) {
        int open = callExpr.indexOf('(');
        if (open < 0) return "";
        int[] end = new int[1];
        return readParens(callExpr, open, end).trim();
    }

    public static String unquote(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'")))) {
            return t.substring(1, t.length() - 1);
        }
        return t;
    }

    public static int skipWsAndComments(String s, int pos) {
        int len = s.length();
        while (pos < len) {
            char c = s.charAt(pos);
            if (Character.isWhitespace(c)) { pos++; continue; }
            if (c == '/' && pos + 1 < len && s.charAt(pos + 1) == '/') {
                while (pos < len && s.charAt(pos) != '\n') pos++;
                continue;
            }
            if (c == '/' && pos + 1 < len && s.charAt(pos + 1) == '*') {
                pos += 2;
                while (pos + 1 < len && !(s.charAt(pos) == '*' && s.charAt(pos + 1) == '/')) pos++;
                pos = Math.min(len, pos + 2);
                continue;
            }
            break;
        }
        return pos;
    }

    public static int findMatchingBrace(String s, int openPos) {
        return findMatchingDelim(s, openPos, '{', '}');
    }

    public static String readParens(String s, int openPos, int[] nextOut) {
        int close = findMatchingDelim(s, openPos, '(', ')');
        if (close < 0) { nextOut[0] = s.length(); return s.substring(openPos + 1); }
        nextOut[0] = close + 1;
        return s.substring(openPos + 1, close);
    }

    public static int findMatchingDelim(String s, int openPos, char open, char close) {
        int depth = 0, len = s.length(), i = openPos;
        while (i < len) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < len && s.charAt(i + 1) == '/') {
                while (i < len && s.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '/' && i + 1 < len && s.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < len && !(s.charAt(i) == '*' && s.charAt(i + 1) == '/')) i++;
                i += 2;
                continue;
            }
            if (c == '"' || c == '\'') {
                i++;
                while (i < len) {
                    char cc = s.charAt(i++);
                    if (cc == '\\' && i < len) { i++; continue; }
                    if (cc == c) break;
                }
                continue;
            }
            if (c == open) depth++;
            else if (c == close) {
                depth--;
                if (depth == 0) return i;
            }
            i++;
        }
        return -1;
    }

    public static List<String> splitTopStatements(String body) {
        List<String> out = new ArrayList<>();
        for (Flow.Stmt s : new Flow.Parser(Flow.blankComments(body)).list(0, body.length(), null)) out.add(body.substring(s.from, s.to).trim());
        return out;
    }

    public static String readStatement(String s, int start, int[] nextOut) {
        int pd = 0, bd = 0, sd = 0, len = s.length(), i = start;
        boolean sawBlock = false;
        while (i < len) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < len && s.charAt(i + 1) == '/') {
                while (i < len && s.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '/' && i + 1 < len && s.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < len && !(s.charAt(i) == '*' && s.charAt(i + 1) == '/')) i++;
                i += 2;
                continue;
            }
            if (c == '"' || c == '\'') {
                i++;
                while (i < len) {
                    char cc = s.charAt(i++);
                    if (cc == '\\' && i < len) { i++; continue; }
                    if (cc == c) break;
                }
                continue;
            }
            if (c == '(') pd++;
            else if (c == ')') pd = Math.max(0, pd - 1);
            else if (c == '[') sd++;
            else if (c == ']') sd = Math.max(0, sd - 1);
            else if (c == '{') { bd++; sawBlock = true; }
            else if (c == '}') {
                bd = Math.max(0, bd - 1);
                if (bd == 0 && pd == 0 && sd == 0 && sawBlock) {
                    String prefix = s.substring(start, i + 1).trim();
                    if (prefix.startsWith("if") || prefix.startsWith("try") || prefix.startsWith("for") || prefix.startsWith("while")) {
                        int nxt = skipWsAndComments(s, i + 1);
                        if (nxt < len && (s.startsWith("else", nxt) || s.startsWith("catch", nxt) || s.startsWith("finally", nxt))) {
                            i++;
                            continue;
                        }
                        nextOut[0] = i + 1;
                        return s.substring(start, i + 1);
                    }
                }
            } else if (c == ';' && pd == 0 && bd == 0 && sd == 0) {
                nextOut[0] = i + 1;
                return s.substring(start, i + 1);
            }
            i++;
        }
        nextOut[0] = len;
        return s.substring(start);
    }

    public static List<String> splitArgs(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || Java8.isBlank(raw)) return out;
        int pd = 0, bd = 0, sd = 0, ad = 0, len = raw.length(), start = 0;
        for (int i = 0; i < len; i++) {
            char c = raw.charAt(i);
            if (c == '"' || c == '\'') {
                i++;
                while (i < len) {
                    char cc = raw.charAt(i);
                    if (cc == '\\') { i += 2; continue; }
                    if (cc == c) break;
                    i++;
                }
                continue;
            }
            if (c == '(') pd++;
            else if (c == ')') pd = Math.max(0, pd - 1);
            else if (c == '{') bd++;
            else if (c == '}') bd = Math.max(0, bd - 1);
            else if (c == '[') sd++;
            else if (c == ']') sd = Math.max(0, sd - 1);
            else if (c == '<') ad++;
            else if (c == '>') ad = Math.max(0, ad - 1);
            else if (c == ',' && pd == 0 && bd == 0 && sd == 0 && ad == 0) {
                String seg = raw.substring(start, i).trim();
                if (!seg.isEmpty()) out.add(seg);
                start = i + 1;
            }
        }
        String tail = raw.substring(start).trim();
        if (!tail.isEmpty()) out.add(tail);
        return out;
    }

    private static int findTopLevelChar(String s, char target) {
        int pd = 0, bd = 0, sd = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') {
                i++;
                while (i < s.length() && s.charAt(i) != c) {
                    if (s.charAt(i) == '\\') i++;
                    i++;
                }
                continue;
            }
            if (c == '(') pd++;
            else if (c == ')') pd--;
            else if (c == '{') bd++;
            else if (c == '}') bd--;
            else if (c == '[') sd++;
            else if (c == ']') sd--;
            else if (c == target && pd == 0 && bd == 0 && sd == 0) return i;
        }
        return -1;
    }

    private static int lineAt(String s, int pos) {
        int l = 1;
        for (int i = 0; i < pos && i < s.length(); i++) if (s.charAt(i) == '\n') l++;
        return l;
    }
}
