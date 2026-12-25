package dev.lyn.compiler;

import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.Analyzer.*;
import dev.lyn.compiler.JsxAst.*;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Follows a component's body: which value each local holds where it is read, and which return the component takes.
 *
 * <p>The body is ordinary Java and runs once, on the server. What its if/else chains decide from state, the browser has
 * to decide again when the state changes, so they are turned into trees of conditions ({@link Val}, {@link RNode}),
 * which become {@code ?:} in the component's JavaScript. A condition that reads no state (a {@link Flag}) is decided by
 * the server alone: the browser gets its result, and only the values the remaining branches need
 * ({@link #capsCode}). What can't be followed (loops, switch, try) is a compile error when browser code needs it.
 */
final class Flow {
    // ---------------------------------------------------------------------------------------------------------------
    // Statements

    enum Kind { DECL, ASSIGN, EXPR, PAGE, IF, RETURN, THROW, BLOCK, COMPOUND, OTHER }

    /** Whether a statement surely runs while the page renders: YES, or not when the state decides otherwise. */
    static final int YES = 0, MAYBE = 1, NO = 2;

    static final class Stmt {
        final Kind kind;
        int from;
        int to;
        String head;                   // DECL: the type, of one declared after a comma
        List<Stmt> list;               // the statements it stands in, and its place there
        int index;
        Stmt parent;
        boolean braceless;             // the whole body of an if, else or loop: `if (x) return y;`

        String type;                   // DECL
        int nameAt;                    // DECL: where its first name starts
        List<String> names = Collections.emptyList();
        List<String> inits = Collections.emptyList();
        String name;                   // ASSIGN: target; PAGE: title, head or redirect; COMPOUND: its first word
        String op;                     // ASSIGN
        int exprFrom, exprTo;          // the expression of an ASSIGN, RETURN or PAGE, or of a DECL with one name; IF: the condition

        List<Stmt> then, els;          // IF (els: null without else)
        int thenStart;                 // just after the `{` of the then branch
        List<Stmt> kids = Collections.emptyList(); // the statements directly inside, in order
        List<String> headers = Collections.emptyList(); // COMPOUND: the code in its ( )
        List<String[]> declared = Collections.emptyList(); // COMPOUND: {type, name, value or null}
        boolean returns;               // contains a return

        // What the walk finds out
        Map<String, Val> env;          // the locals before it
        int mode;
        boolean inCompound;
        Bool bool;                     // IF: its condition; DECL, ASSIGN, RETURN: that of its ?:
        final List<Bool> inner = new ArrayList<>(); // DECL, ASSIGN: those of the ?: inside its ?:
        int[] ternary;                 // the parts of that ?:, as offsets
        RNode result;                  // RETURN
        final List<String> after = new ArrayList<>(); // code to run after it

        Stmt(Kind kind, int from) { this.kind = kind; this.from = from; }
    }

    private String src;
    private final int length;          // of the component's own code; behind it stand the conditions of its markup
    private final String file;
    private final CompDef comp;
    final List<Stmt> body;

    private Flow(String src, String file, CompDef comp) {
        this.src = blankComments(src);
        this.length = this.src.length();
        this.file = file;
        this.comp = comp;
        this.body = new Parser(this.src, true).list(0, this.src.length(), null);
    }

    String src() { return src.substring(0, length); }

    // ---------------------------------------------------------------------------------------------------------------
    // For ServerParts, which does the same for the conditions in markup, lambdas and handlers

    private final ServerParts parts = new ServerParts(this);
    private int gateCount = 0;
    int gateCount() { return gateCount; }

    /** Code of the markup as if it stood in the component's: conditions are looked at by their place. */
    int add(String code) {
        int at = src.length() + 1;
        src = src + "\n" + code;
        return at;
    }

    boolean added(Bool b) { return b.from > length; }
    String text(Bool b) { return src.substring(b.from, b.to); }
    boolean fileFunction(String name) { return fileFunctions.contains(name); }
    boolean pathMoves(String code) { return hasState && !serverPath && readsPath(code); }
    int variable(Flag f) { return flagVars.computeIfAbsent(f, ways::variable); }
    Flag flagOf(int f) { return ways.flag(f); }
    int high(int f) { return ways.high(f); }
    int low(int f) { return ways.low(f); }
    int copy() { return ++copySeq; }

    /** Whether the server has the value where the component returns, and no handler changes it. */
    boolean stands(Val v) {
        return !v.state && v.kind != V.UNSET && v.kind != V.LOST && (v.kind == V.PROP || v.mode == YES) && !handlerAssigned.contains(v.var) && !handlerChanged.contains(v.var)
            && !("var".equals(v.type) && changing(v));
    }

    boolean changing(Val v) { return assigns(v.var) > (v.kind == V.PROP || props.containsKey(v.var) ? 0 : 1); }

    Flag flag(ServerParts.Part part) {
        boolean mayFail = MAY_FAIL.matcher(part.code).find();
        Flag f = new Flag(++flagSeq, mayFail, part);
        plan.rawNames.put(f.name(), mayFail ? "(p." + f.name() + " ?? " + FAILED + ")" : "p." + f.name());
        return f;
    }

    private static final Pattern MAY_FAIL = Pattern.compile("[(\\[/%.]");

    Flag gate(ServerParts.Part part) { return new Flag(-++gateCount, true, part); }

    CompileError untyped(Val v, String code) {
        return err(v.stmt == null ? 0 : v.stmt.from, "The server decides `" + shown(code) + "` where the component returns, and there `" + v.var
            + "` is out of reach. Write its type instead of var, or compute the condition in a local at the top of the component");
    }

    static Flow parse(CompDef comp, String file) {
        String body = comp.body.isEmpty() && !comp.stmts.isEmpty() ? String.join("\n", comp.stmts) : comp.body;
        return new Flow(body, file, comp);
    }

    int line(int pos) {
        if (pos > length) pos = length;
        int l = comp.bodyLine > 0 ? comp.bodyLine : comp.line;
        for (int i = 0; i < pos && i < src.length(); i++) if (src.charAt(i) == '\n') l++;
        return l;
    }

    private CompileError err(int pos, String message) {
        return new CompileError(message + " (in <" + comp.name + ">)", file, line(pos), 1);
    }

    private static String shown(String code) {
        String t = code.trim().replaceAll("\\s+", " ");
        return t.length() > 60 ? t.substring(0, 57) + "..." : t;
    }

    /** The code with its comments replaced by spaces, so every position stays where it was. */
    static String blankComments(String code) {
        if (code.indexOf('/') < 0) return code;
        StringBuilder out = new StringBuilder(code);
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') { i = JavaToJs.skipQuoted(code, i) - 1; continue; }
            if (c != '/' || i + 1 >= code.length() || (code.charAt(i + 1) != '/' && code.charAt(i + 1) != '*')) continue;
            int end;
            if (code.charAt(i + 1) == '/') {
                end = code.indexOf('\n', i);
            } else {
                end = code.indexOf("*/", i + 2);
                if (end >= 0) end += 2;
            }
            if (end < 0) end = code.length();
            for (int k = i; k < end; k++) if (out.charAt(k) != '\n') out.setCharAt(k, ' ');
            i = end - 1;
        }
        return out.toString();
    }

    private static final Pattern PAGE_CALL = Pattern.compile("\\APage\\s*\\.\\s*(title|head|redirect)\\s*\\(");
    private static final Pattern ASSIGNMENT = Pattern.compile("\\A([A-Za-z_$][\\w$]*)\\s*((?:[-+*/%&|^]|<<|>>>?)?=)(?!=)");
    private static final Pattern STEP = Pattern.compile("\\A(?:([A-Za-z_$][\\w$]*)\\s*(\\+\\+|--)|(\\+\\+|--)\\s*([A-Za-z_$][\\w$]*))\\s*;?\\s*\\z");
    private static final Pattern LOCAL_TYPE = Pattern.compile("\\A(?:(?:final|abstract|static|strictfp)\\s+)*(?:class|interface|enum|record)\\s+[A-Za-z_$]");

    static final class Parser {
        private final String s;
        private final boolean split;
        Parser(String s) { this(s, false); }
        /** split: `int a = 1, b = 2;` is two statements. */
        Parser(String s, boolean split) { this.s = s; this.split = split; }

        private List<Stmt> oneEach(Stmt st) {
            if (!split || st.names.size() < 2) return Collections.singletonList(st);
            int at = st.nameAt, first = st.nameAt;
            List<Stmt> out = new ArrayList<>();
            for (String part : JavaToJs.declarators(s.substring(st.nameAt, withoutSemi(st.nameAt, st.to)))) {
                int k = out.size(), end = withoutSemi(at, at + part.length());
                if (k >= st.names.size()) return Collections.singletonList(st);
                String init = st.inits.get(k);
                int lhs = init == null ? end : at + part.lastIndexOf(init);
                Matcher name = Pattern.compile("(?<![\\w$])" + Pattern.quote(st.names.get(k)) + "\\s*(?:=\\s*)?\\z").matcher(s.substring(at, lhs));
                if (!name.find()) return Collections.singletonList(st); // (`int a[] = ..., b = ...`)
                int from = at + name.start();
                Stmt d = new Stmt(Kind.DECL, from);
                d.head = s.substring(st.from, first);
                d.to = end;
                d.type = st.type;
                d.names = Collections.singletonList(st.names.get(k));
                d.inits = Collections.singletonList(init);
                d.exprFrom = d.exprTo = end;
                if (init != null) d.exprFrom = lhs;
                out.add(d);
                at += part.length() + 1;
            }
            if (out.size() != st.names.size()) return Collections.singletonList(st);
            out.get(0).from = st.from;
            out.get(0).head = null;
            out.get(out.size() - 1).to = st.to;
            return out;
        }

        List<Stmt> list(int from, int to, Stmt parent) {
            List<Stmt> out = new ArrayList<>();
            int pos = from;
            while (true) {
                pos = Analyzer.skipWsAndComments(s, pos);
                if (pos >= to) break;
                if (s.charAt(pos) == ';') { pos++; continue; }
                Stmt st = stmt(pos, to);
                for (Stmt one : oneEach(st)) add(out, one, parent);
                pos = Math.max(st.to, pos + 1);
            }
            return out;
        }

        private void add(List<Stmt> list, Stmt st, Stmt parent) {
            st.list = list;
            st.index = list.size();
            st.parent = parent;
            list.add(st);
        }

        /** The branch or loop body at pos: `{ ... }` or one statement; end[0] is where it ends, end[1] its first position. */
        private List<Stmt> branch(int pos, int limit, Stmt parent, int[] end) {
            pos = Analyzer.skipWsAndComments(s, pos);
            if (pos < limit && s.charAt(pos) == '{') {
                int close = Analyzer.findMatchingBrace(s, pos);
                if (close < 0 || close > limit) close = limit;
                end[0] = Math.min(limit, close + 1);
                end[1] = pos + 1;
                return list(pos + 1, close, parent);
            }
            List<Stmt> one = new ArrayList<>();
            end[1] = pos;
            if (pos >= limit || s.charAt(pos) == ';') { end[0] = Math.min(limit, pos + 1); return one; }
            Stmt st = stmt(pos, limit);
            st.braceless = true;
            add(one, st, parent);
            end[0] = st.to;
            return one;
        }

        private int afterParens(int pos) {
            int p = Analyzer.skipWsAndComments(s, pos);
            if (p >= s.length() || s.charAt(p) != '(') return -1;
            int close = Analyzer.findMatchingDelim(s, p, '(', ')');
            return close < 0 ? -1 : close + 1;
        }

        private boolean word(int pos, String w) {
            return s.startsWith(w, pos) && (pos + w.length() >= s.length() || !Character.isJavaIdentifierPart(s.charAt(pos + w.length())));
        }

        private Stmt stmt(int pos, int limit) {
            char c = s.charAt(pos);
            if (c == '{') {
                Stmt b = new Stmt(Kind.BLOCK, pos);
                int[] end = new int[2];
                b.kids = branch(pos, limit, b, end);
                b.to = end[0];
                return closed(b);
            }
            if (word(pos, "if")) {
                int p = afterParens(pos + 2);
                if (p > 0) {
                    Stmt i = new Stmt(Kind.IF, pos);
                    i.exprFrom = Analyzer.skipWsAndComments(s, pos + 2) + 1;
                    i.exprTo = p - 1;
                    int[] end = new int[2];
                    i.then = branch(p, limit, i, end);
                    i.thenStart = end[1];
                    i.to = end[0];
                    i.kids = new ArrayList<>(i.then);
                    int e = Analyzer.skipWsAndComments(s, i.to);
                    if (e < limit && word(e, "else")) {
                        i.els = branch(e + 4, limit, i, end);
                        i.kids.addAll(i.els);
                        i.to = end[0];
                    }
                    return closed(i);
                }
            }
            if (word(pos, "return") || word(pos, "throw")) {
                boolean ret = word(pos, "return");
                Stmt r = new Stmt(ret ? Kind.RETURN : Kind.THROW, pos);
                r.to = Math.min(limit, JavaToJs.stmtEnd(s, pos));
                r.exprFrom = pos + (ret ? 6 : 5);
                r.exprTo = withoutSemi(r.exprFrom, r.to);
                r.returns = ret;
                return r;
            }
            for (String w : COMPOUNDS) if (word(pos, w)) return compound(pos, limit, w);
            Matcher type = LOCAL_TYPE.matcher(s).region(pos, limit);
            if (type.lookingAt()) {
                Stmt o = new Stmt(Kind.OTHER, pos);
                int open = s.indexOf('{', pos);
                int close = open < 0 ? -1 : Analyzer.findMatchingBrace(s, open);
                o.to = close < 0 ? limit : close + 1;
                return o;
            }
            Matcher label = JavaToJs.LABEL.matcher(s).region(pos, limit);
            if (label.lookingAt()) {
                Stmt l = new Stmt(Kind.COMPOUND, pos);
                l.name = "a labeled statement";
                int[] end = new int[2];
                l.kids = branch(label.end(), limit, l, end);
                // (`continue name` needs the loop right after its name)
                for (Stmt k : l.kids) if (k.kind == Kind.COMPOUND) k.braceless = false;
                l.to = end[0];
                return closed(l);
            }

            int to = Math.min(limit, JavaToJs.stmtEnd(s, pos));
            int end = withoutSemi(pos, to);
            String text = s.substring(pos, end);
            Matcher m = PAGE_CALL.matcher(text);
            if (m.lookingAt() && Analyzer.findMatchingDelim(text, m.end() - 1, '(', ')') == text.length() - 1) {
                Stmt p = new Stmt(Kind.PAGE, pos);
                p.to = to;
                p.name = m.group(1);
                p.exprFrom = pos + m.end();
                p.exprTo = end - 1;
                return p;
            }
            m = ASSIGNMENT.matcher(text);
            if (m.lookingAt()) {
                Stmt a = new Stmt(Kind.ASSIGN, pos);
                a.to = to;
                a.name = m.group(1);
                a.op = m.group(2);
                a.exprFrom = pos + m.end();
                a.exprTo = end;
                return a;
            }
            m = STEP.matcher(text);
            if (m.matches()) {
                Stmt a = new Stmt(Kind.ASSIGN, pos);
                a.to = to;
                a.name = m.group(1) != null ? m.group(1) : m.group(4);
                a.op = m.group(2) != null ? m.group(2) : m.group(3);
                a.exprFrom = a.exprTo = end;
                return a;
            }
            JavaToJs.Decl d = JavaToJs.parseDecl(text, false);
            if (d != null) {
                Stmt v = new Stmt(Kind.DECL, pos);
                v.to = to;
                v.type = d.type;
                v.nameAt = pos + d.nameAt;
                v.names = d.names;
                v.inits = d.inits;
                if (d.names.size() == 1 && d.inits.get(0) != null) {
                    v.exprTo = end;
                    v.exprFrom = pos + text.lastIndexOf(d.inits.get(0));
                }
                return v;
            }
            Stmt e = new Stmt(Kind.EXPR, pos);
            e.to = to;
            e.exprFrom = pos;
            e.exprTo = end;
            return e;
        }

        private int withoutSemi(int from, int to) {
            int e = to;
            while (e > from && (Character.isWhitespace(s.charAt(e - 1)) || s.charAt(e - 1) == ';')) e--;
            return e;
        }

        private static final String[] COMPOUNDS = { "for", "while", "do", "switch", "try", "synchronized" };

        private Stmt compound(int pos, int limit, String w) {
            Stmt c = new Stmt(Kind.COMPOUND, pos);
            c.name = w;
            c.headers = new ArrayList<>();
            c.declared = new ArrayList<>();
            c.kids = new ArrayList<>();
            c.to = Math.min(limit, JavaToJs.stmtEnd(s, pos));
            int p = pos + w.length();
            int[] end = new int[2];
            if (w.equals("do")) {
                c.kids.addAll(branch(p, c.to, c, end));
                header(c, Analyzer.skipWsAndComments(s, end[0]) + 5);
            } else if (w.equals("try")) {
                p = header(c, p);
                while (true) {
                    c.kids.addAll(branch(p, c.to, c, end));
                    p = Analyzer.skipWsAndComments(s, end[0]);
                    if (p < c.to && word(p, "catch")) p = header(c, p + 5);
                    else if (p < c.to && word(p, "finally")) p += 7;
                    else break;
                }
            } else if (w.equals("switch")) {
                p = Analyzer.skipWsAndComments(s, header(c, p));
                if (p < c.to && s.charAt(p) == '{') cases(c, p + 1, c.to - 1);
            } else {
                c.kids.addAll(branch(header(c, p), c.to, c, end));
            }
            for (int k = 0; k < c.kids.size(); k++) c.kids.get(k).parent = c;
            return closed(c);
        }

        private void cases(Stmt c, int pos, int limit) {
            List<Stmt> list = new ArrayList<>();
            while (true) {
                pos = Analyzer.skipWsAndComments(s, pos);
                if (pos >= limit) break;
                if (word(pos, "case") || word(pos, "default")) {
                    int[] arrow = new int[1];
                    int colon = JavaToJs.caseLabelEnd(s, pos, arrow);
                    if (colon < 0 || colon >= limit) break;
                    c.headers.add(s.substring(pos + (word(pos, "case") ? 4 : 7), colon));
                    pos = colon + (arrow[0] == 1 ? 2 : 1);
                    continue;
                }
                if (s.charAt(pos) == ';') { pos++; continue; }
                Stmt st = stmt(pos, limit);
                st.braceless = s.charAt(pos) != '{' && st.kind != Kind.DECL; // (`case 1 -> return x;`)
                for (Stmt one : oneEach(st)) add(list, one, c);
                pos = Math.max(st.to, pos + 1);
            }
            c.kids.addAll(list);
        }

        /** Notes the code and the variables of the ( ) at pos; returns the position after it (pos when there is none). */
        private int header(Stmt c, int pos) {
            int p = afterParens(pos);
            if (p < 0) return pos;
            String h = s.substring(Analyzer.skipWsAndComments(s, pos) + 1, p - 1);
            c.headers.add(h);
            for (String part : JavaToJs.splitTopLevel(h, ';')) {
                int colon = c.name.equals("for") ? JavaToJs.topLevelColon(part) : -1;
                String decl = colon >= 0 ? part.substring(0, colon) : part;
                JavaToJs.Decl d = JavaToJs.parseDecl(decl.replace('|', ',').trim(), false);
                if (d == null && c.name.equals("try")) {
                    int sp = decl.trim().lastIndexOf(' ');
                    if (sp > 0) c.declared.add(new String[] { "Object", decl.trim().substring(sp + 1), null });
                    continue;
                }
                if (d == null) continue;
                for (int k = 0; k < d.names.size(); k++) {
                    c.declared.add(new String[] { d.type, d.names.get(k), colon >= 0 ? part.substring(colon + 1) : d.inits.get(k) });
                }
            }
            return p;
        }

        private static Stmt closed(Stmt s) {
            for (Stmt k : s.kids) if (k.returns) s.returns = true;
            return s;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Values and conditions

    enum V {
        PROP, STATE, CONTEXT, LIVE, CALL,
        /** What the server computed, in a way the browser needn't follow: its result is sent. */
        SERVER,
        /** Depends on state and can't be followed: an error when browser code needs it. */
        LOST,
        /** The value of an expression. */
        LEAF,
        /** One of two values. */
        COND,
        UNSET,
        /** A lambda's parameter or a handler's variable (ServerParts). */
        OWN
    }

    static final class Val {
        final V kind;
        final String var;
        final Stmt stmt;               // where it gets this value (null: a prop)
        String type = "Object";
        int mode;
        boolean state;                 // depends on state
        boolean live;                  // state, or what else the browser knows itself (isAllowed, Page.path)
        boolean markup;
        boolean events;
        String code;
        Map<String, Val> env;
        Bool bool;                     // COND; LEAF: the conditions it is made of, when the server decides some of them
        Val a, b;
        int refs;
        String why;                    // LOST: what happens to it
        String key;                    // its name in the browser
        boolean registered;
        String mirror;
        boolean side;                  // one side of a ?: (the local may have the other: only its code says what it is)
        boolean behind;                // COND: not a choice, only when a is sent

        Val(V kind, String var, Stmt stmt) { this.kind = kind; this.var = var; this.stmt = stmt; }

        final Map<String, Bool[]> tests = new HashMap<>(2); // what is known of `x == true`, `x == false` and `x == null`
        Bool when;                     // LEAF, PROP: a boolean the server computes, as a condition
        boolean isPage() { return var.startsWith("#"); }
        boolean literal() { return kind == V.LEAF && LITERAL.matcher(code).matches(); }
        /** Whether the browser computes it (from state, or because it is markup or the server may not have). */
        boolean derived() { return behind || side || (kind == V.LEAF || kind == V.COND) && (live || markup || mode != YES || isPage()); }
    }

    private static final Pattern LITERAL = Pattern.compile("\\s*(?:\"(?:[^\"\\\\\\n]|\\\\.)*+\"|'(?:[^'\\\\\\n]|\\\\.)*+'|-?[0-9][0-9_]*(?:\\.[0-9]+)?[lLdDfF]?|true|false|null)\\s*");

    /** The result of a condition that reads no state, as the server found it. */
    static final class Flag {
        final int id;
        final boolean guarded;         // evaluated although the state may never let it be: it may fail
        final ServerParts.Part part;   // of a condition in the markup: what the server computes (id 0: for a row, -n: whether a row needs something)
        Flag(int id, boolean guarded) { this(id, guarded, null); }
        Flag(int id, boolean guarded, ServerParts.Part part) { this.id = id; this.guarded = guarded; this.part = part; }
        String name() { return id < 0 ? "__w" + -id : "__c" + id; }
    }

    /**
     * A condition: `a && b`, `a || b`, `!a`, code the server decides ('S'), code that reads state ('R'), and such code of
     * which it is known when it can be true ('V', a local or a ?:; a says when). 'K' is true or false.
     */
    final class Bool {
        final char op;
        final Bool a, b;
        final int from, to;
        final Map<String, Val> env;
        final int mode;
        final boolean state;
        final boolean guarded;
        Flag flag;
        boolean inPlace;               // V: the parts of a are evaluated where it stands (a local's: where it got its value)
        boolean value;                 // K
        String param;                  // S: a parameter of the component, as it came
        boolean never;                 // K: of a value that nothing reads (neither true nor false)
        boolean anyEager;              // it or a part of it is eager
        boolean eager;                 // & and |: both operands are evaluated, whatever the first one is
        Flag row;                      // R: what a row of a list decides
        Bool[] choice;                 // V: the condition and the sides of a ?: (or of a value an if chose)

        Bool(char op, Bool a, Bool b, int from, int to, Map<String, Val> env, int mode, boolean state, boolean guarded) {
            this.op = op; this.a = a; this.b = b; this.from = from; this.to = to; this.env = env; this.mode = mode;
            this.state = state; this.guarded = guarded;
            anyEager = (a != null && a.anyEager) || (b != null && b.anyEager);
            statics = op == 'S' || (a != null && a.statics) || (b != null && b.statics);
            xor = op == '^' || (a != null && a.xor) || (b != null && b.xor);
        }

        // (A local's conditions stand in those of the next local, so the same ones are met many times: what is asked of
        // them is kept, as long as no flag is added)
        private final boolean statics, xor;
        private final String[] can = new String[2];
        private int canAt = -1, neededAt = -1;
        private boolean isNeeded, done;
        int[] when;                    // the ways on which it is true, and false (Flow.when)
        int whenAt;
        private Boolean decidable;

        boolean hasStatic() { return statics; }
        /** Whether it is worth more than its source: the server decides a part, or JavaScript's & would make a number of it. */
        boolean useful() { return statics || anyEager; }
        boolean needed() {
            if (neededAt == flagSeq) return isNeeded;
            isNeeded = flag != null || (a != null && a.needed()) || (b != null && b.needed());
            neededAt = flagSeq;
            return isNeeded;
        }

        /** The Java condition for this one to be value, as far as the server knows ("true": it may be). */
        String can(boolean value) {
            if (canAt != flagSeq) {
                can[0] = can[1] = null;
                canAt = flagSeq;
            }
            int i = value ? 1 : 0;
            if (can[i] == null) {
                String c = canBe(value);
                can[i] = c.length() > 4000 ? "true" : c;
            }
            return can[i];
        }

        private String canBe(boolean value) {
            switch (op) {
                case 'S': return flag == null ? "true" : "Boolean." + (value ? "TRUE" : "FALSE") + ".equals(" + flag.name() + ")";
                case 'R': return "true";
                case 'K': return String.valueOf(!never && this.value == value);
                case 'V':
                    if (choice == null) return a.can(value);
                    return join(join(choice[0].can(true), choice[1].can(value), true), join(choice[0].can(false), choice[2].can(value), true), false);
                case '!': return a.can(!value);
                case '^':
                    // (a ^ b ^ c ^ ... would double with every operand)
                    if (a.xor || b.xor) return "true";
                    return join(join(a.can(true), b.can(!value), true), join(a.can(false), b.can(value), true), false);
                default: return join(a.can(value), b.can(value), (op == '&') == value);
            }
        }

        private String join(String x, String y, boolean and) {
            if (x.equals("false")) return and ? x : y;
            if (y.equals("false")) return and ? y : x;
            if (x.equals(y)) return x;
            if (and) return x.equals("true") ? y : y.equals("true") ? x : "(" + x + " && " + y + ")";
            return x.equals("true") || y.equals("true") ? "true" : "(" + x + " || " + y + ")";
        }
    }

    /** What the component returns: a return's expression, a condition, or a loop, switch or try with returns in it. */
    static final class RNode {
        final char kind;               // 'L'eaf, 'C'ondition, 'X' compound, 'E'nd
        Stmt stmt;
        int from, to;                  // L
        Bool bool;                     // C
        RNode a, b;                    // C; X: a is what follows
        Unit unit;
        RNode(char kind) { this.kind = kind; }
    }

    /** Markup that stays one piece in the browser: one return, or the ones state chooses between (a block). */
    static final class Unit {
        int id;
        boolean block;
        RNode root;
        final List<RNode> leaves = new ArrayList<>();
        int blockId;
        String js;
        boolean plain;
        boolean page;
        final List<Val> pageVals = new ArrayList<>();
        final List<Object[]> needs = new ArrayList<>(); // {code, env, handler}
    }

    private static final class Ctx {
        Map<String, Val> env;
        int mode;
        boolean inCompound;
        Bool reach;                    // what must hold to get here from the start of the branch, as returns before it say (null: nothing)
        Map<String, Boolean> lost;     // in a loop, switch or try: the names assigned in it, true when state decides them
        Ctx(Map<String, Val> env, int mode, boolean inCompound) { this.env = env; this.mode = mode; this.inCompound = inCompound; }
        Ctx branch(int mode) {
            Ctx c = new Ctx(new LinkedHashMap<>(env), mode, inCompound);
            c.lost = lost;
            return c;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The walk

    List<JsxNode> jsx;
    private final Set<String> handlerAssigned = new HashSet<>(), handlerChanged = new HashSet<>();
    private final Map<String, Integer> assignCount = new HashMap<>();
    private final Map<String, Val> props = new LinkedHashMap<>();
    private final List<String> pageVars = new ArrayList<>();
    private final Map<Stmt, String> pageVarOf = new HashMap<>();
    private boolean hasState;
    private boolean hasConditions;
    private Set<String> fileFunctions = Collections.emptySet();
    final List<Unit> units = new ArrayList<>();
    private JavaEmitter.BindingPlan plan;
    private final Map<String, Val> taken = new HashMap<>();
    private int flagSeq = 0, mirrorSeq = 0, labelSeq = 0, copySeq = 0;
    final List<String> mirrors = new ArrayList<>();
    final List<String> atStart = new ArrayList<>();
    private int work = 0;

    /** Whether returns or conditions differ in what they need: then each return sends only what its markup needs. */
    boolean trimmed() { return hasConditions || units.size() > 1; }
    int flagCount() { return flagSeq; }

    void analyze(JavaEmitter.BindingPlan plan, List<JsxNode> jsx, Set<String> fileFunctions) {
        this.plan = plan;
        this.jsx = jsx;
        this.fileFunctions = fileFunctions;
        hasState = !comp.stateVars.isEmpty() || !comp.contextVars.isEmpty() || !comp.liveVars.isEmpty() || !comp.callSpecs.isEmpty();
        Map<String, Val> env = new LinkedHashMap<>();
        for (Param p : comp.params) {
            Val v = new Val(V.PROP, p.name(), null);
            v.type = p.type();
            env.put(p.name(), v);
            props.put(p.name(), v);
            reserve(v);
        }
        for (StateVar sv : comp.stateVars) reserve(new Val(V.STATE, sv.name(), null));
        for (ContextVar cv : comp.contextVars) reserve(new Val(V.CONTEXT, cv.name(), null));
        for (LiveVar lv : comp.liveVars) reserve(new Val(V.LIVE, lv.name(), null));
        for (CallSpec cs : comp.callSpecs) reserve(new Val(V.CALL, cs.varName(), null));
        for (String s : plan.stateVars) if (!taken.containsKey(s)) taken.put(s, new Val(V.STATE, s, null));
        count(body);
        findHandlerAssignments(src);

        Ctx c = new Ctx(env, YES, false);
        walk(body, c, true);
        RNode root = build(body, 0, null);
        if (budget > BUDGET) {
            for (Stmt s : body) if (s.kind == Kind.IF && s.returns && s.bool.state) throw tooMany(s);
        }
        units(root);
        for (int i = 0; i < units.size(); i++) units.get(i).id = i + 1;
    }

    private void reserve(Val v) {
        v.key = v.var;
        v.registered = true;
        taken.put(v.var, v);
    }

    private void count(List<Stmt> list) {
        for (Stmt s : list) {
            if (s.kind == Kind.IF) hasConditions = true;
            for (int k = 0; k < s.names.size(); k++) if (s.inits.get(k) != null) assignCount.merge(s.names.get(k), 1, Integer::sum);
            if (s.kind == Kind.ASSIGN) assignCount.merge(s.name, s.op.equals("=") ? 1 : 2, Integer::sum);
            for (String h : s.headers) for (String n : assignedIn(h)) assignCount.merge(n, 2, Integer::sum);
            for (String[] d : s.declared) assignCount.merge(d[1], 2, Integer::sum);
            if (s.kind == Kind.EXPR || s.kind == Kind.RETURN || s.kind == Kind.IF) {
                for (String n : assignedIn(src.substring(s.exprFrom, s.exprTo))) assignCount.merge(n, 2, Integer::sum);
            }
            count(s.kids);
        }
    }

    /** Names of locals that the component's event handlers assign: they change in the browser, as state does. */
    private void findHandlerAssignments(String code) {
        eachFragment(code, false, (fragment, handler) -> {
            if (handler) {
                Set<String> own = declaredIn(fragment);
                for (String n : assignedIn(fragment)) if (!own.contains(n)) handlerAssigned.add(n);
                Matcher m = CHANGED.matcher(fragment);
                while (m.find()) if (!own.contains(m.group(1))) handlerChanged.add(m.group(1));
            }
            return false;
        });
    }

    private static final Pattern CHANGED = Pattern.compile("(?<![\\w$.])([A-Za-z_$][\\w$]*)(?:\\s*\\.\\s*get\\s*\\([^()]*\\))*\\s*\\.\\s*(?:add|addAll|put|putAll|putIfAbsent|remove|removeIf|removeAll|clear|set|sort)\\s*\\(");

    private Val unset(String var, Stmt s) { return new Val(V.UNSET, var, s); }

    /** Walks statements in order; false when the end isn't reached (a return on every way through). */
    private boolean walk(List<Stmt> list, Ctx c, boolean top) { return walk(list, c, top, top); }

    private boolean walk(List<Stmt> list, Ctx c, boolean top, boolean keep) {
        List<String> declared = new ArrayList<>();
        boolean completes = true;
        for (Stmt s : list) {
            s.env = new LinkedHashMap<>(c.env);
            s.mode = c.mode;
            s.inCompound = c.inCompound;
            if (!completes) continue; // (javac rejects it)
            switch (s.kind) {
                case DECL:
                    declared.addAll(s.names);
                    walkDecl(s, c, top);
                    break;
                case ASSIGN: walkAssign(s, c); break;
                case PAGE: walkPage(s, c); break;
                case EXPR: walkExpr(s, c); break;
                case RETURN:
                    walkReturn(s, c);
                    completes = false;
                    break;
                case THROW: completes = false; break;
                case BLOCK: completes = walk(s.kids, c, false); break;
                case IF: completes = walkIf(s, c); break;
                case COMPOUND: walkCompound(s, c); break;
                default: break;
            }
        }
        if (!keep) for (String n : declared) c.env.remove(n);
        return completes;
    }

    private static final String[] TOP_ONLY = { "state", "context", "live", "call" };

    private void checkReactiveCall(String code, int pos, boolean allowed) {
        for (String fn : TOP_ONLY) {
            if (!Analyzer.isWholeCall(code, fn) || fileFunctions.contains(fn)) continue;
            if (allowed) continue;
            throw err(pos, fn + "() is declared at the top level of a component, one per statement: `Type name = " + fn
                + "(...);`, not inside an if, a loop or another declaration");
        }
    }

    private void walkDecl(Stmt s, Ctx c, boolean top) {
        for (int k = 0; k < s.names.size(); k++) {
            String name = s.names.get(k);
            String init = s.inits.get(k);
            Val v;
            if (init == null) {
                v = unset(name, s);
            } else {
                Val known = taken.get(name);
                boolean reactive = top && s.names.size() == 1 && known != null && known.kind != V.PROP && known.stmt == null
                    && (Analyzer.isWholeCall(init, "state") || Analyzer.isWholeCall(init, "context")
                        || Analyzer.isWholeCall(init, "live") || Analyzer.isWholeCall(init, "call"));
                checkReactiveCall(init, s.from, reactive);
                if (reactive) {
                    v = new Val(known.kind, name, s);
                    v.key = name;
                    v.registered = true;
                    v.state = v.live = true;
                    for (CallSpec cs : comp.callSpecs) if (cs.varName().equals(name)) v.env = s.env;
                    taken.put(name, v);
                } else if (c.lost != null && c.lost.containsKey(name) && assigns(name) > 1) {
                    v = lost(name, s, c);
                } else {
                    // (`String a = "x", b = a + n;`: b reads the a before it)
                    v = s.names.size() == 1 ? value(name, s.type, s, init, s.exprFrom, s.exprTo, c)
                        : leaf(name, s.type, s, init, new LinkedHashMap<>(c.env), c.mode);
                    // A local that only event handlers change is state by another name
                    if (handlerAssigned.contains(name) && top && c.mode == YES && !v.derived() && assigns(name) == 1 && !taken.containsKey(name)) {
                        v = new Val(V.STATE, name, s);
                        v.state = v.live = true;
                        v.markup = isNodeType(s.type);
                        reserve(v);
                        plan.stateVars.add(name);
                    }
                }
            }
            v.type = s.type;
            v.mode = c.mode;
            c.env.put(name, v);
        }
    }

    private int assigns(String name) { return assignCount.getOrDefault(name, 0); }

    private void walkAssign(Stmt s, Ctx c) {
        Val before = c.env.get(s.name);
        String code = src.substring(s.exprFrom, s.exprTo).trim();
        checkReactiveCall(code, s.from, false);
        if (before == null) return; // a field
        if (isReactiveKind(before)) {
            if (c.mode == NO) {
                throw err(s.from, "`" + s.name + "` is state, and the component's body runs once, on the server: an if that reads state can't "
                    + "change it when the state changes. Change it in an event handler, or write the limit into its first value "
                    + "(state(...))");
            }
            return; // its first value
        }
        Val v;
        if (c.lost != null && c.lost.containsKey(s.name)) {
            v = lost(s.name, s, c);
        } else if (s.op.equals("=")) {
            v = value(s.name, before.type, s, code, s.exprFrom, s.exprTo, c);
        } else {
            // label += x is label = label + x, with the value label has here
            String op = s.op.length() > 1 && s.op.endsWith("=") ? s.op.substring(0, s.op.length() - 1) : s.op.substring(0, 1);
            v = value(s.name, before.type, s, s.name + " " + op + " (" + (code.isEmpty() ? "1" : code) + ")", -1, -1, c);
            if ("&|^".contains(op) && !c.inCompound) combine(v, before, op.charAt(0), s, c);
        }
        v.type = before.type;
        v.mode = c.mode;
        c.env.put(s.name, v);
    }

    /** `show &= admin;`: the conditions show had, and the one on the right. */
    private void combine(Val v, Val before, char op, Stmt s, Ctx c) {
        if (!BOOLEAN.contains(before.type) || (before.type.equals("var") && before.bool == null && !looksBoolean(before.code, before.env))) return;
        Bool known = conditionOf(before);
        int end = s.from + s.name.length();
        Bool left = known != null ? new Bool('V', known, null, s.from, end, s.env, c.mode, true, false)
            : before.live || !before.type.equals("boolean") ? new Bool('R', null, null, s.from, end, s.env, c.mode, true, false)
            : sure(new Bool('S', null, null, s.from, end, s.env, c.mode, false, false));
        Bool right = sure(bool(s.exprFrom, s.exprTo, s.env, c.mode, false));
        Bool both = eager(op, left, right, s.from, s.exprTo, s.env, c.mode, false);
        s.bool = v.bool = both;
    }

    /** b, or its source when the server can't decide it here: then the browser does. */
    private Bool sure(Bool b) { return decidable(b) ? b : new Bool('R', null, null, b.from, b.to, b.env, b.mode, true, b.guarded); }

    private Bool eager(char op, Bool a, Bool b, int from, int to, Map<String, Val> env, int mode, boolean guarded) {
        Bool out = new Bool(op, a, b, from, to, env, mode, true, guarded);
        out.eager = out.anyEager = true;
        return out;
    }

    private static boolean isReactiveKind(Val v) {
        return v.kind == V.STATE || v.kind == V.CONTEXT || v.kind == V.LIVE || v.kind == V.CALL;
    }

    /** The value of an expression: a choice of two when it is a `?:` with a condition the server decides. */
    private Val value(String var, String type, Stmt s, String code, int from, int to, Ctx c) {
        Map<String, Val> env = s.env;
        Val chosen = from >= 0 && !c.inCompound ? choice(var, type, s, from, to, c, false) : null;
        if (chosen != null) return chosen;
        Val v = leaf(var, type, s, code, env, c.mode);
        if (from < 0 || c.inCompound) return v;
        if (v.state && BOOLEAN.contains(type) && (!type.equals("var") || looksBoolean(code, env))) {
            // `boolean show = admin && n > 0;`: the server decides its part of it here
            Bool bool = bool(from, to, env, c.mode, false);
            if (bool.useful()) s.bool = v.bool = bool;
            else v.when = bool;
        } else if (!v.live && type.equals("boolean") && !v.literal()) {
            // `show = admin;` can be one of the values state chooses between
            Bool bool = bool(from, to, env, c.mode, false);
            if (bool.op == 'S' && !bound(bool) && decidable(bool)) s.bool = v.when = bool;
        }
        return v;
    }

    /** A `?:`, also one in another's side, of which the server decides something. */
    private Val choice(String var, String type, Stmt s, int from, int to, Ctx c, boolean inner) {
        Map<String, Val> env = s.env;
        int[] t = ternary(from, to);
        if (t != null && (readsServerValue(src.substring(t[2], t[3]), env) || readsServerValue(src.substring(t[4], t[5]), env)
            || (!BOOLEAN.contains(type) && readsState(src.substring(from, to), env) && (isNull(t[2], t[3]) || isNull(t[4], t[5]))))) {
            Bool bool = bool(t[0], t[1], env, c.mode, inner);
            Val a = choice(var, type, s, t[2], t[3], c, true), b = choice(var, type, s, t[4], t[5], c, true);
            if (a == null && b == null && !bool.hasStatic()) return null;
            hasConditions = true;
            if (inner) {
                s.inner.add(bool);
            } else {
                s.bool = bool;
                s.ternary = t;
            }
            if (a == null) a = leaf(var, type, s, src.substring(t[2], t[3]).trim(), env, c.mode);
            if (b == null) b = leaf(var, type, s, src.substring(t[4], t[5]).trim(), env, c.mode);
            a.side = b.side = true;
            return cond(var, s, bool, a, b, c.mode);
        }
        return null;
    }

    private static final Set<String> BOOLEAN = Java8.setOf("boolean", "Boolean", "var");

    private boolean isNull(int from, int to) {
        int[] r = trimmed(from, to);
        return src.substring(r[0], r[1]).equals("null");
    }

    /** Whether code is a boolean for sure, where its type isn't written (`var x = n > 0 ? 1 : 2` isn't). */
    private boolean looksBoolean(String code, Map<String, Val> env) {
        code = bare(code);
        if (TRUTH.matcher(code).matches() || code.startsWith("!")) return true;
        Val v = env.get(code);
        if (v != null) return v.type != null && (v.type.equals("boolean") || v.type.equals("Boolean") || v.bool != null && v.kind == V.LEAF);
        String[] t = JavaToJs.splitTernary(code);
        if (t != null) return looksBoolean(t[1], env) || looksBoolean(t[2], env);
        if (topLevel(code, "||") >= 0 || topLevel(code, "&&") >= 0) return true;
        for (char op : EAGER) {
            int at = single(code, op);
            if (at >= 0) return looksBoolean(code.substring(0, at), env) || looksBoolean(code.substring(at + 1), env);
        }
        return equality(code) >= 0 || COMPARES.matcher(outside(code)).find();
    }

    private static final char[] EAGER = { '|', '^', '&' };
    private static final Pattern TRUTH = Pattern.compile("true|false|Boolean\\s*\\.\\s*(?:TRUE|FALSE)");
    private static final Pattern COMPARES = Pattern.compile("(?<![<>-])[<>](?![<>])|\\binstanceof\\b");

    /** What is known of when a boolean value can be true (or, with yes = false, be false): its conditions, also of one that an if chose. */
    private Bool conditionOf(Val v) { return valueIs(v, true); }

    private Bool valueIs(Val v, boolean yes) { return v == null || v.kind == V.OWN || changes(v) ? null : v.tests.computeIfAbsent(yes ? "true" : "false", k -> new Bool[] { valueOf(v, yes) })[0]; }

    private Bool valueOf(Val v, boolean yes) {
        if (v.kind == V.PROP && v.when == null && v.type.equals("boolean") && !handlerAssigned.contains(v.var)) {
            v.when = new Bool('S', null, null, 0, 0, Collections.<String, Val>emptyMap(), YES, false, false);
            v.when.param = v.var;
        }
        Bool known = v.kind == V.LEAF && v.bool != null ? v.bool : v.when;
        if (known != null) return yes ? known : not(known);
        if (v.literal() || (v.kind == V.LEAF && TRUTH.matcher(v.code.trim()).matches())) {
            // (a Boolean that is null is neither)
            return constant(truth(v.code.trim(), yes));
        }
        if (v.kind == V.UNSET) return constant(!yes);
        return v.kind == V.COND ? chosen(v, valueIs(v.a, yes), valueIs(v.b, yes)) : null;
    }

    private static boolean truth(String code, boolean yes) { return code.toLowerCase(Locale.ROOT).endsWith(yes ? "true" : "false") && code.charAt(0) != '"'; }

    /** `v == true` or `v == false`; a Boolean can also be null, which is neither. */
    private Bool test(Val v, boolean yes) {
        Bool is = valueIs(v, yes);
        if (is == null || "boolean".equals(v.type)) return is;
        Bool none = nullOf(v);
        return combined('&', is, not(none == null ? unknown(v) : none));
    }

    private Bool unknown(Val v) {
        return v.tests.computeIfAbsent("?", k -> new Bool[] { new Bool('R', null, null, 0, 0, Collections.<String, Val>emptyMap(), YES, true, false) })[0];
    }

    /** Whether code is an operation, which gives a boolean, a number or a String but never null. */
    private static boolean operation(String code) {
        return !code.isEmpty() && JavaToJs.splitTernary(code) == null && JavaToJs.findTopLevelAssignment(code) < 0 && JavaToJs.findLambdaArrow(code) < 0
            && (TRUTH.matcher(code).matches() || code.startsWith("!") || topLevel(code, "+") >= 0 || topLevel(code, "||") >= 0 || topLevel(code, "&&") >= 0
                || equality(code) >= 0 || COMPARE.matcher(outside(code)).find());
    }

    /** What is known of when a value is null: the null an if gave it is, a literal or a concatenation isn't. */
    private Bool nullOf(Val v) { return v == null || v.kind == V.OWN || changes(v) ? null : v.tests.computeIfAbsent("null", k -> new Bool[] { isNull(v) })[0]; }

    private Bool isNull(Val v) {
        if (v.literal()) return constant(v.code.trim().equals("null"));
        if (v.kind == V.UNSET) {
            Bool never = constant(false);
            never.never = true;
            return never;
        }
        if (v.kind == V.COND) return chosen(v, nullOf(v.a), nullOf(v.b));
        if (v.kind != V.LEAF) return null;
        String code = bare(v.code);
        if (NAME.matcher(code).matches()) return nullOf(v.env.get(code));
        return operation(code) ? constant(false) : null;
    }

    private Bool chosen(Val v, Bool a, Bool b) {
        Bool any = new Bool('R', null, null, 0, 0, Collections.<String, Val>emptyMap(), YES, true, false);
        if (a == null && b == null) return null;
        return choice(v.bool, a == null ? any : a, b == null ? any : b, 0, 0, v.env, YES, false);
    }

    private Bool choice(Bool c, Bool a, Bool b, int from, int to, Map<String, Val> env, int mode, boolean guarded) {
        Bool v = new Bool('V', combined('|', combined('&', c, a), combined('&', not(c), b)), null, from, to, env, mode, true, guarded);
        v.inPlace = true;
        v.choice = new Bool[] { c, a, b };
        return v;
    }

    private Bool constant(boolean value) {
        Bool k = new Bool('K', null, null, 0, 0, Collections.<String, Val>emptyMap(), YES, false, false);
        k.value = value;
        return k;
    }

    private boolean readsServerValue(String code, Map<String, Val> env) {
        return reads(code, env, v -> v.kind != V.UNSET && !isReactiveKind(v) && !v.literal());
    }

    private Val leaf(String var, String type, Stmt s, String code, Map<String, Val> env, int mode) {
        Val v = new Val(V.LEAF, var, s);
        v.code = code;
        v.env = env;
        v.mode = mode;
        v.type = type;
        reads(code, env, read -> { read.refs++; return false; });
        v.state = readsState(code, env);
        v.live = v.state || live(code, env);
        v.markup = markup(code, env);
        v.events = events(code, env);
        return v;
    }

    private Val cond(String var, Stmt s, Bool bool, Val a, Val b, int mode) {
        Val v = new Val(V.COND, var, s);
        v.bool = bool;
        v.a = a;
        v.b = b;
        a.refs++;
        b.refs++;
        // (the server has it only when it came by every assignment the conditions lead to)
        v.mode = Math.max(mode, Math.max(a.kind == V.UNSET ? YES : a.mode, b.kind == V.UNSET ? YES : b.mode));
        v.type = a.kind == V.UNSET ? b.type : a.type;
        v.state = bool.state || a.state || b.state;
        v.live = v.state || a.live || b.live;
        v.markup = a.markup || b.markup;
        v.events = a.events || b.events;
        return v;
    }

    private void walkPage(Stmt s, Ctx c) {
        String var = s.name.equals("title") ? "#title" : "#" + s.name + s.from;
        pageVarOf.put(s, var);
        if (!pageVars.contains(var)) pageVars.add(var);
        Val v;
        if (c.lost != null) {
            v = new Val(V.LOST, var, s);
            v.state = v.live = c.mode != YES || Boolean.TRUE.equals(c.lost.get("#")) || live(src.substring(s.exprFrom, s.exprTo), c.env);
            v.why = "Page." + s.name + "(...) is called inside " + compoundName(s) + " and what the page shows depends on state";
        } else {
            v = leaf(var, "Object", s, src.substring(s.exprFrom, s.exprTo).trim(), s.env, c.mode);
        }
        c.env.put(var, v);
    }

    private static String compoundName(Stmt s) {
        for (Stmt p = s; p != null; p = p.parent) {
            if (p.kind == Kind.COMPOUND) return p.name.startsWith("a ") ? p.name : p.name.equals("switch") || p.name.equals("try") || p.name.equals("synchronized")
                ? "a " + p.name : "a loop (" + p.name + ")";
        }
        return "a loop";
    }

    private static final Pattern RECEIVER = Pattern.compile("\\A([A-Za-z_$][\\w$]*)\\s*(\\.|\\[)");
    private static final Pattern STATIC_CHANGE = Pattern.compile("\\A(?:java\\.util\\.)?(?:Collections|Arrays)\\s*\\.\\s*\\w+\\s*\\(\\s*([A-Za-z_$][\\w$]*)\\s*[,)]");

    private void walkExpr(Stmt s, Ctx c) {
        String code = src.substring(s.exprFrom, s.exprTo);
        for (String n : assignedIn(code)) {
            Val before = c.env.get(n);
            if (before != null && !isReactiveKind(before)) change(n, s, c, code, "`" + shown(code) + "` assigns it");
        }
        // xs.add(...), map.put(...), sb.append(...), o.field = ..., Collections.sort(xs): the object changes
        Matcher m = RECEIVER.matcher(code);
        if (!m.lookingAt()) m = STATIC_CHANGE.matcher(code);
        if (!m.lookingAt()) return;
        Val v = c.env.get(m.group(1));
        if (v == null || isReactiveKind(v) || v.kind == V.UNSET || v.kind == V.LOST) return;
        if (v.derived() || c.mode != YES || live(code, c.env)) change(m.group(1), s, c, code, "`" + shown(code) + "` changes it");
    }

    private void change(String name, Stmt s, Ctx c, String code, String why) {
        Val before = c.env.get(name);
        boolean live = c.mode != YES || before.derived() || live(code, c.env);
        Val v = new Val(live ? V.LOST : V.SERVER, name, s);
        v.type = before.type;
        v.mode = c.mode;
        v.state = v.live = live;
        v.why = "`" + name + "` depends on state, and " + why;
        c.env.put(name, v);
    }

    private Val lost(String name, Stmt s, Ctx c) {
        boolean live = c.mode != YES || Boolean.TRUE.equals(c.lost.get(name));
        Val v = new Val(live ? V.LOST : V.SERVER, name, s);
        v.state = v.live = live;
        v.why = "`" + name + "` depends on state and is changed inside " + compoundName(s);
        return v;
    }

    private void walkReturn(Stmt s, Ctx c) {
        s.result = result(s, s.exprFrom, s.exprTo, c);
        if (s.result.kind == 'C') hasConditions = true;
    }

    /** A return's expression; `return c ? a : b;` is if (c) return a; else return b; */
    private RNode result(Stmt s, int from, int to, Ctx c) {
        int[] t = ternary(from, to);
        if (t != null) {
            Bool bool = bool(t[0], t[1], s.env, c.mode, false);
            if (!bool.state || !c.inCompound) {
                RNode n = new RNode('C');
                n.stmt = s;
                n.from = from;
                n.to = to;
                n.bool = bool;
                n.a = result(s, t[2], t[3], c);
                n.b = result(s, t[4], t[5], c);
                return n;
            }
        }
        RNode n = new RNode('L');
        n.stmt = s;
        int[] r = trimmed(from, to);
        n.from = r[0];
        n.to = r[1];
        return n;
    }

    private boolean walkIf(Stmt s, Ctx c) {
        s.bool = bool(s.exprFrom, s.exprTo, s.env, c.mode, false);
        boolean state = s.bool.state;
        Ctx t = c.branch(state ? NO : c.mode);
        Ctx e = c.branch(state ? NO : c.mode);
        boolean ct = walk(s.then, t, false);
        boolean ce = s.els == null || walk(s.els, e, false);
        if (!ct && !ce) return false;
        if (!ct) c.reach = both(c.reach, both(not(s.bool), e.reach));
        else if (!ce) c.reach = both(c.reach, both(s.bool, t.reach));
        else if (t.reach != null || e.reach != null) c.reach = both(c.reach, combined('|', both(s.bool, t.reach), both(not(s.bool), e.reach)));
        if (!ct || !ce) {
            c.env = ct ? t.env : e.env;
            if (state && s.returns) c.mode = NO;
            else if (!state) c.mode = ct ? t.mode : e.mode;
            return true;
        }
        int mode = state ? (s.returns ? NO : c.mode) : t.mode == e.mode ? t.mode : MAYBE;
        Map<String, Val> env = new LinkedHashMap<>();
        Set<String> names = new LinkedHashSet<>(t.env.keySet());
        names.addAll(e.env.keySet());
        for (String n : names) {
            Val a = t.env.containsKey(n) ? t.env.get(n) : unset(n, s);
            Val b = e.env.containsKey(n) ? e.env.get(n) : unset(n, s);
            if (a != b && !c.inCompound && (state || c.mode == NO)) {
                a = behind(t.reach, n, s, a);
                b = behind(e.reach, n, s, b);
            }
            env.put(n, a == b ? a : c.inCompound ? lost(n, s, c) : cond(n, s, s.bool, a, b, Math.max(c.mode, mode)));
        }
        c.env = env;
        c.mode = mode;
        return true;
    }

    private Bool combined(char op, Bool a, Bool b) {
        return new Bool(op, a, b, a.from, a.to, a.env, a.mode, a.state || (b != null && b.state), false);
    }
    private Bool not(Bool a) { return combined('!', a, null); }
    private Bool both(Bool a, Bool b) { return a == null ? b : b == null ? a : combined('&', a, b); }

    /**
     * A value that the body only computes after `if (!admin) return ...` in the same branch: it is the branch's value,
     * but sent only when the server's part of that condition let anyone get to it.
     */
    private Val behind(Bool reach, String var, Stmt s, Val v) {
        if (reach == null || !reach.hasStatic() || v.kind == V.UNSET || v.kind == V.LOST || v.literal() || isReactiveKind(v)) return v;
        Val g = cond(var, s, reach, v, unset(var, s), v.mode);
        g.behind = true;
        g.type = v.type;
        g.state = v.state;
        g.live = v.live;
        return g;
    }

    /**
     * A loop, switch or try. The server runs it; the browser can't. A name assigned in it has the server's value
     * afterwards, unless state decides that value (then it is LOST).
     */
    private void walkCompound(Stmt s, Ctx c) {
        List<Object[]> assigns = new ArrayList<>(); // {name, expression, conditions around it}
        List<List<String>> returns = new ArrayList<>(), jumps = new ArrayList<>(); // the conditions around each
        collect(s, new ArrayList<String>(), assigns, returns, jumps);
        Set<String> state = new HashSet<>();
        for (Map.Entry<String, Val> e : c.env.entrySet()) if (e.getValue().state) state.add(e.getKey());
        boolean jump = false; // state decides when it stops or skips: it decides everything in it
        for (boolean again = true; again; ) {
            again = false;
            for (Object[] a : assigns) {
                String name = (String) a[0];
                if (state.contains(name)) continue;
                boolean dep = jump || readsNames((String) a[1], state);
                for (Object cond : (List<?>) a[2]) dep = dep || readsNames((String) cond, state);
                if (dep) { state.add(name); again = true; }
            }
            if (!jump) for (List<String> conds : jumps) for (String cond : conds) if (readsNames(cond, state)) { jump = true; again = true; }
        }
        boolean stateReturns = jump;
        for (List<String> conds : returns) for (String cond : conds) stateReturns |= readsNames(cond, state);
        if (s.returns && stateReturns) throw returnInside(s);

        Map<String, Boolean> lost = new HashMap<>();
        if (c.lost != null) lost.putAll(c.lost);
        for (Object[] a : assigns) {
            String name = (String) a[0];
            boolean l = state.contains(name);
            lost.put(name, l || Boolean.TRUE.equals(lost.get(name)));
            Val before = c.env.get(name);
            if (before == null || isReactiveKind(before)) continue;
            Val v = new Val(l || c.mode != YES ? V.LOST : V.SERVER, name, s);
            v.type = before.type;
            v.mode = c.mode;
            v.state = v.live = v.kind == V.LOST;
            v.why = "`" + name + "` depends on state and is changed inside " + compoundName(s);
            c.env.put(name, v);
        }
        Ctx in = new Ctx(new LinkedHashMap<>(c.env), c.mode, true);
        in.lost = lost;
        for (String[] d : s.declared) {
            Val v = lost(d[1], s, in);
            v.type = d[0];
            in.env.put(d[1], v);
        }
        boolean control = jump;
        for (Object[] a : assigns) if (a[0].equals("#")) for (Object cond : (List<?>) a[2]) control |= readsNames((String) cond, state);
        lost.put("#", control);
        for (Stmt k : s.kids) walk(Collections.singletonList(k), in, false, true);
        for (String p : pageVars) {
            Val v = in.env.get(p);
            if (v != null) c.env.put(p, v);
        }
    }

    private boolean readsNames(String code, Set<String> names) {
        if (code == null) return false;
        if (hasState && !serverPath && readsPath(code)) return true;
        boolean[] hit = new boolean[1];
        names(code, false, (n, h) -> { if (names.contains(n)) hit[0] = true; return n; });
        return hit[0];
    }

    private void collect(Stmt s, List<String> conds, List<Object[]> out, List<List<String>> returns, List<List<String>> jumps) {
        List<String> inner = conds;
        String code = src.substring(s.exprFrom, s.exprTo);
        if (s.kind == Kind.COMPOUND || s.kind == Kind.IF) {
            List<String> own = s.kind == Kind.IF ? Collections.singletonList(code) : s.headers;
            for (String h : own) for (String n : assignedIn(h)) out.add(new Object[] { n, h, conds });
            for (String[] d : s.declared) out.add(new Object[] { d[1], d[2], conds });
            inner = new ArrayList<>(conds);
            inner.addAll(own);
        }
        switch (s.kind) {
            case DECL:
                for (int k = 0; k < s.names.size(); k++) if (s.inits.get(k) != null) out.add(new Object[] { s.names.get(k), s.inits.get(k), conds });
                break;
            case ASSIGN:
                out.add(new Object[] { s.name, code, conds });
                break;
            case PAGE:
                out.add(new Object[] { "#", null, conds });
                break;
            case RETURN:
                returns.add(conds);
                break;
            case EXPR: {
                if (code.startsWith("break") || code.startsWith("continue")) jumps.add(conds);
                for (String n : assignedIn(code)) out.add(new Object[] { n, code, conds });
                Matcher m = RECEIVER.matcher(code);
                if (!m.lookingAt()) m = STATIC_CHANGE.matcher(code);
                if (m.lookingAt()) out.add(new Object[] { m.group(1), code, conds });
                break;
            }
            default:
                break;
        }
        for (Stmt k : s.kids) collect(k, inner, out, returns, jumps);
    }

    private CompileError returnInside(Stmt s) {
        return err(firstReturn(s).from, "What <" + comp.name + "> returns depends on state, so the browser chooses it again when the state changes, "
            + "but this return is inside " + compoundName(s) + ", which the browser can't follow. Choose what to return with if/else or ?:");
    }

    private static Stmt firstReturn(Stmt s) {
        if (s.kind == Kind.RETURN) return s;
        for (Stmt k : s.kids) if (k.returns) return firstReturn(k);
        return s;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Expressions

    private int[] trimmed(int from, int to) {
        while (true) {
            while (from < to && Character.isWhitespace(src.charAt(from))) from++;
            while (to > from && Character.isWhitespace(src.charAt(to - 1))) to--;
            if (to - from > 1 && src.charAt(from) == '(' && Analyzer.findMatchingDelim(src, from, '(', ')') == to - 1) {
                from++;
                to--;
                continue;
            }
            return new int[] { from, to };
        }
    }

    /** {condition from, to, then from, to, else from, to} of a `?:`, or null. */
    private int[] ternary(int from, int to) {
        int[] r = trimmed(from, to);
        String code = src.substring(r[0], r[1]);
        if (JavaToJs.findTopLevelAssignment(code) >= 0 || JavaToJs.findLambdaArrow(code) >= 0) return null;
        String[] t = JavaToJs.splitTernary(code);
        if (t == null) return null;
        int q = r[0] + t[0].length();
        int colon = q + 1 + t[1].length();
        return new int[] { r[0], q, q + 1, colon, colon + 1, r[1] };
    }

    Bool bool(int from, int to, Map<String, Val> env, int mode, boolean guarded) {
        int[] r = trimmed(from, to);
        from = r[0];
        to = r[1];
        String code = src.substring(from, to);
        boolean state = readsState(code, env);
        boolean guard = (guarded || mode != YES) && !booleanLocal(code, env);
        if (!state) return new Bool('S', null, null, from, to, env, mode, false, guard);
        Bool known = known(code, env);
        if (known != null) return new Bool('V', known, null, from, to, env, mode, true, guard);
        int[] t = ternary(from, to);
        if (t != null) {
            Bool c = bool(t[0], t[1], env, mode, guarded), x = side(t[2], t[3], env, mode), y = side(t[4], t[5], env, mode);
            Bool v = choice(c, x, y, from, to, env, mode, guard);
            return v.useful() ? v : new Bool('V', v, null, from, to, env, mode, true, guard);
        }
        if (JavaToJs.splitTernary(code) == null && JavaToJs.findTopLevelAssignment(code) < 0) {
            for (String op : new String[] { "||", "&&" }) {
                int at = topLevel(code, op);
                if (at < 0) continue;
                Bool a = bool(from, from + at, env, mode, guarded);
                Bool b = bool(from + at + 2, to, env, mode, guarded || a.state);
                return new Bool(op.charAt(0), a, b, from, to, env, mode, true, guard);
            }
            for (char op : EAGER) {
                int at = single(code, op);
                if (at < 0) continue;
                return eager(op, sure(bool(from, from + at, env, mode, guarded)), sure(bool(from + at + 1, to, env, mode, guarded)), from, to, env, mode, guard);
            }
            // `(admin && n > 0) == true`
            int eq = equality(code);
            if (eq >= 0) {
                boolean same = code.charAt(eq) == '=';
                int[] x = trimmed(from, from + eq), y = trimmed(from + eq + 2, to);
                String left = src.substring(x[0], x[1]), right = src.substring(y[0], y[1]);
                boolean first = left.equals("true") || left.equals("false");
                if (first || right.equals("true") || right.equals("false")) {
                    Bool of = first ? bool(y[0], y[1], env, mode, guarded) : bool(x[0], x[1], env, mode, guarded);
                    boolean yes = (first ? left : right).equals("true") == same;
                    if (!of.useful()) return new Bool('V', is(of, yes), null, from, to, env, mode, true, guard);
                    if (decidable(of)) return yes ? of : new Bool('!', of, null, from, to, env, mode, true, guard);
                }
            }
            if (code.startsWith("!") && eq < 0 && code.indexOf('(') != Analyzer.skipWsAndComments(code, 1)) {
                Bool of = bool(from + 1, to, env, mode, guarded);
                if (!of.useful()) return new Bool('V', not(of), null, from, to, env, mode, true, guard);
                if (decidable(of)) return new Bool('!', of, null, from, to, env, mode, true, guard);
            }
            if (code.startsWith("!")) {
                int p = Analyzer.skipWsAndComments(code, 1);
                if (p < code.length() && code.charAt(p) == '(' && Analyzer.findMatchingDelim(code, p, '(', ')') == code.length() - 1) {
                    return new Bool('!', bool(from + p, to, env, mode, guarded), null, from, to, env, mode, true, guard);
                }
            }
        }
        return new Bool('R', null, null, from, to, env, mode, true, guard);
    }

    /** A side of a boolean `?:`. */
    private Bool side(int from, int to, Map<String, Val> env, int mode) {
        int[] r = trimmed(from, to);
        String code = src.substring(r[0], r[1]);
        if (!code.equals("true") && !code.equals("false") && !code.equals("null")) return bool(from, to, env, mode, true);
        Bool k = new Bool(code.equals("null") ? 'R' : 'K', null, null, r[0], r[1], env, mode, false, false);
        k.value = code.equals("true");
        return k;
    }

    private static final Pattern NAME = Pattern.compile("[A-Za-z_$][\\w$]*");
    private static final Pattern IS_EQUAL = Pattern.compile("(.+?)\\s*\\.\\s*equals\\s*(\\(.*\\))", Pattern.DOTALL);
    private static final Pattern IS_NULL = Pattern.compile("Objects\\s*\\.\\s*(isNull|nonNull)\\s*(\\(.*\\))", Pattern.DOTALL);

    /**
     * What is known of a condition that tests a local: `show`, `!show`, `show == true`, `false != show`,
     * `Boolean.TRUE.equals(show)`, `label != null`, `Objects.isNull(label)`. null: nothing.
     */
    private Bool known(String code, Map<String, Val> env) {
        if (NAME.matcher(code).matches()) return test(env.get(code), true);
        Matcher m;
        int at = JavaToJs.splitTernary(code) == null && topLevel(code, "||") < 0 && topLevel(code, "&&") < 0
            && single(code, '|') < 0 && single(code, '^') < 0 && single(code, '&') < 0 ? equality(code) : -1;
        if (at >= 0) {
            boolean same = code.charAt(at) == '=';
            String a = bare(code.substring(0, at)), b = bare(code.substring(at + 2));
            if (a.equals("null") || TRUTH.matcher(a).matches()) { String x = a; a = b; b = x; }
            boolean not = false;
            while (a.startsWith("!")) { a = bare(a.substring(1)); not = !not; }
            if (!NAME.matcher(a).matches()) return null;
            if (b.equals("null")) return is(nullOf(env.get(a)), same);
            return TRUTH.matcher(b).matches() ? is(test(env.get(a), truth(b, true) ^ not), same) : null;
        }
        if (code.startsWith("!")) {
            String rest = bare(code.substring(1));
            return NAME.matcher(rest).matches() ? is(test(env.get(rest), true), false) : null;
        }
        if ((m = IS_NULL.matcher(code)).matches() && whole(m.group(2))) return is(nullOf(env.get(bare(m.group(2)))), m.group(1).equals("isNull"));
        if ((m = IS_EQUAL.matcher(code)).matches() && whole(m.group(2))) {
            String a = bare(m.group(1)), b = bare(m.group(2));
            if (TRUTH.matcher(a).matches()) { String x = a; a = b; b = x; }
            if (NAME.matcher(a).matches() && TRUTH.matcher(b).matches()) return test(env.get(a), truth(b, true));
        }
        return null;
    }

    private Bool is(Bool b, boolean yes) { return b == null || yes ? b : not(b); }

    static boolean whole(String parens) { return Analyzer.findMatchingDelim(parens, 0, '(', ')') == parens.length() - 1; }

    /** code without spaces and parentheses around it. */
    static String bare(String code) {
        code = code.trim();
        while (code.length() > 1 && code.charAt(0) == '(' && whole(code)) code = code.substring(1, code.length() - 1).trim();
        return code;
    }

    /** Where the last `==` or `!=` is that no parentheses are around, or -1. */
    private static int equality(String code) {
        String s = outside(code);
        return Math.max(s.lastIndexOf("=="), s.lastIndexOf("!="));
    }

    /** Where `&`, `|` or `^` (not `&&` or `||`) is, with no parentheses around it, or -1. */
    private static int single(String code, char op) {
        String s = outside(code);
        for (int i = s.indexOf(op); i >= 0; i = s.indexOf(op, i + 1)) {
            if (i + 1 < s.length() && (s.charAt(i + 1) == op || s.charAt(i + 1) == '=')) { i++; continue; }
            return i;
        }
        return -1;
    }

    /** code with what is in quotes and parentheses blanked out. */
    private static String outside(String code) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                int end = JavaToJs.skipQuoted(code, i);
                while (i < end) { out.append(' '); i++; }
                i--;
                continue;
            }
            if (c == ')' || c == ']' || c == '}') depth--;
            out.append(depth > 0 ? ' ' : c);
            if (c == '(' || c == '[' || c == '{') depth++;
        }
        return out.toString();
    }

    private static final Pattern NAME_OR_NOT = Pattern.compile("!?\\s*([A-Za-z_$][\\w$]*)");

    /** `admin` or `!admin`, a boolean: evaluating it can't fail, wherever it is done. */
    private static boolean booleanLocal(String code, Map<String, Val> env) {
        Matcher m = NAME_OR_NOT.matcher(code);
        Val v = m.matches() ? env.get(m.group(1)) : null;
        return v != null && v.kind != V.UNSET && v.type.equals("boolean");
    }

    static int topLevel(String s, String op) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') { i = JavaToJs.skipQuoted(s, i) - 1; continue; }
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (depth == 0 && s.startsWith(op, i)) return i;
        }
        return -1;
    }

    interface Fragment2 { boolean at(String code, boolean handler); }
    interface Name { String at(String name, boolean handler); }
    interface Test { boolean at(Val v); }

    /** Calls fn with code and the code of every expression in its markup, until it returns true. */
    private boolean eachFragment(String code, boolean handler, Fragment2 fn) {
        if (fn.at(code, handler)) return true;
        Matcher m = JavaEmitter.JSX_REF.matcher(code);
        while (m.find()) if (eachFragment(jsx.get(Integer.parseInt(m.group(1))), handler, fn)) return true;
        return false;
    }

    private boolean eachFragment(JsxNode node, boolean handler, Fragment2 fn) {
        List<Attr> attrs = Collections.emptyList();
        List<JsxNode> children = Collections.emptyList();
        if (node instanceof Element) {
            attrs = ((Element) node).attrs();
            children = ((Element) node).children();
        } else if (node instanceof Component) {
            attrs = ((Component) node).attrs();
            children = ((Component) node).children();
        } else if (node instanceof JsxAst.Fragment) {
            children = ((JsxAst.Fragment) node).children();
        } else if (node instanceof Expr) {
            return eachFragment(((Expr) node).code(), handler, fn);
        }
        for (Attr a : attrs) {
            if (a.kind().equals("expr") && eachFragment(a.value(), handler || isEvent(a), fn)) return true;
        }
        for (JsxNode c : children) if (eachFragment(c, handler, fn)) return true;
        return false;
    }

    static boolean isEvent(Attr a) { return a.name().matches("on[A-Z].*"); }

    private boolean reads(String code, Map<String, Val> env, Test test) {
        boolean[] hit = new boolean[1];
        names(code, false, (n, h) -> {
            Val v = env.get(n);
            if (v != null && test.at(v)) hit[0] = true;
            return n;
        });
        return hit[0];
    }

    private static boolean permission(String code) {
        return code.contains("isAllowed(") || code.contains("is_allowed(") || code.contains("Permissions.allowed(");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What only another address shows
    //
    // `Page.path().equals("/staff") ? phone : ""` could follow the address in the browser, but then every page would
    // have the phone in its source. So the server decides where the address chooses a value that only it has, and that
    // place doesn't follow. What a condition on state chooses is sent: the browser has to have it.

    /** Whether Page.path() is the server's here, as other things that read no state. */
    boolean serverPath;

    /** The server's values that code reads: all of them, those it reads at every address, and those only at some. */
    private static final class Asked {
        final Set<String> all = new HashSet<>(), sure = new HashSet<>(), some = new HashSet<>();
        boolean path, state;

        Asked add(Asked o) {
            all.addAll(o.all);
            sure.addAll(o.sure);
            some.addAll(o.some);
            path |= o.path;
            state |= o.state;
            return this;
        }

        Asked read(String name) {
            all.add(name);
            sure.add(name);
            return this;
        }

        /** Computed from values: note.length() and note.isEmpty() are other values than the note, which they don't show. */
        Asked made(String code) {
            if (path || state || all.isEmpty() || !some.isEmpty() || !sure.containsAll(all)) return this;
            return new Asked().read("= " + code.replaceAll("\\s+", " "));
        }

        /** The address chooses from it: rows.filter(r -> r.path.equals(Page.path())). */
        Asked chosen() {
            some.addAll(all);
            sure.clear();
            return this;
        }

        boolean hides() { return path && !sure.containsAll(some); }
    }

    private static Asked choose(Asked c, Asked... of) {
        Asked out = new Asked(), any = new Asked();
        Set<String> each = new HashSet<>(of[0].sure);
        for (Asked o : of) {
            any.add(o);
            each.retainAll(o.sure);
        }
        out.path = c.path || any.path;
        out.state = c.state || any.state;
        out.all.addAll(c.all);
        out.all.addAll(any.all);
        out.some.addAll(any.some);
        if (c.state) {
            out.sure.addAll(out.all);
        } else {
            if (c.path) {
                out.sure.addAll(c.all); // (what the address is compared with)
                out.some.addAll(any.all);
                out.some.removeAll(each);
            }
            out.sure.addAll(each);
        }
        return out;
    }

    /** Whether the server decides what is shown here, although code reads the address. */
    boolean stays(String code, Map<String, Val> env) {
        if (!eachFragment(code, false, (f, h) -> !h && readsPath(f)) && !reads(code, env, v -> v.live)) return false;
        Asked a = ask(code, env, Collections.<String>emptySet());
        return !a.state && a.hides();
    }

    /** Whether what the component returns, or its title, is such a choice. After analyze(). */
    boolean returnsBehindPath() {
        for (Unit u : units) {
            if (ask(u.root).hides()) return true;
            for (RNode l : u.leaves) for (String p : pageVars) if (l.stmt.env.get(p) != null && ask(l.stmt.env.get(p)).hides()) return true;
        }
        return false;
    }

    // Values and returns are shared between branches: each is asked once
    private final Map<Object, Asked> asked = new IdentityHashMap<>();

    private Asked ask(RNode n) {
        if (n == null || n.kind == 'E') return new Asked();
        if (!asked.containsKey(n)) asked.put(n, askNode(n));
        return new Asked().add(asked.get(n));
    }

    private Asked askNode(RNode n) {
        if (n.kind == 'X') return ask(n.a);
        if (n.kind == 'C') return choose(ask(n.bool), ask(n.a), ask(n.b));
        Asked a = ask(code(n), n.stmt.env, Collections.<String>emptySet());
        a.some.clear(); // (each {...} of the markup says for itself: stays())
        return a;
    }

    private Asked ask(Bool b) { return test(src.substring(b.from, b.to), b.env, Collections.<String>emptySet()); }

    /** A condition: it shows nothing of what it reads. */
    private Asked test(String code, Map<String, Val> env, Set<String> own) {
        Asked a = ask(code, env, own);
        return code.contains("__lyn_jsx__") ? a : a.made("if " + bare(blankComments(code)));
    }

    private final Set<Val> asking = Collections.newSetFromMap(new IdentityHashMap<Val, Boolean>());

    private Asked ask(Val v) {
        if (v == null || v.kind == V.UNSET) return new Asked();
        if (v.state && v.kind != V.LEAF && v.kind != V.COND) {
            Asked a = new Asked();
            a.state = true;
            return a;
        }
        if (!v.live || v.kind != V.LEAF && v.kind != V.COND) return v.literal() ? new Asked() : new Asked().read(v.var);
        if (asked.containsKey(v)) return new Asked().add(asked.get(v));
        if (!asking.add(v)) return new Asked().read(v.var);
        try {
            Asked a = v.kind == V.LEAF ? ask(v.code, v.env, Collections.<String>emptySet()) : choose(ask(v.bool), ask(v.a), ask(v.b));
            asked.put(v, a);
            return new Asked().add(a);
        } finally {
            asking.remove(v);
        }
    }

    private Asked ask(String code, Map<String, Val> env, Set<String> own) {
        code = bare(blankComments(code));
        int arrow = JavaToJs.findLambdaArrow(code);
        if (arrow >= 0) {
            Set<String> inner = new HashSet<>(own);
            inner.addAll(declaredIn(code));
            String run = bare(code.substring(arrow + 2));
            Asked a = ask(run, env, inner);
            return run.startsWith("{") && a.path ? a.chosen() : a;
        }
        String[] t = JavaToJs.splitTernary(code);
        if (t != null) return choose(test(t[0], env, own), ask(t[1], env, own), ask(t[2], env, own));
        for (String op : new String[] { "||", "&&" }) {
            int at = topLevel(code, op);
            if (at >= 0) return choose(test(code.substring(0, at), env, own), test(code.substring(at + 2), env, own), new Asked());
        }
        String[] joined = JavaToJs.splitTopLevel(code, '+').toArray(new String[0]);
        if (joined.length > 1) {
            Asked all = new Asked();
            for (String part : joined) all.add(ask(part, env, own));
            return all;
        }
        Asked a = askParts(code, env, own);
        return code.contains("__lyn_jsx__") || code.matches("[A-Za-z_$][\\w$]*") ? a : a.made(code);
    }

    // Calls that give back a part of what they are called on, or whatever another function of the file does
    private static final Set<String> CHOOSING = Java8.setOf("filter", "get", "getOrDefault", "find", "findFirst", "remove", "pick", "switch");

    private Asked askParts(String code, Map<String, Val> env, Set<String> own) {
        Asked out = new Asked(), chain = new Asked();
        String called = null; // the name before a `(`
        for (int i = 0; i < code.length(); ) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                i = JavaToJs.skipQuoted(code, i);
                called = null;
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                int end = Analyzer.findMatchingDelim(code, i, c, c == '(' ? ')' : c == '[' ? ']' : '}');
                if (end < 0) end = code.length() - 1;
                Asked in = new Asked();
                for (String line : JavaToJs.splitTopLevel(code.substring(i + 1, Math.max(i + 1, end)), ';')) for (String part : JavaToJs.splitTopLevel(line, ',')) in.add(ask(part, env, own));
                boolean member = called != null && called.startsWith(".");
                String name = member ? called.substring(1) : called;
                if (in.path && (c == '[' || c == '{' || name != null && (CHOOSING.contains(name) || !member && fileFunctions.contains(name)))) {
                    in.chosen();
                    chain.chosen();
                }
                chain.add(in);
                called = null;
                i = end + 1;
                continue;
            }
            if (Character.isJavaIdentifierStart(c)) {
                int e = i;
                while (e < code.length() && Character.isJavaIdentifierPart(code.charAt(e))) e++;
                String word = code.substring(i, e);
                int next = Analyzer.skipWsAndComments(code, e), before = i - 1;
                while (before >= 0 && Character.isWhitespace(code.charAt(before))) before--;
                boolean member = before >= 0 && code.charAt(before) == '.', call = next < code.length() && code.charAt(next) == '(';
                called = call ? (member ? "." : "") + word : null;
                i = call ? next : e;
                if (word.equals("__lyn_jsx__")) {
                    int close = code.indexOf(')', e);
                    chain.add(askMarkup(jsx.get(Integer.parseInt(code.substring(next + 1, close).trim())), env, own));
                    i = close + 1;
                    called = null;
                } else if (word.equals("Page") && code.startsWith(".path", e)) {
                    chain.path = true;
                    i = e + 5;
                    if (code.startsWith("()", i)) i += 2;
                } else if (!member && !call) {
                    if (own.contains(word)) {
                        // (what is read of a row: row.phone, row.get("phone"))
                        Matcher m = MEMBERS.matcher(code);
                        m.region(e, code.length());
                        String what = m.lookingAt() ? m.group().replaceAll("\\s+", "") : "";
                        chain.read(word + what);
                        i = e + (m.lookingAt() ? m.end() - e : 0);
                    } else if (env.get(word) != null) {
                        chain.add(ask(env.get(word)));
                    }
                }
                continue;
            }
            if (c != '.' && !Character.isWhitespace(c)) {
                out.add(chain);
                chain = new Asked();
                called = null;
            }
            i++;
        }
        return out.add(chain);
    }

    private static final Pattern MEMBERS = Pattern.compile("(?:\\s*\\.\\s*(?:get\\s*\\(\\s*\"[^\"]*\"\\s*\\)|[A-Za-z_$][\\w$]*\\s*\\(\\s*\\)|[A-Za-z_$][\\w$]*(?![\\w$]|\\s*\\()))+");

    private Asked askMarkup(JsxNode node, Map<String, Val> env, Set<String> own) {
        Asked out = new Asked();
        List<Attr> attrs = node instanceof Element ? ((Element) node).attrs() : node instanceof Component ? ((Component) node).attrs() : Collections.<Attr>emptyList();
        List<JsxNode> children = node instanceof Element ? ((Element) node).children() : node instanceof Component ? ((Component) node).children()
            : node instanceof JsxAst.Fragment ? ((JsxAst.Fragment) node).children() : Collections.<JsxNode>emptyList();
        if (node instanceof Expr) out.add(ask(((Expr) node).code(), env, own));
        for (Attr a : attrs) if (a.kind().equals("expr") && !isEvent(a)) out.add(ask(a.value(), env, own));
        for (JsxNode c : children) out.add(askMarkup(c, env, own));
        out.state = false; // (state in the markup updates that markup, whoever decides on it)
        return out;
    }

    private static boolean readsPath(String code) { return code.contains("Page.path"); }

    /** Whether code depends on state. Page.path does in a component with state (navigate(..., shallow) changes it). */
    private boolean readsState(String code, Map<String, Val> env) {
        return reads(code, env, v -> v.state) || (hasState && !serverPath && eachFragment(code, false, (f, h) -> readsPath(f)));
    }

    /** Whether the browser computes code again: it depends on state, the page's path or permissions. */
    boolean live(String code, Map<String, Val> env) {
        return reads(code, env, v -> v.live || changes(v)) || eachFragment(code, false, (f, h) -> (!serverPath && readsPath(f)) || permission(f));
    }

    /** A local that event handlers assign after the body did: the browser has the server's value and changes it. */
    boolean changes(Val v) {
        return v.kind != V.PROP && v.kind != V.UNSET && !isReactiveKind(v) && handlerAssigned.contains(v.var);
    }

    boolean markup(String code, Map<String, Val> env) {
        return JavaEmitter.JSX_REF.matcher(code).find() || reads(code, env, v -> v.markup);
    }

    private static boolean isNodeType(String type) { return type != null && type.contains("LynNode"); }

    /** Whether code's value may be markup (then it needs a block, not a text). */
    boolean node(String code, Map<String, Val> env) {
        return markup(code, env) || reads(code, env, v -> isNodeType(v.type) && v.kind != V.PROP);
    }

    boolean events(String code, Map<String, Val> env) {
        return eachFragment(code, false, (f, h) -> h) || reads(code, env, v -> v.events);
    }

    /**
     * Calls fn with each variable code reads (its markup included) and returns the code with the names fn returns.
     * Strings, member names (a.x), function names (x(...)) and, in handlers, the handler's own variables are passed over.
     */
    String names(String code, boolean handler, Name fn) {
        return names(code, handler, handler ? declaredIn(code) : Collections.<String>emptySet(), fn);
    }

    private boolean shallow;

    /** Renames variables in code, not in its markup. */
    String rename(String code, Map<String, String> names) {
        shallow = true;
        try {
            return names(code, false, (n, h) -> names.getOrDefault(n, n));
        } finally {
            shallow = false;
        }
    }

    String names(String code, boolean handler, Set<String> own, Name fn) {
        StringBuilder out = new StringBuilder(code.length() + 16);
        int len = code.length();
        for (int i = 0; i < len; ) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                int e = JavaToJs.skipQuoted(code, i);
                out.append(code, i, e);
                i = e;
                continue;
            }
            if (c == '/' && i + 1 < len && (code.charAt(i + 1) == '/' || code.charAt(i + 1) == '*')) {
                int e = Analyzer.skipWsAndComments(code, i);
                out.append(code, i, e);
                i = e;
                continue;
            }
            if (!Character.isJavaIdentifierPart(c)) { out.append(c); i++; continue; }
            int e = i;
            while (e < len && Character.isJavaIdentifierPart(code.charAt(e))) e++;
            String word = code.substring(i, e);
            if (word.equals("__lyn_jsx__")) {
                int close = code.indexOf(')', e);
                if (shallow) {
                    out.append(code, i, close + 1);
                    i = close + 1;
                    continue;
                }
                int idx = Integer.parseInt(code.substring(e + 1, close).trim());
                JsxNode node = jsx.get(idx);
                JsxNode mapped = names(node, handler, own, fn);
                if (mapped == node) {
                    out.append(code, i, close + 1);
                } else {
                    out.append("__lyn_jsx__(").append(jsx.size()).append(')');
                    jsx.add(mapped);
                }
                i = close + 1;
                continue;
            }
            int before = i - 1;
            while (before >= 0 && Character.isWhitespace(code.charAt(before))) before--;
            int next = Analyzer.skipWsAndComments(code, e);
            boolean member = before >= 0 && code.charAt(before) == '.' || before > 0 && code.charAt(before) == ':' && code.charAt(before - 1) == ':';
            boolean variable = !Character.isDigit(c) && !member && !(next < len && code.charAt(next) == '(') && !own.contains(word);
            out.append(variable ? fn.at(word, handler) : word);
            i = e;
        }
        return out.toString();
    }

    private JsxNode names(JsxNode node, boolean handler, Set<String> own, Name fn) {
        if (node instanceof Expr) {
            Expr ex = (Expr) node;
            String code = names(ex.code(), handler, own, fn);
            return code.equals(ex.code()) ? node : new Expr(code, ex.line());
        }
        if (node instanceof JsxAst.Fragment) {
            JsxAst.Fragment f = (JsxAst.Fragment) node;
            List<JsxNode> kids = names(f.children(), handler, own, fn);
            return kids == f.children() ? node : new JsxAst.Fragment(kids, f.line());
        }
        if (node instanceof Element) {
            Element el = (Element) node;
            List<Attr> attrs = attrNames(el.attrs(), handler, own, fn);
            List<JsxNode> kids = names(el.children(), handler, own, fn);
            return attrs == el.attrs() && kids == el.children() ? node : new Element(el.tag(), attrs, kids, el.line());
        }
        if (node instanceof Component) {
            Component cp = (Component) node;
            List<Attr> attrs = attrNames(cp.attrs(), handler, own, fn);
            List<JsxNode> kids = names(cp.children(), handler, own, fn);
            return attrs == cp.attrs() && kids == cp.children() ? node : new Component(cp.name(), attrs, kids, cp.line());
        }
        return node;
    }

    private List<JsxNode> names(List<JsxNode> nodes, boolean handler, Set<String> own, Name fn) {
        List<JsxNode> out = new ArrayList<>();
        boolean changed = false;
        for (JsxNode n : nodes) {
            JsxNode m = names(n, handler, own, fn);
            changed |= m != n;
            out.add(m);
        }
        return changed ? out : nodes;
    }

    private List<Attr> attrNames(List<Attr> attrs, boolean handler, Set<String> own, Name fn) {
        List<Attr> out = new ArrayList<>();
        boolean changed = false;
        for (Attr a : attrs) {
            if (!a.kind().equals("expr")) { out.add(a); continue; }
            boolean h = handler || isEvent(a);
            Set<String> mine = own;
            if (h) {
                mine = new HashSet<>(own);
                mine.addAll(declaredIn(a.value()));
            }
            String code = names(a.value(), h, mine, fn);
            changed |= !code.equals(a.value());
            out.add(code.equals(a.value()) ? a : new Attr(a.name(), a.kind(), code, a.line()));
        }
        return changed ? out : attrs;
    }

    private static final Pattern LAMBDA_PARAMS = Pattern.compile("(?:([A-Za-z_$][\\w$]*)|\\(([^()]*)\\))\\s*->");
    private static final Pattern LOCAL_DECL = Pattern.compile("(?<![\\w$.])([A-Za-z_$][\\w$.]*)(?:\\s*<[^;(){}=]*>)?(?:\\s*\\[\\s*\\])*\\s+([A-Za-z_$][\\w$]*)\\s*(?:=(?!=)|;|:)");
    private static final Set<String> NOT_TYPES = Java8.setOf("return", "else", "throw", "new", "case", "instanceof", "do", "assert", "yield");

    /** The variables a handler declares itself: its parameters and locals. */
    static Set<String> declaredIn(String raw) {
        String code = blankComments(raw);
        Set<String> out = new HashSet<>();
        Matcher m = LAMBDA_PARAMS.matcher(code);
        while (m.find()) {
            for (String p : (m.group(1) != null ? m.group(1) : m.group(2)).split(",")) {
                String t = p.trim();
                if (!t.isEmpty()) out.add(t.substring(t.lastIndexOf(' ') + 1));
            }
        }
        m = LOCAL_DECL.matcher(code);
        int at = 0;
        while (m.find(at)) {
            if (NOT_TYPES.contains(m.group(1))) { at = m.start(2); continue; }
            out.add(m.group(2));
            at = m.end(2);
        }
        return out;
    }

    private static final Pattern ASSIGNED = Pattern.compile("(?<![\\w$.])([A-Za-z_$][\\w$]*)\\s*(?:(?:[-+*/%&|^]|<<|>>>?)?=(?!=)|\\+\\+|--)");
    private static final Pattern PRE_STEP = Pattern.compile("(?:\\+\\+|--)\\s*([A-Za-z_$][\\w$]*)");

    /** The names code assigns: x = ..., x += ..., x++, --x (not in strings). */
    static Set<String> assignedIn(String raw) {
        StringBuilder code = new StringBuilder(blankComments(raw));
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c != '"' && c != '\'') continue;
            int e = JavaToJs.skipQuoted(code.toString(), i);
            for (int k = i + 1; k < e - 1; k++) code.setCharAt(k, ' ');
            i = e - 1;
        }
        Set<String> out = new LinkedHashSet<>();
        Matcher m = ASSIGNED.matcher(code);
        while (m.find()) out.add(m.group(1));
        m = PRE_STEP.matcher(code);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What the component returns

    private static final class Cont {
        final List<Stmt> list;
        final int index;
        final Cont next;
        Cont(List<Stmt> list, int index, Cont next) { this.list = list; this.index = index; this.next = next; }
    }

    private static final int BUDGET = 2000;
    private int budget = 0;

    private RNode build(List<Stmt> list, int index, Cont cont) {
        budget++;
        for (int i = index; i < list.size() && budget <= BUDGET; i++) {
            Stmt s = list.get(i);
            if (s.kind == Kind.THROW) return new RNode('E');
            if (!s.returns) continue;
            Cont rest = new Cont(list, i + 1, cont);
            switch (s.kind) {
                case RETURN: return s.result != null ? s.result : new RNode('E');
                case BLOCK: return build(s.kids, 0, rest);
                case IF: {
                    RNode n = new RNode('C');
                    n.stmt = s;
                    n.bool = s.bool;
                    if (s.bool == null) return new RNode('E'); // not reached
                    n.a = build(s.then, 0, rest);
                    n.b = s.els == null ? build(list, i + 1, cont) : build(s.els, 0, rest);
                    return n;
                }
                default: {
                    RNode n = new RNode('X');
                    n.stmt = s;
                    n.a = build(list, i + 1, cont);
                    return n;
                }
            }
        }
        return cont != null && budget <= BUDGET ? build(cont.list, cont.index, cont.next) : new RNode('E');
    }

    private CompileError tooMany(Stmt s) {
        return err(s.from, "Too many ifs decide together what depends on state here. Split <" + comp.name + "> into smaller components");
    }

    private static void leaves(RNode n, Set<RNode> out) {
        if (n.kind == 'L') out.add(n);
        if (n.kind == 'X') insideLeaves(n.stmt, out);
        if (n.a != null) leaves(n.a, out);
        if (n.b != null) leaves(n.b, out);
    }

    private static void insideLeaves(Stmt s, Set<RNode> out) {
        if (s.kind == Kind.RETURN && s.result != null) leaves(s.result, out);
        for (Stmt k : s.kids) insideLeaves(k, out);
    }

    private static boolean chosenByState(RNode n) {
        return (n.kind == 'C' && n.bool.state) || (n.a != null && chosenByState(n.a)) || (n.b != null && chosenByState(n.b));
    }

    private void units(RNode n) {
        if (n.kind == 'E') return;
        if (chosenByState(n)) {
            if (n.kind == 'C' && !n.bool.state) {
                // The server decides this one, unless both ways lead to the same return
                Set<RNode> a = new LinkedHashSet<>(), b = new HashSet<>();
                leaves(n.a, a);
                leaves(n.b, b);
                if (Collections.disjoint(a, b)) {
                    units(n.a);
                    units(n.b);
                    return;
                }
            }
            if (n.kind == 'X') {
                Set<RNode> in = new LinkedHashSet<>();
                insideLeaves(n.stmt, in);
                for (RNode l : in) unit(l, false);
                units(n.a);
                return;
            }
            unit(n, true);
            return;
        }
        Set<RNode> all = new LinkedHashSet<>();
        leaves(n, all);
        for (RNode l : all) unit(l, false);
    }

    private void unit(RNode root, boolean block) {
        if (root.unit != null) return;
        Unit u = new Unit();
        u.root = root;
        Set<RNode> all = new LinkedHashSet<>();
        leaves(root, all);
        u.leaves.addAll(all);
        if (!block) {
            String code = code(root);
            // Markup has its own bindings; code around it that state changes makes the whole return one block
            String around = JavaEmitter.JSX_REF.matcher(code).replaceAll("null");
            block = live(around, root.stmt.env) || events(around, root.stmt.env);
        } else {
            noCompound(root);
            for (RNode l : all) {
                Matcher m = JavaEmitter.JSX_ALONE.matcher(code(l));
                if (!m.matches()) continue;
                JsxNode n = jsx.get(Integer.parseInt(m.group(1)));
                if (n instanceof Element && Java8.setOf("html", "head", "body").contains(((Element) n).tag().toLowerCase(Locale.ROOT))) {
                    throw err(l.from, "<" + ((Element) n).tag() + "> is chosen by state here, and the browser can't replace the document. "
                        + "Return one <" + ((Element) n).tag() + "> and put the condition inside it");
                }
            }
        }
        u.block = block;
        for (RNode l : all) l.unit = u;
        root.unit = u;
        units.add(u);
    }

    private void noCompound(RNode n) {
        if (n.kind == 'X') throw returnInside(n.stmt);
        if (n.a != null) noCompound(n.a);
        if (n.b != null) noCompound(n.b);
    }

    String code(RNode leaf) { return src.substring(leaf.from, leaf.to); }

    // ---------------------------------------------------------------------------------------------------------------
    // The browser's side: names and code

    static final String FAILED = "__pe.php.raise(new Error(\"a condition failed on the server\"))";

    /** code as the browser runs it, with the names its values have there. */
    String js(String code, Map<String, Val> env, boolean handler) {
        if (handler) {
            Set<String> own = declaredIn(code);
            for (String n : assignedIn(code)) {
                Val v = own.contains(n) ? null : env.get(n);
                if (v != null && (v.derived() || v.kind == V.LOST)) throw assignedInHandler(n);
            }
        }
        return parts.js(code, env, handler);
    }

    private CompileError assignedInHandler(String name) {
        Pattern p = Pattern.compile("(?<![\\w$.])" + Pattern.quote(name) + "\\s*(?:[-+*/%]?=(?!=)|\\+\\+|--)");
        String[] lines = rawSource == null ? new String[0] : rawSource.split("\n", -1);
        int at = comp.line;
        for (int l = Math.max(0, comp.line - 1), seen = 0; l < lines.length; l++) {
            if (lines[l].contains("->")) seen = 1;
            if (seen == 1 && p.matcher(lines[l]).find()) { at = l + 1; break; }
        }
        return new CompileError("`" + name + "` is computed from state, so an event handler can't assign it: change the state it is computed "
            + "from, or keep it in state(...) (in <" + comp.name + ">)", file, at, 1);
    }

    String rawSource;

    /** The name of a value in the browser; the first time, what the browser needs to have it. */
    String key(Val v) {
        if (v.kind == V.UNSET) return "null";
        if (v.kind == V.LOST) throw lostError(v);
        if (v.key == null) {
            String k = v.var;
            for (int n = 2; taken.containsKey(k); n++) k = v.var + "__" + n;
            v.key = k;
            taken.put(k, v);
        }
        if (!v.registered) {
            v.registered = true;
            if (v.derived()) {
                plan.derivedVars.put(v.key, "null");
                if (v.mode != YES && v.stmt != null) {
                    plan.derivedHints.put(v.key, new Object[] { line(v.stmt.from), "`" + v.var + "` is computed where the server doesn't always come (inside an "
                        + "if that reads state, or after a return that depends on state), so the browser has to compute it, and it can't. "
                        + "Compute `" + v.var + "` before the first if that reads state" });
                }
                plan.derivedVars.put(v.key, js(v));
            } else {
                plan.stateVars.add(v.key);
            }
        }
        return v.key;
    }

    private CompileError lostError(Val v) {
        return err(v.stmt.from, v.why + ", which the browser can't follow. "
            + (v.isPage() ? "Call it once with a value chosen by if/else or ?:"
                : "Compute it in one expression (count(...), sum(...), filter(...), map(...), ?:) or assign it with = in if/else"));
    }

    /** A value's code: an expression, or a tree of conditions as nested ?:. */
    private String js(Val v) {
        if (++work > 20000) throw tooMany(v.stmt);
        if (v.kind == V.LEAF) return parts(v) ? js(v.bool) : js(v.code, v.env, false);
        if (v.behind) {
            need(v.bool);
            return part(v.a);
        }
        return "(" + js(v.bool) + ") ? (" + part(v.a) + ") : (" + part(v.b) + ")";
    }

    /** Whether a boolean value is sent as the conditions it is made of, those the server decides as their result. */
    private boolean parts(Val v) { return v.bool != null && decidable(v.bool); }

    boolean decidable(Bool b) {
        if (b.decidable == null) b.decidable = isDecidable(b);
        return b.decidable;
    }

    private boolean isDecidable(Bool b) {
        if ((b.a != null && !decidable(b.a)) || (b.b != null && !decidable(b.b))) return false;
        if (b.op != 'S' || b.flag != null) return true;
        if (b.guarded && bound(b)) return false;
        return !reads(src.substring(b.from, b.to), b.env, v -> v.kind != V.UNSET && v.kind != V.PROP && (v.mode != YES || handlerAssigned.contains(v.var)));
    }

    private String part(Val v) {
        if (v.literal()) return v.code;
        if (!v.derived() || v.kind == V.UNSET) return key(v);
        boolean mayFail = v.kind == V.LEAF && v.mode != YES && !v.markup && v.code.indexOf('(') >= 0;
        return (v.refs > 1 || mayFail) && !v.isPage() ? key(v) : js(v);
    }

    private String js(Bool b) {
        need(b);
        return boolJs(b);
    }

    private String boolJs(Bool b) {
        switch (b.op) {
            case 'S': return b.flag.name();
            case 'K': return String.valueOf(b.value);
            case 'V':
                if (b.choice != null) return "((" + boolJs(b.choice[0]) + ") ? (" + boolJs(b.choice[1]) + ") : (" + boolJs(b.choice[2]) + "))";
                return js(src.substring(b.from, b.to), b.env, false);
            case 'R': return js(src.substring(b.from, b.to), b.env, false);
            case '!': return "!(" + boolJs(b.a) + ")";
            case '^': return "!(" + boolJs(b.a) + ") != !(" + boolJs(b.b) + ")";
            default: return "(" + boolJs(b.a) + ") " + b.op + b.op + " (" + boolJs(b.b) + ")";
        }
    }

    private static final Pattern PATTERN_VAR = Pattern.compile("\\binstanceof\\s+(?:final\\s+)?[\\w$.]+(?:\\s*<[^>]*>)?\\s+[A-Za-z_$]");

    /** Conditions that declare or assign a variable can only be evaluated where they stand. */
    private boolean bound(Bool b) {
        String code = src.substring(b.from, b.to);
        return PATTERN_VAR.matcher(code).find() || !assignedIn(code).isEmpty();
    }

    /** Gives the parts of a condition that the server decides their flags. */
    private void need(Bool b) {
        if (b.done) return;
        b.done = true;
        if (b.a != null) need(b.a);
        if (b.b != null) need(b.b);
        if (b.op != 'S' || b.flag != null) return;
        String code = src.substring(b.from, b.to);
        names(code, false, (n, h) -> {
            Val v = b.env.get(n);
            if (v == null) return n;
            if (handlerAssigned.contains(n) && v.kind != V.PROP) {
                throw err(b.from, "`" + n + "` is changed by an event handler and read by this condition: declare it with state(...), so the "
                    + "browser can follow it");
            }
            if (v.mode != YES && v.kind != V.UNSET) {
                throw err(v.stmt == null ? b.from : v.stmt.from, "`" + n + "` is computed where the server doesn't always come (inside an if that reads state, or after a "
                    + "return that depends on state), but the condition `" + shown(code) + "`, which the server decides, reads it. Compute `" + n
                    + "` before the first if that reads state");
            }
            return n;
        });
        if (b.guarded && bound(b)) {
            throw err(b.from, "The condition `" + shown(code) + "` declares or assigns a variable, and state decides whether it is reached. "
                + "Compute it in a local before the if");
        }
        b.flag = new Flag(++flagSeq, b.guarded);
        if (b.param != null) atStart.add(b.flag.name() + " = " + b.param + ";");
        plan.rawNames.put(b.flag.name(), b.guarded ? "(p." + b.flag.name() + " ?? " + FAILED + ")" : "p." + b.flag.name());
    }

    private String js(RNode n) {
        if (++work > 20000) throw tooMany(n.stmt);
        if (n.kind == 'E') return "null";
        if (n.kind == 'L') {
            String code = code(n);
            return code.isEmpty() ? "null" : js(code, n.stmt.env, false);
        }
        return "(" + js(n.bool) + ") ? (" + js(n.a) + ") : (" + js(n.b) + ")";
    }

    void planBlock(Unit u, int blockId) {
        u.blockId = blockId;
        u.js = js(u.root);
    }

    /** Notes that a unit's browser code has this code in it; returns it as the browser runs it. */
    String use(Unit u, String code, Map<String, Val> env, boolean handler) {
        u.needs.add(new Object[] { code, env, handler });
        return js(code, env, handler);
    }

    /** The reactive Page.title/head/redirect calls: {kind, code}, each with the value it has for every return. */
    List<String[]> pageBindings() {
        List<String[]> out = new ArrayList<>();
        for (String var : pageVars) {
            List<Val> vals = new ArrayList<>();
            boolean any = false;
            for (Unit u : units) {
                Val v = pageValue(u.root, var);
                if (!v.live) v = null;
                any |= v != null;
                vals.add(v);
            }
            if (!any) continue;
            StringBuilder js = new StringBuilder();
            for (int i = 0; i < units.size(); i++) {
                if (vals.get(i) == null) continue;
                Unit u = units.get(i);
                if (units.size() > 1) {
                    js.append("(__r == ").append(u.id).append(") ? (");
                    plan.rawNames.put("__r", "p.__r");
                }
                js.append(vals.get(i).kind == V.LOST ? key(vals.get(i)) : js(vals.get(i)));
                if (units.size() > 1) js.append(") : ");
                u.pageVals.add(vals.get(i));
                u.page = units.size() > 1;
            }
            if (units.size() > 1) js.append("null");
            out.add(new String[] { var.startsWith("#title") ? "title" : var.startsWith("#head") ? "head" : "redirect", js.toString() });
        }
        return out;
    }

    private Val pageValue(RNode n, String var) {
        if (++work > 20000) throw tooMany(n.stmt);
        if (n.kind == 'C') {
            Val a = pageValue(n.a, var), b = pageValue(n.b, var);
            return a == b || (a.kind == V.UNSET && b.kind == V.UNSET) ? a : cond(var, n.stmt, n.bool, a, b, n.stmt.mode);
        }
        Val v = n.kind == 'L' ? n.stmt.env.get(var) : null;
        return v != null ? v : unset(var, n.stmt);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What the server sends

    private boolean copiesOnly;

    /** capsCode for all returns of a unit at once, to run after the component's body, where its locals are out of scope. */
    String sharedCapsCode(Unit u) {
        copiesOnly = true;
        try {
            return capsCode(u, u.leaves.get(0));
        } finally {
            copiesOnly = false;
        }
    }

    /** The copy of a context's value (or the like) that is readable after the body; null when it isn't declared before every return of the unit. */
    String copyOf(String name, Unit u) {
        Val v = u.leaves.get(0).stmt.env.get(name);
        for (RNode l : u.leaves) if (v == null || l.stmt.env.get(name) != v) return null;
        copiesOnly = true;
        try {
            return here(v, u.leaves.get(0).stmt.env);
        } finally {
            copiesOnly = false;
        }
    }

    /** Java statements, for a return, that put what the browser code of its unit reads in __lynState and __pMap. */
    String capsCode(Unit u, RNode leaf) {
        sendAll = !trimmed();
        Map<String, Val> env = leaf.stmt.env;
        sends.clear();
        seen.clear();
        gates.clear();
        gateOf.clear();
        parts.start();
        visits = 0;
        if (u.page) send("__pMap.put(\"__r\", " + u.id + ");\n", Bdd.TRUE);
        if (u.block) caps(u.root, env, Bdd.TRUE);
        for (Object[] n : u.needs) caps((String) n[0], (Boolean) n[2], envOf(n[1]), env, Bdd.TRUE);
        for (Val v : u.pageVals) capsIn(v, env, Bdd.TRUE);
        StringBuilder out = new StringBuilder(), before = new StringBuilder();
        Set<String> written = new HashSet<>();
        Runnable longOnes = () -> {
            for (Map.Entry<String, String> g : gates.entrySet()) if (written.add(g.getValue())) before.append("final boolean ").append(g.getValue()).append(" = ").append(g.getKey()).append(";\n");
        };
        parts.java(env, before, longOnes);
        String open = "true";
        for (Map.Entry<String, Integer> e : sends.entrySet()) {
            String cond = condition(server(e.getValue()));
            if (cond.equals("false")) continue;
            if (!cond.equals(open)) {
                if (!open.equals("true")) out.append("}\n");
                if (!cond.equals("true")) out.append("if (").append(cond).append(") {\n");
                open = cond;
            }
            out.append(e.getKey());
        }
        if (!open.equals("true")) out.append("}\n");
        longOnes.run();
        return before.append(out).toString();
    }

    // What browser code needs, it needs on some way through the component. A way is a formula (Bdd) over the conditions
    // that state decides and those the server decides (flags): the same condition on the same values is the same atom,
    // so after `if (n > 0 && !admin) return ...;` a later `if (n > 0)` is only for an admin. When every way to a value is
    // known, what state decides is left out, and what remains is the Java condition to send it.

    private final Bdd ways = new Bdd();
    private final Map<Flag, Integer> flagVars = new HashMap<>();
    private final Map<String, Integer> atoms = new HashMap<>();
    private final Map<Val, Integer> ids = new IdentityHashMap<>();
    /** Java statements that send something, and the ways on which it is needed. */
    private final Map<String, Integer> sends = new LinkedHashMap<>();
    private final Map<Val, Integer> seen = new IdentityHashMap<>();
    private int visits;

    void send(String code, int way) { sends.merge(code, way, this::either); }

    // Without room for a formula, more ways count, never fewer
    private int either(int a, int b) {
        int c = ways.or(a, b);
        return c == Bdd.FULL ? Bdd.TRUE : c;
    }

    int along(int way, int cond) {
        int c = ways.and(way, cond);
        return c == Bdd.FULL ? way : c;
    }

    int server(int way) {
        int c = ways.server(way);
        return c == Bdd.FULL ? Bdd.TRUE : c;
    }

    /** {when b is true, when b is false}; both are false for a value that nothing reads. */
    int[] when(Bool b) {
        if (b.when != null && b.whenAt == flagSeq) return b.when;
        int[] out = whenever(b);
        // (one that there is no room for is an atom of its own, or any answer)
        if (out[0] == Bdd.FULL || out[1] == Bdd.FULL) out = atom(null);
        b.when = out;
        b.whenAt = flagSeq;
        return out;
    }

    private int[] atom(String key) {
        Integer a = key == null ? null : atoms.get(key);
        if (a == null) {
            a = ways.variable(null);
            if (key != null) atoms.put(key, a);
        }
        return a == Bdd.FULL ? new int[] { Bdd.TRUE, Bdd.TRUE } : new int[] { a, ways.not(a) };
    }

    private int[] whenever(Bool b) {
        switch (b.op) {
            case 'S': {
                if (b.flag == null) return atom(null);
                int f = variable(b.flag);
                return new int[] { f, ways.not(f) };
            }
            case 'K': return new int[] { !b.never && b.value ? Bdd.TRUE : Bdd.FALSE, b.never || b.value ? Bdd.FALSE : Bdd.TRUE };
            case 'R': {
                if (b.row == null) return same(b);
                int f = variable(b.row);
                return new int[] { f, ways.not(f) };
            }
            case 'V':
                if (b.choice == null) return when(b.a);
                return choose(when(b.choice[0]), when(b.choice[1]), when(b.choice[2]));
            case '!': return swap(when(b.a));
            case '^': {
                int[] y = when(b.b);
                return choose(when(b.a), swap(y), y);
            }
            default: {
                int[] x = when(b.a), y = when(b.b);
                return b.op == '&' ? new int[] { ways.and(x[0], y[0]), ways.or(x[1], y[1]) } : new int[] { ways.or(x[0], y[0]), ways.and(x[1], y[1]) };
            }
        }
    }

    private static int[] swap(int[] x) { return new int[] { x[1], x[0] }; }

    private int[] choose(int[] c, int[] a, int[] b) {
        return new int[] { ways.or(ways.and(c[0], a[0]), ways.and(c[1], b[0])), ways.or(ways.and(c[0], a[1]), ways.and(c[1], b[1])) };
    }

    private static final Pattern CALLS = Pattern.compile("([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Set<String> PURE = Java8.setOf("equals", "equalsIgnoreCase", "isEmpty", "isBlank", "length", "size", "len", "count", "contains",
        "containsKey", "containsValue", "startsWith", "endsWith", "get", "charAt", "indexOf", "lastIndexOf", "matches", "compareTo", "compare", "str", "upper",
        "lower", "trim", "toInt", "abs", "min", "max", "intValue", "longValue", "doubleValue", "booleanValue", "toUpperCase", "toLowerCase", "substring", "isNull",
        "nonNull", "toString", "valueOf", "parseInt");

    /** The atom of code that reads state: the same one for the same code on the same values, also for its opposite. */
    private int[] same(Bool b) {
        String code = b.to > b.from ? bare(src.substring(b.from, b.to)) : "";
        boolean pure = !code.isEmpty() && code.indexOf("->") < 0 && code.indexOf('{') < 0 && code.indexOf("/*") < 0 && code.indexOf("//") < 0 && assignedIn(code).isEmpty();
        Matcher m = CALLS.matcher(code);
        while (pure && m.find()) pure = PURE.contains(m.group(1));
        if (!pure) return atom(null);
        boolean no = false;
        while (code.startsWith("!") && equality(code) < 0 && !BINARY.matcher(outside(code)).find()) {
            code = bare(code.substring(1));
            no = !no;
        }
        String out = outside(code);
        boolean simple = JavaToJs.splitTernary(code) == null && topLevel(code, "||") < 0 && topLevel(code, "&&") < 0
            && single(code, '|') < 0 && single(code, '^') < 0 && single(code, '&') < 0;
        int eq = simple ? equality(code) : -1;
        m = COMPARE.matcher(out);
        if (eq >= 0) {
            String x = values(code.substring(0, eq), b.env), y = values(code.substring(eq + 2), b.env);
            no ^= code.charAt(eq) == '!';
            code = x.compareTo(y) < 0 ? x + "==" + y : y + "==" + x;
        } else if (simple && m.find() && !m.find(m.end())) {
            m.find(0);
            String op = m.group(), x = values(code.substring(0, m.start()), b.env), y = values(code.substring(m.end()), b.env);
            code = op.charAt(0) == '<' ? y + op.replace('<', '>') + x : x + op + y;
        } else {
            code = values(code, b.env);
        }
        int[] a = atom(code);
        return no ? swap(a) : a;
    }

    private static final Pattern BINARY = Pattern.compile("[-+*/%<>=|&^?]|\\binstanceof\\b");
    private static final Pattern COMPARE = Pattern.compile("(?<![<>-])[<>]=?(?![<>=])");

    /** code with the value each name has here, without the spaces that mean nothing. */
    String values(String code, Map<String, Val> env) {
        code = bare(code);
        for (int i = 0; i < 8 && NAME.matcher(code).matches(); i++) {
            // (`int m = n;`: m is n)
            Val v = env.get(code);
            if (v == null || v.kind != V.LEAF || changes(v) || !NAME.matcher(bare(v.code)).matches() || !v.env.containsKey(bare(v.code))) break;
            code = bare(v.code);
            env = v.env;
        }
        final Map<String, Val> at = env;
        String named = names(code, false, (n, h) -> {
            Val v = at.get(n);
            return v == null ? n : "#" + ids.computeIfAbsent(v, k -> ids.size()) + "#";
        });
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < named.length(); i++) {
            char c = named.charAt(i);
            if (c == '"' || c == '\'') {
                int end = JavaToJs.skipQuoted(named, i);
                out.append(named, i, end);
                i = end - 1;
            } else if (!Character.isWhitespace(c)) {
                out.append(c);
            } else if (out.length() > 0 && i + 1 < named.length() && Character.isJavaIdentifierPart(out.charAt(out.length() - 1)) && Character.isJavaIdentifierPart(named.charAt(i + 1))) {
                out.append(' ');
            }
        }
        return out.toString();
    }

    /** A formula over flags in Java. A flag without a value (it isn't reached, or its code failed) is on neither side. */
    String condition(int f) {
        if (f <= Bdd.TRUE) return String.valueOf(f == Bdd.TRUE);
        String known = gateOf.get(f);
        if (known != null) return known;
        String name = ways.flag(f).name(), yes = "Boolean.TRUE.equals(" + name + ")", no = "Boolean.FALSE.equals(" + name + ")";
        String h = condition(ways.high(f)), l = condition(ways.low(f));
        String out;
        if (l.equals("false")) out = h.equals("true") ? yes : "(" + yes + " && " + h + ")";
        else if (h.equals("false")) out = l.equals("true") ? no : "(" + no + " && " + l + ")";
        else if (h.equals("true")) out = "(" + yes + " || " + l + ")";
        else if (l.equals("true")) out = "(" + no + " || " + h + ")";
        else out = "((" + yes + " || " + l + ") && (" + no + " || " + h + "))";
        if (out.length() > 160) {
            String gate = "__g" + (++gateSeq);
            String same = gates.putIfAbsent(out, gate);
            out = same != null ? same : gate;
        }
        gateOf.put(f, out);
        return out;
    }

    /** Long conditions on what to send, each computed once, and the variable it is in. */
    private final Map<String, String> gates = new LinkedHashMap<>();
    private final Map<Integer, String> gateOf = new HashMap<>();
    private int gateSeq = 0;

    /** The component's call()s, with their code as the browser runs it. */
    List<CallSpec> callSpecs() {
        List<CallSpec> out = new ArrayList<>();
        for (CallSpec cs : comp.callSpecs) {
            Val v = taken.get(cs.varName());
            if (v == null || v.env == null) { out.add(cs); continue; }
            Map<String, String> options = new LinkedHashMap<>();
            for (Map.Entry<String, String> o : cs.options().entrySet()) options.put(o.getKey(), js(o.getValue(), v.env, false));
            out.add(new CallSpec(cs.varName(), js(cs.targetCode(), v.env, cs.isCallback()), options, cs.isCallback()));
        }
        return out;
    }

    private boolean sendAll;           // one return and no if: the emitter sends all state
    private final Set<Integer> usedCalls = new TreeSet<>();
    private final Set<Integer> otherCalls = new HashSet<>();

    /** Calls that no return's browser code reads run wherever they are declared; true when there are any. */
    boolean useOtherCalls() {
        for (int i = 0; i < comp.callSpecs.size(); i++) {
            if (usedCalls.contains(i)) continue;
            String name = comp.callSpecs.get(i).varName();
            for (Unit u : units) {
                for (RNode l : u.leaves) if (l.stmt.env.containsKey(name)) { u.needs.add(new Object[] { name, l.stmt.env, false }); break; }
            }
            otherCalls.add(i);
        }
        return !otherCalls.isEmpty();
    }

    Set<Integer> guardedCalls() { return usedCalls; }

    @SuppressWarnings("unchecked")
    private static Map<String, Val> envOf(Object o) { return (Map<String, Val>) o; }

    private void caps(String code, Map<String, Val> env, Map<String, Val> here, int way) { caps(code, false, env, here, way); }

    private void caps(String code, boolean handler, Map<String, Val> env, Map<String, Val> here, int way) {
        parts.caps(code, handler, env, here, way);
    }

    private void caps(RNode n, Map<String, Val> here, int way) {
        if (n.kind == 'L') caps(code(n), n.stmt.env, here, way);
        if (n.kind != 'C' || way == Bdd.FALSE) return;
        if (++work > 100000) throw tooMany(body.get(0));
        int[] when = when(n.bool);
        caps(n.bool, here, way);
        caps(n.a, here, along(way, when[0]));
        caps(n.b, here, along(way, when[1]));
    }

    private void caps(Bool b, Map<String, Val> here, int way) {
        if (way == Bdd.FALSE) return;
        switch (b.op) {
            case 'S': send("__pMap.put(\"" + b.flag.name() + "\", " + b.flag.name() + ");\n", way); return;
            case 'K': return;
            case 'V':
                if (b.choice == null) {
                    caps(src.substring(b.from, b.to), b.env, here, way);
                    return;
                }
                caps(b.choice[0], here, way);
                caps(b.choice[1], here, along(way, when(b.choice[0])[0]));
                caps(b.choice[2], here, along(way, when(b.choice[0])[1]));
                return;
            case 'R': caps(src.substring(b.from, b.to), b.env, here, way); return;
            case '!': caps(b.a, here, way); return;
            default:
                // The second operand only matters (and is only sent) when the first lets it
                caps(b.a, here, way);
                caps(b.b, here, b.op == '^' ? way : along(way, when(b.a)[b.op == '&' ? 0 : 1]));
        }
    }

    /** caps of a value that stands in a tree: a literal is in the code itself. */
    private void capsIn(Val v, Map<String, Val> here, int way) {
        if (!v.literal()) caps(v, here, way);
    }

    void caps(Val v, Map<String, Val> here, int way) {
        if (v.kind == V.UNSET || way == Bdd.FALSE) return;
        // Every new way to a value goes through all it is made of again. When that gets out of hand, first what state
        // decides no longer counts, then nothing does: more is sent, and each value is seen once more at most
        if (++visits > 20000) way = visits > 40000 ? Bdd.TRUE : server(way);
        Integer before = seen.get(v);
        int all = before == null ? way : either(before, way);
        if (before != null && all == before) return;
        seen.put(v, all);
        if (all == Bdd.TRUE) way = all;
        if (v.derived()) {
            if (v.kind == V.LEAF && parts(v)) {
                caps(v.bool, here, way);
            } else if (v.kind == V.LEAF) {
                caps(v.code, v.env, here, way);
            } else {
                int[] when = when(v.bool);
                if (!v.behind) caps(v.bool, here, way);
                capsIn(v.a, here, along(way, when[0]));
                if (!v.behind) capsIn(v.b, here, along(way, when[1]));
            }
            return;
        }
        String q = LynJson.quote(v.key != null ? v.key : v.var);
        switch (v.kind) {
            case PROP:
                if (isNodeType(v.type) || v.var.equals("children")) throw serverMarkup(v);
                send("__pMap.put(" + q + ", " + here(v, here) + ");\n", way);
                return;
            case CONTEXT: here(v, here); return; // sent with every island: the page shares it
            case LIVE:
                if (sendAll) return;
                send("__lynLive.put(" + q + ", __lynLiveSpecs.get(" + q + "));\n", way);
                send("__lynState.put(" + q + ", " + here(v, here) + ");\n", way);
                return;
            case CALL: {
                int i = plan.callVars.get(v.var);
                usedCalls.add(i);
                String call = here(v, here);
                if (copiesOnly) call = "((LynCall) " + call + ")";
                if (!sendAll) send("__pMap.put(\"__k" + i + "\", true);\n", way);
                if (!sendAll) for (String slot : JavaEmitter.CALL_SLOT_NAMES) {
                    send("__lynState.put(" + LynJson.quote(v.var + "_" + slot) + ", " + call + "." + slot + ");\n", way);
                }
                // (it runs whenever what it reads changes)
                CallSpec cs = comp.callSpecs.get(i);
                int later = server(way);
                caps(cs.targetCode(), cs.isCallback(), v.env, here, later);
                for (String opt : cs.options().values()) caps(opt, v.env, here, later);
                return;
            }
            case LOST: throw lostError(v);
            default:
                if (isNodeType(v.type) || v.var.equals("children")) throw serverMarkup(v);
                if (sendAll && v.kind == V.STATE && !handlerAssigned(v)) return;
                send("__lynState.put(" + q + ", " + here(v, here) + ");\n", way);
        }
    }

    /** A local that only handlers assign, not one declared with state(...). */
    private boolean handlerAssigned(Val v) {
        for (StateVar sv : comp.stateVars) if (sv.name().equals(v.var)) return false;
        return true;
    }

    private CompileError serverMarkup(Val v) {
        return err(v.stmt == null ? firstRead(v) : v.stmt.from, "`" + v.var + "` is markup the server rendered, and browser code that renders again when the state changes "
            + "reads it, but the browser has no code to make it. Keep {" + v.var + "} outside the part that state changes, for example in an element "
            + "with hidden={...}");
    }

    private int firstRead(Val v) {
        for (Unit u : units) for (RNode l : u.leaves) if (reads(code(l), l.stmt.env, x -> x == v || x.derived())) return l.from;
        return 0;
    }

    /** The Java expression that has the value v at a return whose locals are here. */
    String here(Val v, Map<String, Val> here) {
        boolean there = here.get(v.var) == v;
        if (there && !copiesOnly) return v.var;
        if (isReactiveKind(v) && !there) {
            throw err(v.stmt.from, "`" + v.var + "` is declared after a return whose browser code needs it. Move `" + shown(src.substring(v.stmt.from, v.stmt.to))
                + "` before the first if");
        }
        if (v.mirror == null) {
            if (v.stmt != null && v.kind == V.SERVER && v.stmt.inCompound) throw lostError(v);
            v.mirror = "__m" + (++mirrorSeq);
            mirrors.add(v.mirror);
            (v.stmt == null ? atStart : v.stmt.after).add(v.mirror + " = " + v.var + ";");
        }
        return v.mirror;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Deciding the conditions on the server

    /** Java code to run before a statement so that the flags of its conditions have their values ("" for none). */
    String before(Stmt s) {
        if (s.bool == null || s.inCompound || s.mode == NO || !neededInside(s)) return "";
        boolean maybe = s.mode == MAYBE;
        if (!s.inner.isEmpty()) return all(s);
        if (!s.bool.state) {
            if (s.bool.flag == null) return "";
            return bound(s.bool) ? s.bool.flag.name() + " = Boolean.FALSE;\n" : set(s.bool, maybe, false);
        }
        if (s.kind != Kind.IF) return eval(s.bool, maybe);
        StringBuilder out = new StringBuilder();
        String label = "__a" + (++labelSeq);
        boolean exits = ahead(s, label, out);
        if (s.returns) {
            for (Stmt at = s; at != null && !exits; at = at.parent) {
                if (at.parent != null && at.parent.kind == Kind.COMPOUND) break;
                exits = aheadList(at.list, at.index + 1, label, out);
            }
        }
        return out.length() == 0 ? "" : label + ": {\n" + out + "}\n";
    }

    private String all(Stmt s) {
        StringBuilder out = new StringBuilder(eval(s.bool, true));
        for (Bool b : s.inner) out.append(eval(b, true));
        return out.toString();
    }

    private static boolean needed(Stmt s) {
        if (s.bool != null && s.bool.needed()) return true;
        for (Bool b : s.inner) if (b.needed()) return true;
        return false;
    }

    private boolean neededInside(Stmt s) {
        if (needed(s)) return true;
        if (anyNeeded(s.kids)) return true;
        if (s.bool.state && s.returns) {
            for (Stmt at = s; at != null; at = at.parent) if (anyNeeded(at.list.subList(at.index + 1, at.list.size()))) return true;
        }
        return false;
    }

    private boolean anyNeeded(List<Stmt> list) {
        for (Stmt k : list) if (needed(k) || (k.result != null && neededIn(k.result)) || anyNeeded(k.kids)) return true;
        return false;
    }

    private static boolean neededIn(RNode n) {
        return n.kind == 'C' && (n.bool.needed() || neededIn(n.a) || neededIn(n.b));
    }

    private String set(Bool b, boolean maybe, boolean guarded) {
        String code = src.substring(b.from, b.to);
        Map<String, String> copies = finalCopies(code, b.env, 5000 + ++copySeq);
        StringBuilder before = new StringBuilder();
        for (Map.Entry<String, String> c : copies.entrySet()) {
            String type = b.env.get(c.getKey()).type.replaceAll("\\bfinal\\s+", "").trim();
            before.append("final ").append(type.equals("var") ? "Object" : type).append(' ').append(c.getValue()).append(" = ").append(c.getKey()).append("; ");
        }
        String set = b.flag.name() + " = (" + (copies.isEmpty() ? code : rename(code, copies)) + ");";
        if (maybe) set = "if (" + b.flag.name() + " == null) " + set;
        if (!copies.isEmpty()) set = "{ " + before + set + " }";
        return guarded ? "try { " + set + " } catch (RuntimeException __e) { }\n" : set + "\n";
    }

    private String eval(Bool b, boolean maybe) {
        switch (b.op) {
            case 'S': return b.flag == null ? "" : set(b, maybe, b.guarded);
            case 'R':
            case 'K': return "";
            case 'V': return b.inPlace ? eval(b.a, true) : "";
            case '!': return eval(b.a, maybe);
            default: {
                String a = eval(b.a, maybe), c = eval(b.b, maybe);
                String can = b.eager ? "true" : b.a.can(b.op == '&');
                return c.isEmpty() || can.equals("true") ? a + c : a + "if (" + can + ") {\n" + c + "}\n";
            }
        }
    }

    /** The conditions in an if the state may or may not let run; true when every way through it returns. */
    private boolean ahead(Stmt s, String label, StringBuilder out) {
        out.append(eval(s.bool, true));
        StringBuilder a = new StringBuilder(), b = new StringBuilder();
        String la = label, lb = label;
        if (s.bool.state) {
            la = "__a" + (++labelSeq);
            lb = "__a" + (++labelSeq);
        }
        boolean ea = aheadList(s.then, 0, la, a);
        boolean eb = s.els != null && aheadList(s.els, 0, lb, b);
        boolean useful = anyNeeded(s.kids) || (!s.bool.state && s.returns);
        if (useful) {
            side(s.bool.can(true), s.bool.state ? la : null, a, out);
            if (s.bool.op == 'S' && s.bool.flag != null && a.length() > 0 && b.length() > 0) out.append("else ");
            side(s.bool.can(false), s.bool.state ? lb : null, b, out);
        }
        return ea && eb;
    }

    private static void side(String cond, String label, StringBuilder code, StringBuilder out) {
        if (code.length() == 0) return;
        if (!cond.equals("true")) out.append("if (").append(cond).append(") ");
        out.append("{\n");
        if (label != null) out.append(label).append(": {\n");
        out.append(code);
        if (label != null) out.append("}\n");
        out.append("}\n");
    }

    private boolean aheadList(List<Stmt> list, int from, String label, StringBuilder out) {
        for (int i = from; i < list.size(); i++) {
            Stmt s = list.get(i);
            if (s.env == null) return true;
            switch (s.kind) {
                case RETURN:
                case THROW:
                    if (s.result != null) aheadResult(s.result, out);
                    out.append("break ").append(label).append(";\n");
                    return true;
                case BLOCK:
                    if (aheadList(s.kids, 0, label, out)) return true;
                    break;
                case IF:
                    if (ahead(s, label, out)) return true;
                    break;
                default:
                    if (s.bool != null) out.append(all(s));
                    break;
            }
        }
        return false;
    }

    private void aheadResult(RNode n, StringBuilder out) {
        if (n.kind != 'C') return;
        out.append(eval(n.bool, true));
        StringBuilder a = new StringBuilder(), b = new StringBuilder();
        aheadResult(n.a, a);
        aheadResult(n.b, b);
        side(n.bool.can(true), null, a, out);
        side(n.bool.can(false), null, b, out);
    }

    /** Code to run before a return so that the flags of its ?: have their values. */
    String beforeReturn(Stmt s) {
        if (s.mode == NO || s.inCompound) return "";
        StringBuilder out = new StringBuilder();
        aheadResult(s.result, out);
        return out.toString();
    }

    /** A condition as the server runs it: with the results its flags have already. */
    String condition(Bool b) {
        String code = "(" + src.substring(b.from, b.to) + ")";
        if (!b.needed() || bound(b)) return code;
        switch (b.op) {
            case 'S': {
                String f = b.flag.name();
                return b.mode == NO || b.guarded ? "(" + f + " != null ? " + f + " : " + code + ")" : f;
            }
            case 'V':
            case 'R': return code;
            case '!': return "!(" + condition(b.a) + ")";
            default: return "(" + condition(b.a) + " " + b.op + (b.eager ? " " : b.op + " ") + condition(b.b) + ")";
        }
    }

    /** The flag to set at the start of an if's then branch (a condition that declares a variable stays in its place). */
    String atThen(Stmt s) {
        return s.kind == Kind.IF && s.bool != null && !s.bool.state && s.bool.flag != null && !s.inCompound && bound(s.bool)
            ? s.bool.flag.name() + " = Boolean.TRUE;" : null;
    }

    /**
     * Final copies of the locals that server code reads inside a lambda although they are assigned more than once
     * (javac takes only effectively final ones there): name -> copy.
     */
    Map<String, String> finalCopies(String code, Map<String, Val> env, int id) {
        Map<String, String> out = new LinkedHashMap<>();
        eachFragment(code, false, (f, h) -> {
            if (h || f.indexOf("->") < 0) return false;
            names(f, false, (n, inHandler) -> {
                Val v = env.get(n);
                if (!inHandler && v != null && v.kind != V.UNSET && assigns(n) > (v.kind == V.PROP || props.containsKey(n) ? 0 : 1)) {
                    out.put(n, n + "__f" + id);
                }
                return n;
            });
            return false;
        });
        return out;
    }
}
