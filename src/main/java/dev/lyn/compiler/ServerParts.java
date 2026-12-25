package dev.lyn.compiler;

import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.Flow.*;
import dev.lyn.compiler.JsxAst.*;
import dev.lyn.util.Java8;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The conditions inside expressions, markup and handlers, as {@link Flow} follows those of an if: in
 * {@code {may && n < 5 ? code : ""}} the server answers {@code may}, the browser gets the answer (a {@link Flag}), and
 * {@code code} is sent only where the server's part allows it. In a list, {@code map(rows, r -> r.open && n < 5 ? code : "")}
 * sends what stands outside of the rows when one of them shows it.
 *
 * <p>The same walk writes the browser's code (js) and finds what it needs, with the ways to it (caps).
 */
final class ServerParts {
    private final Flow flow;

    ServerParts(Flow flow) { this.flow = flow; }

    // ---------------------------------------------------------------------------------------------------------------
    // Where code stands

    /** The names around a piece of code. The same code in the same place has the same one, so its conditions keep their flags. */
    private static final class At {
        final Map<String, Val> env;                  // the component's locals
        final Map<String, Val> all;                  // and the code's own: lambda parameters, a handler's variables
        final boolean handler;
        final Set<String> own;
        final Map<String, Loop> rows;                // parameters that are a row of a list the server has
        final Map<String, String> defs = new HashMap<>(); // own names with one value: its code
        final Loop loop;                             // the innermost such list
        final Map<String, At> inner = new HashMap<>();
        final Map<String, Bool> tests = new HashMap<>();

        At(Map<String, Val> env, At outer, boolean handler, Collection<String> names, Loop loop) {
            this.env = env;
            this.handler = handler;
            this.loop = loop != null ? loop : outer != null ? outer.loop : null;
            own = outer != null ? new HashSet<>(outer.own) : new HashSet<String>();
            rows = outer != null ? new HashMap<>(outer.rows) : new HashMap<String, Loop>();
            all = names.isEmpty() && outer == null ? env : new LinkedHashMap<>(outer != null ? outer.all : env);
            if (outer != null) defs.putAll(outer.defs);
            for (String n : names) {
                own.add(n);
                rows.remove(n);
                defs.remove(n);
                Val v = new Val(V.OWN, n, null);
                v.state = v.live = true;
                all.put(n, v);
            }
            if (loop != null) rows.put(loop.row, loop);
        }

        At inside(String key, boolean handler, Collection<String> names, Loop loop) {
            At at = inner.get(key);
            if (at == null) inner.put(key, at = new At(env, this, this.handler || handler, names, loop));
            return at;
        }
    }

    /** `map(list, row -> ...)` with a list the server has all rows of. */
    private static final class Loop {
        final String row, params, list;
        final At at;                                 // where list stands
        final Loop outer;
        final Map<Integer, Flag> gates = new HashMap<>();
        Loop(String row, String params, String list, At at, Loop outer) { this.row = row; this.params = params; this.list = list; this.at = at; this.outer = outer; }
    }

    /** One walk: for the browser's code (here is null), or for what it needs, on the way that leads to it. */
    private static final class Run {
        final Map<String, Val> here;
        final int way, entry;                        // entry: the way to the outermost list
        final Loop loop;
        Run(Map<String, Val> here, int way, int entry, Loop loop) { this.here = here; this.way = way; this.entry = entry; this.loop = loop; }
        boolean js() { return here == null; }
        Run on(int way) { return way == this.way ? this : new Run(here, way, entry, loop); }
        Run in(Loop l) { return l == null || js() ? this : new Run(here, way, loop == null ? way : entry, l); }
    }

    /** What the server computes for a flag of this class: a condition, or whether a row of a list needs something. */
    static final class Part {
        final String code;
        final At at;
        final Loop loop;                             // a gate: for a row of it
        final int way;
        Part(String code, At at, Loop loop, int way) { this.code = code; this.at = at; this.loop = loop; this.way = way; }
    }

    private final Map<Map<String, Val>, Map<String, At>> roots = new IdentityHashMap<>();
    private final Map<String, Flag> shared = new HashMap<>();
    /** What this list of values needs computed before it, in order, and on which ways (null: always). */
    private final Map<Flag, Integer> steps = new LinkedHashMap<>();

    private At root(Map<String, Val> env, boolean handler, String code) {
        Collection<String> own = handler ? Flow.declaredIn(code) : Collections.<String>emptySet();
        return roots.computeIfAbsent(env, e -> new HashMap<>()).computeIfAbsent(own.isEmpty() ? String.valueOf(handler) : "=>" + code, k -> new At(env, null, handler, own, null));
    }

    /** code as the browser runs it. */
    String js(String code, Map<String, Val> env, boolean handler) {
        code = Flow.blankComments(code);
        return go(code, root(env, handler, code), new Run(null, Bdd.TRUE, Bdd.TRUE, null));
    }

    /** What the browser's code needs, on this way. */
    void caps(String code, boolean handler, Map<String, Val> env, Map<String, Val> here, int way) {
        code = Flow.blankComments(code);
        go(code, root(env, handler, code), new Run(here, handler ? flow.server(way) : way, Bdd.TRUE, null));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The walk

    private String go(String code, At at, Run run) {
        if (run.way == Bdd.FALSE) return code;
        int from = 0, to = code.length();
        while (from < to && Character.isWhitespace(code.charAt(from))) from++;
        while (to > from && Character.isWhitespace(code.charAt(to - 1))) to--;
        if (from == to) return code;
        return code.substring(0, from) + expression(code.substring(from, to), at, run) + code.substring(to);
    }

    private String expression(String code, At at, Run run) {
        if (code.charAt(0) == '(' && Flow.whole(code)) return "(" + go(code.substring(1, code.length() - 1), at, run) + ")";
        int arrow = JavaToJs.findLambdaArrow(code), assign = JavaToJs.findTopLevelAssignment(code);
        if (arrow >= 0 && (assign < 0 || assign > arrow)) return lambda(code, arrow, at, run, null);
        if (assign >= 0) return text(code.substring(0, assign + 1), at, run) + go(code.substring(assign + 1), at, run);
        String[] t = JavaToJs.splitTernary(code);
        if (t != null) {
            Bool[] is = new Bool[1];
            String c = test(t[0], at, run, is);
            return c + " ?" + go(t[1], at, along(run, at, is[0], true)) + ":" + go(t[2], at, along(run, at, is[0], false));
        }
        if (Flow.topLevel(code, "||") >= 0 || Flow.topLevel(code, "&&") >= 0) return test(code, at, run, new Bool[1]);
        return pieces(code, at, run);
    }

    /** The way on which b is yes (or no). A handler runs later: what state decides at one moment says nothing of the next. */
    private Run along(Run run, At at, Bool b, boolean yes) {
        if (run.js()) return run;
        int when = flow.when(b)[yes ? 0 : 1];
        return run.on(flow.along(run.way, at.handler ? flow.server(when) : when));
    }

    /** A condition; is[0] says when it is true. */
    private String test(String code, At at, Run run, Bool[] is) {
        Bool b = is[0] = bool(run.js() ? code : inlined(code, at), at);
        if (run.js() && !decided(b)) return operands(code, at, run);
        return condition(b, at, run);
    }

    private static boolean decided(Bool b) { return b.op == 'S' ? b.flag != null : b.op != 'V' && b.a != null && (decided(b.a) || b.b != null && decided(b.b)) || b.choice != null && (decided(b.choice[0]) || decided(b.choice[1]) || decided(b.choice[2])); }

    private static final Pattern ALLOWED = Pattern.compile("(?:isAllowed|is_allowed|(?:dev\\.lyn\\.)?Permissions\\.allowed)\\s*\\(\\s*\"[^\"\\\\]*\"\\s*\\)");

    /** `isAllowed("tasks.edit")`: the browser asks that itself, as the page's permissions can change when a link is followed. */
    private static boolean asked(Part p, At at) {
        if (p == null || p.loop != null) return false;
        String code = Flow.bare(p.code);
        Val v = at.own.contains(code) ? null : at.env.get(code);
        return ALLOWED.matcher(v != null && v.kind == V.LEAF && v.code != null && !v.var.isEmpty() ? Flow.bare(v.code) : code).matches();
    }

    private String condition(Bool b, At at, Run run) {
        if (run.way == Bdd.FALSE) return "";
        switch (b.op) {
            case 'S':
                if (b.flag == null) return "(" + operands(flow.text(b), at, run) + ")";
                if (!run.js()) {
                    ask(b.flag, run);
                    if (asked(b.flag.part, at)) return "";
                    flow.send("__pMap.put(\"" + b.flag.name() + "\", " + b.flag.name() + ");\n", out(run));
                }
                return asked(b.flag.part, at) ? "(" + operands(b.flag.part.code, at, run) + ")" : b.flag.name();
            case 'K': return String.valueOf(b.value);
            case 'V':
                if (b.choice == null) return "(" + operands(flow.text(b), at, run) + ")";
                return "((" + condition(b.choice[0], at, run) + ") ? (" + condition(b.choice[1], at, along(run, at, b.choice[0], true)) + ") : ("
                    + condition(b.choice[2], at, along(run, at, b.choice[0], false)) + "))";
            case 'R': return "(" + operands(flow.text(b), at, run) + ")";
            case '!': return "!(" + condition(b.a, at, run) + ")";
            case '^': return "(!(" + condition(b.a, at, run) + ") != !(" + condition(b.b, at, run) + "))";
            default: return "(" + condition(b.a, at, run) + ") " + b.op + b.op + " (" + condition(b.b, at, b.eager ? run : along(run, at, b.a, b.op == '&')) + ")";
        }
    }

    /** The parts of a condition that stays the browser's. */
    private String operands(String code, At at, Run run) {
        if (JavaToJs.splitTernary(code) == null && JavaToJs.findTopLevelAssignment(code) < 0 && JavaToJs.findLambdaArrow(code) < 0) {
            for (String op : new String[] { "||", "&&" }) {
                int i = Flow.topLevel(code, op);
                if (i >= 0) return go(code.substring(0, i), at, run) + op + go(code.substring(i + 2), at, run);
            }
        }
        String bare = code.trim();
        return bare.isEmpty() || Flow.topLevel(bare, "||") >= 0 || Flow.topLevel(bare, "&&") >= 0 ? text(code, at, run) : go(code, at, run);
    }

    // Helpers whose lambda gets the rows of the list before it
    private static final Set<String> EACH = Java8.setOf("map", "filter", "find", "any", "count");
    private static final Pattern STARTS = Pattern.compile("(if|for|while|switch|do|try|synchronized|return)\\b");

    /** Code without an operator of its own to follow: what is in its parentheses, one by one. */
    private String pieces(String code, At at, Run run) {
        StringBuilder out = new StringBuilder();
        int from = 0;
        String called = null;
        for (int i = 0; i < code.length(); ) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') { i = JavaToJs.skipQuoted(code, i); called = null; continue; }
            if (c == '/' && i + 1 < code.length() && (code.charAt(i + 1) == '/' || code.charAt(i + 1) == '*')) { i = Analyzer.skipWsAndComments(code, i); continue; }
            if (Character.isJavaIdentifierStart(c)) {
                int e = i, before = i - 1;
                while (e < code.length() && Character.isJavaIdentifierPart(code.charAt(e))) e++;
                String word = code.substring(i, e);
                if (word.equals("__lyn_jsx__")) {
                    int close = code.indexOf(')', e);
                    out.append(text(code.substring(from, i), at, run));
                    JsxNode node = markup(flow.jsx.get(Integer.parseInt(code.substring(e + 1, close).trim())), at, run);
                    if (run.js()) {
                        out.append("__lyn_jsx__(").append(flow.jsx.size()).append(')');
                        flow.jsx.add(node);
                    }
                    i = from = close + 1;
                    continue;
                }
                while (before >= 0 && Character.isWhitespace(code.charAt(before))) before--;
                boolean member = before >= 0 && code.charAt(before) == '.';
                called = member || flow.fileFunction(word) ? null : word;
                i = e;
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                int end = Analyzer.findMatchingDelim(code, i, c, c == '(' ? ')' : c == '[' ? ']' : '}');
                if (end < 0) break;
                if (c == '{' && JavaToJs.splitTopLevel(code.substring(i + 1, end), ';').size() > 1) { i = end + 1; continue; } // (not a list of values)
                out.append(text(code.substring(from, i + 1), at, run));
                List<String> args = JavaToJs.splitTopLevel(code.substring(i + 1, end), ',');
                for (int k = 0; k < args.size(); k++) {
                    if (k > 0) out.append(',');
                    String arg = args.get(k);
                    int arrow = k == 1 && c == '(' && called != null && EACH.contains(called) ? JavaToJs.findLambdaArrow(arg) : -1;
                    out.append(arrow >= 0 ? lambda(arg, arrow, at, run, args.get(0)) : go(arg, at, run));
                }
                i = from = end;
                called = null;
                i++;
                continue;
            }
            if (!Character.isWhitespace(c)) called = null;
            i++;
        }
        return out.append(text(code.substring(from), at, run)).toString();
    }

    private String text(String code, At at, Run run) {
        if (run.way == Bdd.FALSE || code.isEmpty()) return code;
        int[] out = { -2 };
        return flow.names(code, at.handler, at.own, (n, h) -> {
            Val v = at.env.get(n);
            if (v == null) return n;
            if (run.js()) return n.startsWith("#") ? n : flow.key(v);
            if (out[0] == -2) out[0] = out(run);
            flow.caps(v, run.here, h ? flow.server(out[0]) : out[0]);
            return n;
        });
    }

    private String lambda(String code, int arrow, At at, Run run, String list) {
        String head = code.substring(0, arrow), params = Flow.bare(head), body = code.substring(arrow + 2);
        List<String> names = new ArrayList<>();
        for (String p : params.split(",")) if (!p.trim().isEmpty()) names.add(p.trim().substring(p.trim().lastIndexOf(' ') + 1));
        At in = at.inner.get(code);
        if (in == null) {
            Loop loop = list != null && names.size() == 1 ? loop(names.get(0), head.trim(), list, at) : null;
            if (Flow.bare(body).startsWith("{")) names.addAll(Flow.declaredIn(body));
            in = at.inside(code, false, names, loop);
        }
        Run r = in.loop != at.loop ? run.in(in.loop) : run;
        String b = body.trim();
        return head + "-> " + (b.startsWith("{") && b.endsWith("}") ? "{" + block(b.substring(1, b.length() - 1), in, r) + "}" : go(b, in, r));
    }

    private JsxNode markup(JsxNode node, At at, Run run) {
        if (node instanceof Expr) return new Expr(go(((Expr) node).code(), at, run), ((Expr) node).line());
        if (node instanceof JsxAst.Fragment) return new JsxAst.Fragment(markup(((JsxAst.Fragment) node).children(), at, run), ((JsxAst.Fragment) node).line());
        if (node instanceof Element) {
            Element el = (Element) node;
            Run r = allowed(el.attrs(), at, run);
            return new Element(el.tag(), attributes(el.attrs(), at, run, r), markup(el.children(), at, r), el.line());
        }
        if (node instanceof Component) {
            Component cp = (Component) node;
            Run r = allowed(cp.attrs(), at, run);
            return new Component(cp.name(), attributes(cp.attrs(), at, run, r), markup(cp.children(), at, r), cp.line());
        }
        return node;
    }

    private List<JsxNode> markup(List<JsxNode> nodes, At at, Run run) {
        List<JsxNode> out = new ArrayList<>();
        for (JsxNode n : nodes) out.add(markup(n, at, run));
        return out;
    }

    private List<Attr> attributes(List<Attr> attrs, At at, Run run, Run allowed) {
        List<Attr> out = new ArrayList<>();
        for (Attr a : attrs) {
            if (!a.kind().equals("expr")) { out.add(a); continue; }
            Run r = a.name().equals("permission") ? run : allowed;
            At in = at;
            if (Flow.isEvent(a)) {
                in = at.inside("on " + a.value(), true, Flow.declaredIn(a.value()), null);
                if (!r.js()) r = r.on(flow.server(r.way));
            }
            out.add(new Attr(a.name(), a.kind(), go(a.value(), in, r), a.line()));
        }
        return out;
    }

    /** What an element with permission="..." has in it, only somebody with the permission needs. */
    private Run allowed(List<Attr> attrs, At at, Run run) {
        for (Attr a : attrs) {
            if (run.js() || !a.name().equals("permission") || a.kind().equals("bool")) continue;
            Bool b = bool("isAllowed(str(" + (a.kind().equals("expr") ? a.value() : dev.lyn.json.LynJson.quote(a.value())) + "))", at);
            if (b.flag == null) continue;
            ask(b.flag, run);
            run = along(run, at, b, true);
        }
        return run;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Statements: a handler's, or those of a lambda with { }

    private String block(String code, At at, Run run) {
        StringBuilder out = new StringBuilder();
        for (int pos = 0; pos < code.length(); ) {
            int start = Analyzer.skipWsAndComments(code, pos);
            out.append(code, pos, start);
            if (start >= code.length()) break;
            int end = Math.max(start + 1, JavaToJs.stmtEnd(code, start));
            String st = code.substring(start, end);
            if (!at.handler) define(st, code, at);
            Run[] after = { run };
            out.append(statement(st, at, run, after));
            run = after[0];
            pos = end;
        }
        return out.toString();
    }

    /** `boolean show = r.open && n < 5;`: a condition on show is one on these. */
    private static void define(String st, String block, At at) {
        JavaToJs.Decl d = JavaToJs.parseDecl(st.endsWith(";") ? st.substring(0, st.length() - 1) : st, false);
        if (d == null || d.names.size() != 1 || d.inits.get(0) == null || !at.own.contains(d.names.get(0))) return;
        String name = d.names.get(0);
        // (its declaration is one assignment)
        int times = 0;
        Matcher m = Pattern.compile("(?<![\\w$.])" + Pattern.quote(name) + "\\s*(?:[-+*/%&|^]?=(?!=)|\\+\\+|--)|(?:\\+\\+|--)\\s*" + Pattern.quote(name) + "(?![\\w$])").matcher(block);
        while (m.find()) times++;
        if (times > 1) return;
        at.defs.put(name, d.inits.get(0));
    }

    private String statement(String st, At at, Run run, Run[] after) {
        if (run.way == Bdd.FALSE) return st;
        if (st.startsWith("{")) {
            int end = Analyzer.findMatchingBrace(st, 0);
            if (end < 0) return text(st, at, run);
            return "{" + block(st.substring(1, end), at, run) + "}" + st.substring(end + 1);
        }
        Matcher m = STARTS.matcher(st);
        String word = m.lookingAt() ? m.group(1) : "";
        int open = word.isEmpty() ? -1 : Analyzer.skipWsAndComments(st, word.length());
        int close = open >= 0 && open < st.length() && st.charAt(open) == '(' ? Analyzer.findMatchingDelim(st, open, '(', ')') : -1;
        switch (word) {
            case "return": {
                boolean semi = st.endsWith(";");
                return "return" + go(st.substring(6, st.length() - (semi ? 1 : 0)), at, run) + (semi ? ";" : "");
            }
            case "if": {
                if (close < 0) break;
                Bool[] is = new Bool[1];
                String c = test(st.substring(open + 1, close), at, run, is);
                Run yes = along(run, at, is[0], true), no = along(run, at, is[0], false);
                int from = Analyzer.skipWsAndComments(st, close + 1), to = JavaToJs.stmtEnd(st, from), e = Analyzer.skipWsAndComments(st, to);
                String then = st.substring(from, to), other = st.startsWith("else", e) ? st.substring(Analyzer.skipWsAndComments(st, e + 4)) : null;
                Run[] ignored = new Run[1];
                String out = "if (" + c + ") " + statement(then, at, yes, ignored) + (other == null ? st.substring(to) : " else " + statement(other, at, no, ignored));
                boolean a = leaves(then), b = other != null && leaves(other);
                if (a != b) after[0] = a ? no : yes;
                return out;
            }
            case "for": {
                if (close < 0) break;
                String head = st.substring(open + 1, close), body = st.substring(close + 1);
                int colon = JavaToJs.topLevelColon(head);
                if (JavaToJs.splitTopLevel(head, ';').size() > 1 || colon < 0) {
                    List<String> parts = new ArrayList<>();
                    for (String p : JavaToJs.splitTopLevel(head, ';')) parts.add(go(p, at, run));
                    return "for (" + String.join(";", parts) + ")" + body(body, at, run);
                }
                String name = head.substring(0, colon).trim();
                name = name.substring(name.lastIndexOf(' ') + 1);
                At in = at.inner.get(st);
                if (in == null) in = at.inside(st, false, Collections.singletonList(name), loop(name, name, head.substring(colon + 1), at));
                return "for (" + head.substring(0, colon + 1) + go(head.substring(colon + 1), at, run) + ")" + body(body, in, in.loop != at.loop ? run.in(in.loop) : run);
            }
            case "while":
                if (close < 0) break;
                return "while (" + go(st.substring(open + 1, close), at, run) + ")" + body(st.substring(close + 1), at, run);
            case "": {
                boolean semi = st.endsWith(";");
                return go(st.substring(0, st.length() - (semi ? 1 : 0)), at, run) + (semi ? ";" : "");
            }
            case "switch": {
                int brace = close < 0 ? -1 : Analyzer.skipWsAndComments(st, close + 1);
                int end = brace < 0 || brace >= st.length() || st.charAt(brace) != '{' ? -1 : Analyzer.findMatchingBrace(st, brace);
                if (end < 0) break;
                String subject = st.substring(open + 1, close);
                return "switch (" + go(subject, at, run) + ") {" + cases(subject, st.substring(brace + 1, end), at, run) + "}" + st.substring(end + 1);
            }
            case "do":
            case "try": {
                // The blocks one after the other: try { } catch (Exception e) { } finally { }
                StringBuilder out = new StringBuilder();
                int from = 0;
                for (int i = 0; i < st.length(); i++) {
                    char c = st.charAt(i);
                    if (c == '"' || c == '\'') { i = JavaToJs.skipQuoted(st, i) - 1; continue; }
                    if (c != '{') continue;
                    int end = Analyzer.findMatchingBrace(st, i);
                    if (end < 0) break;
                    out.append(text(st.substring(from, i + 1), at, run)).append(block(st.substring(i + 1, end), at, run));
                    i = from = end;
                }
                return out.append(text(st.substring(from), at, run)).toString();
            }
            default: break;
        }
        return text(st, at, run);
    }

    private static final Pattern LITERAL = Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)'|-?\\d+");

    /** The cases of a switch: what one of them does is needed where the subject is one of its labels, or the case before runs on into it. */
    private String cases(String subject, String code, At at, Run run) {
        List<String> all = new ArrayList<>(); // the labels of all cases, or null in it: one that isn't a literal
        for (int pos = Analyzer.skipWsAndComments(code, 0); pos < code.length(); ) pos = label(code, pos, all, new boolean[2]);
        StringBuilder out = new StringBuilder();
        List<String> now = new ArrayList<>();
        boolean[] rest = { false };                  // default is one of them
        Run in = run;
        for (int pos = 0; pos < code.length(); ) {
            int start = Analyzer.skipWsAndComments(code, pos);
            out.append(code, pos, start);
            if (start >= code.length()) break;
            boolean[] arrow = { false, false };
            int to = label(code, start, now, arrow);
            if (arrow[0]) {
                rest[0] |= code.startsWith("default", start);
                in = all.contains(null) ? run : cased(subject, rest[0] ? all : now, now, rest[0], at, run);
                out.append(text(code.substring(start, to), at, run));
                pos = to;
                if (!arrow[1]) continue;
                start = Analyzer.skipWsAndComments(code, to);
                out.append(code, to, start);
                to = Math.max(start, JavaToJs.stmtEnd(code, start));
            }
            String st = code.substring(start, to);
            Run[] after = { in };
            out.append(statement(st, at, in, after));
            in = after[0];
            if (arrow[1] || leaves(st)) {
                now.clear();
                rest[0] = false;
            }
            pos = to;
        }
        return out.toString();
    }

    private Run cased(String subject, List<String> all, List<String> now, boolean rest, At at, Run run) {
        StringBuilder is = new StringBuilder();
        for (String l : all) if (!rest || !now.contains(l)) is.append(is.length() == 0 ? "" : " || ").append("eq(").append(subject).append(", ").append(l).append(')');
        if (is.length() == 0 || run.js()) return run;
        Bool b = bool(is.toString(), at);
        asks(b, run);
        return along(run, at, b, !rest);
    }

    private void asks(Bool b, Run run) {
        if (b.flag != null) ask(b.flag, run);
        if (b.a != null) asks(b.a, run);
        if (b.b != null) asks(b.b, run);
    }

    /** Where the label at from ends (is[0]; with an arrow: is[1]), or the statement there. */
    private static int label(String code, int from, List<String> labels, boolean[] is) {
        boolean other = code.startsWith("default", from);
        if (other || code.startsWith("case", from) && from + 4 < code.length() && !Character.isJavaIdentifierPart(code.charAt(from + 4))) {
            int[] arrow = new int[1];
            int colon = JavaToJs.caseLabelEnd(code, from + (other ? 7 : 4), arrow);
            if (colon >= 0) {
                is[0] = true;
                is[1] = arrow[0] == 1;
                if (!other) for (String l : JavaToJs.splitTopLevel(code.substring(from + 4, colon), ',')) labels.add(LITERAL.matcher(l.trim()).matches() ? l.trim() : null);
                return Analyzer.skipWsAndComments(code, colon + (is[1] ? 2 : 1));
            }
        }
        return Analyzer.skipWsAndComments(code, Math.max(from + 1, JavaToJs.stmtEnd(code, from)));
    }

    private String body(String code, At at, Run run) {
        int from = Analyzer.skipWsAndComments(code, 0);
        return code.substring(0, from) + (from < code.length() ? statement(code.substring(from), at, run, new Run[1]) : "");
    }

    private static boolean leaves(String st) {
        String code = st.trim();
        if (code.startsWith("{")) {
            int end = Analyzer.findMatchingBrace(code, 0), last = -1;
            if (end < 0) return false;
            code = code.substring(1, end);
            for (int pos = Analyzer.skipWsAndComments(code, 0); pos < code.length(); pos = Analyzer.skipWsAndComments(code, Math.max(pos + 1, JavaToJs.stmtEnd(code, pos)))) last = pos;
            return last >= 0 && leaves(code.substring(last));
        }
        if (LEAVES.matcher(code).lookingAt()) return true;
        if (!code.startsWith("if") || code.length() < 3 || Character.isJavaIdentifierPart(code.charAt(2))) return false;
        int open = Analyzer.skipWsAndComments(code, 2), close = Analyzer.findMatchingDelim(code, open, '(', ')');
        if (close < 0) return false;
        int to = JavaToJs.stmtEnd(code, close + 1), e = Analyzer.skipWsAndComments(code, to);
        return code.startsWith("else", e) && leaves(code.substring(close + 1, to)) && leaves(code.substring(e + 4));
    }

    private static final Pattern LEAVES = Pattern.compile("(?:return|throw|break|continue)\\b");

    // ---------------------------------------------------------------------------------------------------------------
    // What the server can answer

    private static final Pattern MOMENT = Pattern.compile("\\b(?:now|today|currentTimeMillis|nanoTime|random|nextInt|nextDouble|randomUUID)\\s*\\(|\\bnew\\s+(?:Date|Random)\\b");
    private static final Pattern CALL = Pattern.compile("(?<![\\w$.])([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Pattern TRUTH = Pattern.compile("true|false");

    private Bool bool(String code, At at) {
        Bool b = at.tests.get(code);
        if (b == null) {
            int from = flow.add(code);
            at.tests.put(code, b = flow.bool(from, from + code.length(), at.all, Flow.YES, true));
            settle(b, at, code);
        }
        return b;
    }

    /** Gives the parts the server decides their flags; the rest stays the browser's, and of that it is known what rows decide. */
    private void settle(Bool b, At at, String whole) {
        if (b.choice != null) {
            for (Bool c : b.choice) settle(c, at, whole);
            return;
        }
        // (what is known of a local was looked at where it got its value)
        if (b.to <= b.from || b.op == 'V' && !flow.added(b.a)) return;
        if (b.a != null) settle(b.a, at, whole);
        if (b.b != null) settle(b.b, at, whole);
        String code = b.a == null ? flow.text(b) : "";
        if (b.op == 'S' && b.flag == null && flow.decidable(b) && answers(code, at, false) && !TRUTH.matcher(Flow.bare(code)).matches()) {
            Flag f = shared.computeIfAbsent(flow.values(code, at.all), k -> flow.flag(new Part(code, at, null, 0)));
            b.flag = f;
        }
        if (b.op == 'R' && b.row == null && answers(code, at, true)) b.row = new Flag(0, true, new Part(code, at, null, 0));
    }

    /** Whether the server knows all that code reads: its own values and, with rows, a row of a list it has. */
    private boolean answers(String code, At at, boolean rows) {
        if (code.trim().isEmpty() || code.contains("__lyn_jsx__") || code.indexOf('{') >= 0 || MOMENT.matcher(code).find() || flow.pathMoves(code) || !Flow.assignedIn(code).isEmpty()) return false;
        Matcher m = CALL.matcher(code);
        while (m.find()) if (flow.fileFunction(m.group(1))) return false;
        boolean[] is = { true, false };
        flow.names(code, at.handler, Collections.<String>emptySet(), (n, h) -> {
            Val v = at.all.get(n);
            if (v == null) return n;
            if (v.kind == V.OWN) {
                if (at.rows.containsKey(n)) is[1] = true;
                else is[0] = false;
            } else if (!flow.stands(v)) {
                is[0] = false;
            }
            return n;
        });
        return is[0] && is[1] == rows;
    }

    /** code with the names of a lambda's own that have one value replaced by it. */
    private String inlined(String code, At at) {
        for (int i = 0; i < 5 && !at.defs.isEmpty(); i++) {
            String next = flow.names(code, at.handler, Collections.<String>emptySet(), (n, h) -> at.defs.containsKey(n) ? "(" + at.defs.get(n) + ")" : n);
            if (next.equals(code) || next.length() > 2000) break;
            code = next;
        }
        return code;
    }

    private static final Pattern CHOOSES = Pattern.compile("(?:filter|sort|sortBy|slice|without|reverse)\\s*\\(");
    private static final Pattern EMPTY = Pattern.compile("(?:(?:List\\s*\\.\\s*of|Collections\\s*\\.\\s*emptyList|Arrays\\s*\\.\\s*asList|listOf|emptyList)\\s*\\(\\s*\\)|new\\s+ArrayList\\s*(?:<[^>]*>)?\\s*\\(\\s*\\)|null)");

    private Loop loop(String row, String params, String list, At at) {
        Object[] all = among(list, at, 0);
        return all == null ? null : new Loop(row, params, (String) all[0], (At) all[1], at.loop);
    }

    /** {code, where it stands} of a list with all rows that this one can have: the list that filter() and the like choose from. */
    private Object[] among(String list, At at, int depth) {
        String code = Flow.bare(inlined(list, at));
        if (code.isEmpty() || depth > 20) return null;
        if (answers(code, at, false) || answers(code, at, true)) return new Object[] { code, at };
        String[] t = JavaToJs.splitTernary(code);
        if (t != null) return EMPTY.matcher(Flow.bare(t[1])).matches() ? among(t[2], at, depth + 1) : EMPTY.matcher(Flow.bare(t[2])).matches() ? among(t[1], at, depth + 1) : null;
        Matcher m = CHOOSES.matcher(code);
        if (m.lookingAt()) {
            int open = m.end() - 1;
            if (Analyzer.findMatchingDelim(code, open, '(', ')') != code.length() - 1 || flow.fileFunction(code.substring(0, open).trim())) return null;
            return among(JavaToJs.splitTopLevel(code.substring(open + 1, code.length() - 1), ',').get(0), at, depth + 1);
        }
        Val v = at.own.contains(code) ? null : at.env.get(code);
        return v == null || flow.changes(v) ? null : among(v, depth + 1);
    }

    private Object[] among(Val v, int depth) {
        if (v.kind == V.LEAF && v.code != null && v.env != null) return among(v.code, root(v.env, false, v.code), depth);
        if (v.kind != V.COND || v.a == null || v.b == null) return null;
        if (v.a.literal() || v.a.kind == V.LEAF && EMPTY.matcher(Flow.bare(v.a.code)).matches()) return among(v.b, depth + 1);
        return v.b.kind == V.LEAF && EMPTY.matcher(Flow.bare(v.b.code)).matches() ? among(v.a, depth + 1) : null;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The server's Java

    void start() { steps.clear(); }

    private void ask(Flag f, Run run) {
        int way = run.loop == null ? run.way : run.entry;
        Integer before = steps.get(f);
        if (before == null) steps.put(f, way);
        else if (before != way) steps.put(f, Bdd.TRUE);
    }

    /** The way as it is outside of all lists: there is a row that needs it. */
    private int out(Run run) {
        if (run.loop == null || run.way == Bdd.FALSE) return run.way;
        int way = flow.server(run.way);
        Flag gate = run.loop.gates.computeIfAbsent(way, w -> flow.gate(new Part(null, null, run.loop, w)));
        steps.putIfAbsent(gate, Bdd.TRUE);
        return flow.along(run.entry, flow.variable(gate));
    }

    /** Java statements that give the flags of the values that were just asked for their answers. */
    void java(Map<String, Val> here, StringBuilder out, Runnable gates) {
        for (Map.Entry<Flag, Integer> e : new ArrayList<>(steps.entrySet())) {
            Flag f = e.getKey();
            Part p = f.part;
            StringBuilder copies = new StringBuilder();
            String when = flow.condition(flow.server(e.getValue()));
            gates.run();
            if (when.equals("false")) continue;
            String code;
            if (p.loop == null) {
                code = names(p.code, p.at, here, p.code.contains("->"), copies, new HashMap<>());
            } else {
                try {
                    code = anyRow(p.loop, p.way, here, copies);
                } catch (Unsaid x) {
                    copies.setLength(0);
                    code = "true";
                }
            }
            if (!when.equals("true")) out.append("if (").append(when).append(") ");
            out.append("{ ").append(copies).append("try { ").append(f.name()).append(" = (").append(code).append("); } catch (RuntimeException __e) { } }\n");
        }
    }

    /** The server can't write this down here: then what needs it is sent. */
    static final class Unsaid extends RuntimeException {
        Unsaid() { super(null, null, false, false); }
    }

    private String anyRow(Loop loop, int way, Map<String, Val> here, StringBuilder copies) {
        Map<String, String> given = new HashMap<>();
        String code = rows(way, here, copies, given, new HashMap<>());
        for (Loop l = loop; l != null; l = l.outer) code = "_anyRow(" + names(l.list, l.at, here, l.outer != null || l.list.contains("->"), copies, given) + ", " + l.params + " -> " + code + ")";
        return code;
    }

    private String rows(int f, Map<String, Val> here, StringBuilder copies, Map<String, String> given, Map<Integer, String> known) {
        if (f <= Bdd.TRUE) return String.valueOf(f == Bdd.TRUE);
        String is = known.get(f);
        if (is != null) return is;
        Flag flag = flow.flagOf(f);
        String yes, no;
        if (flag.id == 0) {
            yes = "(" + names(flag.part.code, flag.part.at, here, true, copies, given) + ")";
            no = "!" + yes;
        } else {
            String name = given.get(flag.name());
            if (name == null) {
                given.put(flag.name(), name = flag.name() + "s" + flow.copy());
                copies.append("final Boolean ").append(name).append(" = ").append(flag.name()).append("; ");
            }
            yes = "Boolean.TRUE.equals(" + name + ")";
            no = "Boolean.FALSE.equals(" + name + ")";
        }
        String h = rows(flow.high(f), here, copies, given, known), l = rows(flow.low(f), here, copies, given, known);
        String out = l.equals("false") ? h.equals("true") ? yes : "(" + yes + " && " + h + ")"
            : h.equals("false") ? l.equals("true") ? no : "(" + no + " && " + l + ")"
            : "((" + yes + " && " + h + ") || (" + no + " && " + l + "))";
        if (out.length() > 4000) throw new Unsaid();
        known.put(f, out);
        return out;
    }

    /** code where the component returns: a value that has another by then is read from its copy. inLambda: javac takes final ones there. */
    private String names(String code, At at, Map<String, Val> here, boolean inLambda, StringBuilder copies, Map<String, String> given) {
        return flow.names(code, false, at.own, (n, h) -> {
            Val v = at.env.get(n);
            if (v == null) return n;
            String is = flow.here(v, here);
            boolean copy = !is.equals(v.var);
            if (!copy && !(inLambda && flow.changing(v))) return is;
            String type = v.type.replaceAll("\\bfinal\\s+", "").trim();
            if (type.equals("var")) {
                if (inLambda) throw new Unsaid();
                throw flow.untyped(v, code);
            }
            if (copy) is = "((" + type + ") " + is + ")";
            if (!inLambda) return is;
            String name = given.get(is);
            if (name == null) {
                given.put(is, name = n + "__s" + flow.copy());
                copies.append("final ").append(type).append(' ').append(name).append(" = ").append(is).append("; ");
            }
            return name;
        });
    }
}
