package dev.lyn.studio;

import java.util.*;

/**
 * Which columns the placeholders of a statement belong to: those a value is stored in or compared with. The profiler
 * hides the values of sensitive ones. This reads the statement's words, not its grammar: where it can't tell, it says so
 * ({@link #UNKNOWN}), and the value is treated as one that could be a secret. (lyn-php and lyn-go read them the same way,
 * with the same tests.)
 */
final class SqlPlaceholders {
    /** Stands for a column whose name the statement doesn't tell, as in INSERT INTO users VALUES (?, ?). */
    static final String UNKNOWN = "?";

    /** Longer statements aren't read (a request must not wait for its profile), nor are those with more brackets in one another. */
    private static final int LONGEST = 200_000, DEEPEST = 500;
    /** The longest [name] that is taken for one. */
    private static final int LONGEST_NAME = 512;

    /**
     * The columns of each of {@code count} values. A statement that has another number of placeholders than values was
     * misread, or is wrong: nothing is said about any then.
     */
    static List<List<String>> columns(String sql, int count) {
        if (sql.length() <= LONGEST) {
            // Whether \' ends a text depends on the server (it doesn't in MySQL)
            for (boolean backslash : new boolean[] { false, true }) {
                List<List<String>> found = read(sql, backslash);
                if (found != null && found.size() == count) return found;
            }
        }
        return Collections.nCopies(count, Collections.singletonList(UNKNOWN));
    }

    /** The columns of each placeholder; null when the brackets are too deep. */
    static List<List<String>> read(String sql, boolean backslash) { return new SqlPlaceholders(sql, backslash).read(); }

    private enum Kind { TEXT, QUOTED, WORD, PLACEHOLDER, COMPARE, REST }

    private static final class Token {
        final Kind kind;
        /** Of a name in quotes: without them. */
        final String text;
        Token(Kind kind, String text) { this.kind = kind; this.text = text; }
    }

    private static boolean startsWord(char c) { return c == '_' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= 0x80; }

    private static boolean inWord(char c) { return startsWord(c) || c >= '0' && c <= '9' || c == '$' || c == '#'; }

    private static final String[] COMPARISONS = { "<=>", "<>", "!=", "<=", ">=", ":=", "=", "<", ">" };

    /** Splits a statement. {@code backslash} says that \ takes the next character of a text along. */
    private static List<Token> tokens(String sql, boolean backslash) {
        List<Token> out = new ArrayList<>();
        int n = sql.length();
        for (int at = 0, end; at < n; at = end) {
            char c = sql.charAt(at);
            end = at + 1;
            if (c == ' ' || c >= '\t' && c <= '\r') continue;
            if (sql.startsWith("--", at)) {
                end = sql.indexOf('\n', at);
                if (end < 0) end = n;
            } else if (sql.startsWith("/*", at)) {
                int close = sql.indexOf("*/", at + 2);
                end = close < 0 ? n : close + 2;
            } else if (c == '\'' || c == '"' || c == '`') {
                int close = closing(sql, at, c, backslash && c == '\'');
                if (close < 0) {
                    out.add(new Token(Kind.REST, String.valueOf(c)));
                } else {
                    end = close + 1;
                    out.add(c == '\'' ? new Token(Kind.TEXT, "") : new Token(Kind.QUOTED, sql.substring(at + 1, close).replace("" + c + c, "" + c)));
                }
            } else if (c == '[' && nameEnd(sql, at) > 0) {
                end = nameEnd(sql, at) + 1;
                out.add(new Token(Kind.QUOTED, sql.substring(at + 1, end - 1)));
            } else if (c == '$' && dollarEnd(sql, at) > 0) {
                end = dollarEnd(sql, at);
                out.add(new Token(Kind.TEXT, ""));
            } else if (startsWord(c)) {
                while (end < n && inWord(sql.charAt(end))) end++;
                out.add(new Token(Kind.WORD, sql.substring(at, end)));
            } else if (sql.startsWith("??", at)) { // an operator of PostgreSQL, as JDBC wants it written
                end++;
                out.add(new Token(Kind.REST, "??"));
            } else if (c == '?') {
                out.add(new Token(Kind.PLACEHOLDER, "?"));
            } else if (c >= '0' && c <= '9') {
                while (end < n && (inWord(sql.charAt(end)) || sql.charAt(end) == '.')) end++;
                out.add(new Token(Kind.REST, sql.substring(at, end)));
            } else {
                String sign = null;
                for (String s : COMPARISONS) if (sign == null && sql.startsWith(s, at)) sign = s;
                if (sign != null) end = at + sign.length();
                out.add(sign != null ? new Token(Kind.COMPARE, sign) : new Token(Kind.REST, String.valueOf(c)));
            }
        }
        return out;
    }

    /** Where the quote at {@code at} is closed, or -1. */
    private static int closing(String sql, int at, char quote, boolean backslash) {
        for (int i = at + 1; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (backslash && c == '\\') i++;
            else if (c == quote && i + 1 < sql.length() && sql.charAt(i + 1) == quote) i++;
            else if (c == quote) return i;
        }
        return -1;
    }

    /** Where a name of SQL Server's, [name], ends; -1 for an index or a list. */
    private static int nameEnd(String sql, int at) {
        for (int i = at + 1; i < sql.length() && i <= at + LONGEST_NAME + 1; i++) {
            char c = sql.charAt(i);
            if (c == ']') return i > at + 1 ? i : -1;
            if ("?:',".indexOf(c) >= 0) return -1;
        }
        return -1;
    }

    /** Where PostgreSQL's $$ text $$ or $tag$ text $tag$ ends, or -1. */
    private static int dollarEnd(String sql, int at) {
        int tag = at + 1;
        while (tag < sql.length() && sql.charAt(tag) != '$' && inWord(sql.charAt(tag))) tag++;
        if (tag >= sql.length() || sql.charAt(tag) != '$') return -1;
        int close = sql.indexOf(sql.substring(at, tag + 1), tag + 1);
        return close < 0 ? -1 : close + tag + 1 - at;
    }

    private static Set<String> words(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); }

    /** ENDS end an expression, COMPARES do as = does, FILLERS are no columns either. */
    private static final Set<String> ENDS = words("AND OR WHERE SET ON HAVING SELECT FROM LIMIT OFFSET FETCH BY RETURNING UNION UPDATE USING VALUES WHEN THEN ELSE JOIN"),
        COMPARES = words("LIKE ILIKE IN BETWEEN IS REGEXP RLIKE GLOB MATCH SIMILAR"),
        FILLERS = words("NOT NULL ALL ANY SOME DISTINCT AS TO BINARY TRUE FALSE DEFAULT ESCAPE COLLATE"),
        BEFORE_TABLE = words("OR REPLACE IGNORE ROLLBACK ABORT FAIL LOW_PRIORITY HIGH_PRIORITY DELAYED INTO");

    /** Between the names when an expression is about several, and how many it may be about. */
    private static final String ALSO = "\0";
    private static final int MOST_NAMES = 32;

    /** An open bracket. */
    private static final class Bracket {
        /** What opened it: "(", "[" or "CASE". */
        final String is;
        /** The column the whole bracket belongs to, the one its current expression does, and the last name in it. */
        String outer, column, last;
        /** The last name of each expression before this one: (secret, a) = (?, ?) and COALESCE(secret, '') = ? are about all of them. */
        final Set<String> before = new LinkedHashSet<>();
        /** Placeholders of this expression that nothing is known of yet (? = token). */
        List<Integer> waiting = new ArrayList<>();
        boolean between, query;
        /** In a row of values: the columns they go to (null: this is no row), and which of them it is at. */
        List<String> row;
        int item;

        Bracket(String is, String outer) { this.is = is; this.outer = outer; }
    }

    private final List<Token> tokens;
    private final List<List<String>> found = new ArrayList<>();
    private final List<Bracket> open = new ArrayList<>();
    /** The columns of the INSERT whose SELECT comes, and how many brackets are open there. */
    private List<String> into;
    private int intoDepth;

    private SqlPlaceholders(String sql, boolean backslash) { tokens = tokens(sql, backslash); }

    private List<List<String>> read() {
        open.add(new Bracket("(", null));
        for (int i = 0; i < tokens.size() && !tooDeep(); i++) i = token(i);
        return tooDeep() ? null : found;
    }

    private boolean tooDeep() { return open.size() > DEEPEST + 1; }

    private Bracket top() { return open.get(open.size() - 1); }

    /** Token {@code i} as a word or a sign that isn't in quotes, in capitals; "" for any other. */
    private String at(int i) {
        if (i >= tokens.size()) return "";
        Token t = tokens.get(i);
        return t.kind == Kind.TEXT || t.kind == Kind.QUOTED || t.kind == Kind.PLACEHOLDER ? "" : t.text.toUpperCase(Locale.ROOT);
    }

    private static String first(String a, String b) { return a != null ? a : b; }

    private static String column(List<String> list, int i) { return i < list.size() && list.get(i) != null ? list.get(i) : UNKNOWN; }

    /** Reads token {@code i} and returns the last one that was read with it. */
    private int token(int i) {
        Bracket top = top();
        Token t = tokens.get(i);
        switch (t.kind) {
            case PLACEHOLDER: placeholder(); return i;
            case COMPARE: top.column = first(top.last, top.column); return i;
            case QUOTED: name(i); return i;
            case WORD: return word(i);
            case TEXT: return i;
            default:
        }
        switch (t.text) {
            case "(": case "[": open.add(new Bracket(t.text, first(top.column, top.outer))); break;
            case "]": if (top.is.equals("[")) pop(); break;
            case ")": pop(); break;
            case ",":
                if (top.last != null && top.before.size() < MOST_NAMES) top.before.addAll(Arrays.asList(top.last.split(ALSO)));
                endOfExpression();
                if (top.row != null) top.outer = column(top.row, ++top.item);
                break;
            case ";":
                endOfExpression();
                into = null;
                break;
            default:
        }
        return i;
    }

    private int word(int i) {
        Bracket top = top();
        String w = at(i);
        if (w.equals("INSERT") || w.equals("REPLACE")) return insert(i);
        if (w.equals("VALUES") && (at(i + 1).equals("(") || at(i + 1).equals("ROW"))) return values(i);
        if (w.equals("SELECT") && into != null && intoDepth == open.size()) return selected(i);
        if (w.equals("CASE")) open.add(new Bracket("CASE", first(top.column, top.outer)));
        else if (w.equals("END") && top.is.equals("CASE")) pop();
        else if (COMPARES.contains(w)) {
            top.column = first(top.last, top.column);
            top.between = w.equals("BETWEEN");
        } else if (w.equals("AND") && top.between) top.between = false; // BETWEEN ? AND ?
        else if (ENDS.contains(w)) {
            endOfExpression();
            top.query |= w.equals("SELECT");
        } else if (!FILLERS.contains(w)) name(i);
        return i;
    }

    private void name(int i) {
        if (at(i + 1).equals("(")) return; // a function's
        Bracket top = top();
        top.last = tokens.get(i).text;
        for (int at : top.waiting) found.get(at).add(top.last);
    }

    private void placeholder() {
        Set<String> columns = new LinkedHashSet<>();
        for (Bracket b : open) {
            if (b.outer != null) columns.addAll(Arrays.asList(b.outer.split(ALSO)));
            if (b.column != null) columns.addAll(Arrays.asList(b.column.split(ALSO)));
        }
        if (columns.isEmpty()) top().waiting.add(found.size());
        found.add(new ArrayList<>(columns));
    }

    private void pop() {
        if (open.size() == 1) return;
        Bracket closed = open.remove(open.size() - 1), top = top();
        if (closed.before.isEmpty() || closed.query) {
            top.last = first(closed.last, top.last); // LOWER(token) = ?
        } else {
            if (closed.last != null) closed.before.addAll(Arrays.asList(closed.last.split(ALSO)));
            top.last = closed.before.size() > MOST_NAMES ? UNKNOWN : String.join(ALSO, closed.before);
        }
        if (!closed.query) top.waiting.addAll(closed.waiting);
    }

    private void endOfExpression() {
        Bracket top = top();
        top.column = top.last = null;
        top.waiting = new ArrayList<>();
        top.between = false;
    }

    private void closeTo(int depth) { open.subList(depth, open.size()).clear(); }

    private void openRow(List<String> columns) {
        Bracket row = new Bracket("(", column(columns, 0));
        row.row = columns;
        open.add(row);
    }

    /** INSERT [OR ...|IGNORE] INTO table [AS alias] [(columns)], then VALUES (...), (...), or SELECT ..., or SET column = ... */
    private int insert(int at) {
        int i = at + 1;
        List<String> columns = new ArrayList<>();
        if (at(i).equals("(")) {
            // Either MERGE's INSERT (columns) VALUES (...), or the function INSERT(...) or REPLACE(...)
            i = names(i, columns);
            return at(i).equals("VALUES") ? rows(i + 1, columns, null) : at;
        }
        while (BEFORE_TABLE.contains(at(i))) i++;
        for (i++; at(i).equals("."); ) i += 2; // schema.table
        if (at(i).equals("AS")) i += 2;
        if (at(i).equals("(") && !at(i + 1).equals("SELECT") && !at(i + 1).equals("WITH")) i = names(i, columns);
        endOfExpression();
        // What may come first: OUTPUT (SQL Server), OVERRIDING ... VALUE (PostgreSQL)
        while (i < tokens.size() && !STARTS.contains(at(i)) && !at(i + 1).equals("(")) i++;
        if (at(i).equals("VALUES") || at(i).equals("VALUE")) return rows(i + 1, columns, null); // (MySQL has both)
        into = columns;
        intoDepth = open.size() + (at(i).equals("(") ? 1 : 0);
        return i - 1;
    }

    private static final Set<String> STARTS = words("VALUES SELECT SET WITH ("), AFTER_SELECTED = words("FROM WHERE UNION ON )");

    /** The values of INSERT INTO table (columns) SELECT ..., ... */
    private int selected(int i) {
        int depth = open.size();
        openRow(into);
        for (i++; i < tokens.size() && !tooDeep(); i++) {
            if (open.size() == depth + 1 && AFTER_SELECTED.contains(at(i))) break;
            i = token(i);
        }
        if (tooDeep()) return i;
        closeTo(depth);
        endOfExpression();
        return i - 1;
    }

    /** Rows of values from token {@code i} on. Returns the last token; {@code items} gets which value of its row each placeholder is in. */
    private int rows(int i, List<String> columns, List<int[]> items) {
        int depth = open.size();
        while (true) {
            if (at(i).equals("ROW")) i++;
            if (!at(i).equals("(")) return i - 1;
            openRow(columns);
            for (i++; i < tokens.size() && !tooDeep() && !(at(i).equals(")") && open.size() == depth + 1); i++) {
                int before = found.size();
                i = token(i);
                for (; items != null && before < found.size(); before++) items.add(new int[] { before, open.get(depth).item });
            }
            if (tooDeep()) return i;
            closeTo(depth);
            endOfExpression();
            if (!at(i + 1).equals(",")) return i;
            i += 2;
        }
    }

    /** VALUES that aren't an INSERT's: (VALUES (?, ?)) AS source (id, token), and MySQL's VALUES(column). */
    private int values(int i) {
        if (at(i + 3).equals(")") && tokens.get(i + 2).kind != Kind.PLACEHOLDER) return i;
        List<int[]> items = new ArrayList<>();
        int end = rows(i + 1, Collections.<String>emptyList(), items), at = end + 1;
        if (tooDeep() || !at(at).equals(")")) return end;
        at += at(at + 1).equals("AS") ? 3 : 2;
        if (at(at).equals("(")) {
            List<String> columns = new ArrayList<>();
            names(at, columns);
            for (int[] item : items) {
                List<String> of = found.get(item[0]);
                of.remove(UNKNOWN);
                of.add(column(columns, item[1]));
            }
        }
        return end;
    }

    /** Adds the names in the bracket at token {@code i}, null for one it can't read, and returns what comes after it. */
    private int names(int i, List<String> names) {
        names.add(null);
        for (i++; i < tokens.size() && !at(i).equals(")"); i++) {
            Kind kind = tokens.get(i).kind;
            if (at(i).equals(",")) names.add(null);
            else if (kind == Kind.WORD || kind == Kind.QUOTED) names.set(names.size() - 1, tokens.get(i).text);
        }
        return i + 1;
    }
}
