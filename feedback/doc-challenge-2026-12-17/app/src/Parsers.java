package app;
import java.util.*;

/** Hand-written parsers: CSV (RFC 4180), arithmetic expressions, a tiny markdown subset. */
public class Parsers {

    public static List<List<String>> csv(String s) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean inQ = false, fieldStarted = false;
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (inQ) {
                if (c == '"') {
                    if (i + 1 < n && s.charAt(i + 1) == '"') { f.append('"'); i += 2; continue; }
                    inQ = false; i++; continue;
                }
                f.append(c); i++; continue;
            }
            if (c == '"') {
                if (f.length() > 0) throw new IllegalArgumentException("quote inside unquoted field at offset " + i);
                inQ = true; fieldStarted = true; i++; continue;
            }
            if (c == ',') { row.add(f.toString()); f.setLength(0); fieldStarted = false; i++; continue; }
            if (c == '\r' || c == '\n') {
                row.add(f.toString()); f.setLength(0); fieldStarted = false;
                rows.add(row); row = new ArrayList<>();
                if (c == '\r' && i + 1 < n && s.charAt(i + 1) == '\n') i++;
                i++; continue;
            }
            f.append(c); fieldStarted = true; i++;
        }
        if (inQ) throw new IllegalArgumentException("unterminated quoted field");
        if (fieldStarted || f.length() > 0 || !row.isEmpty()) { row.add(f.toString()); rows.add(row); }
        return rows;
    }

    // ---- expressions: expr := term (('+'|'-') term)* ; term := unary (('*'|'/'|'%') unary)* ;
    //      unary := '-' unary | pow ; pow := atom ('^' unary)? ; atom := number | '(' expr ')' | ident '(' args ')'
    private static final class P {
        final String s; int i = 0; int depth = 0;
        P(String s) { this.s = s; }
        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
        boolean eat(char c) { ws(); if (i < s.length() && s.charAt(i) == c) { i++; return true; } return false; }
        IllegalArgumentException err(String m) { return new IllegalArgumentException(m + " at " + i); }
        double expr() {
            if (++depth > 200) throw err("too deeply nested");
            double v = term();
            while (true) { if (eat('+')) v += term(); else if (eat('-')) v -= term(); else break; }
            depth--; return v;
        }
        double term() {
            double v = unary();
            while (true) {
                if (eat('*')) v *= unary();
                else if (eat('/')) { double d = unary(); if (d == 0) throw err("division by zero"); v /= d; }
                else if (eat('%')) v %= unary();
                else break;
            }
            return v;
        }
        double unary() { if (eat('-')) return -unary(); if (eat('+')) return unary(); return pow(); }
        double pow() { double b = atom(); if (eat('^')) return Math.pow(b, unary()); return b; }
        double atom() {
            ws();
            if (eat('(')) { double v = expr(); if (!eat(')')) throw err("expected )"); return v; }
            int st = i;
            if (i < s.length() && Character.isLetter(s.charAt(i))) {
                while (i < s.length() && Character.isLetter(s.charAt(i))) i++;
                String id = s.substring(st, i);
                if (!eat('(')) throw err("expected ( after " + id);
                List<Double> a = new ArrayList<>();
                if (!eat(')')) { do { a.add(expr()); } while (eat(',')); if (!eat(')')) throw err("expected )"); }
                switch (id) {
                    case "max": { double m = Double.NEGATIVE_INFINITY; for (double x : a) m = Math.max(m, x); return m; }
                    case "min": { double m = Double.POSITIVE_INFINITY; for (double x : a) m = Math.min(m, x); return m; }
                    case "abs": return Math.abs(a.get(0));
                    case "sqrt": return Math.sqrt(a.get(0));
                    default: throw err("unknown function " + id);
                }
            }
            while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
            if (st == i) throw err(i >= s.length() ? "unexpected end" : "unexpected '" + s.charAt(i) + "'");
            try { return Double.parseDouble(s.substring(st, i)); } catch (NumberFormatException e) { throw err("bad number"); }
        }
    }

    public static double expr(String s) {
        P p = new P(s == null ? "" : s);
        double v = p.expr();
        p.ws();
        if (p.i != p.s.length()) throw p.err("trailing input");
        return v;
    }

    /** Markdown subset: '# ' headings (1-3), '- ' list items, paragraphs; **bold**, *em*, `code` spans. */
    public static List<Map<String, Object>> markdown(String src) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (String line : src.split("\n", -1)) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            Map<String, Object> b = new LinkedHashMap<>();
            int h = 0; while (h < t.length() && h < 3 && t.charAt(h) == '#') h++;
            if (h > 0 && t.length() > h && t.charAt(h) == ' ') { b.put("type", "h" + h); t = t.substring(h + 1); }
            else if (t.startsWith("- ")) { b.put("type", "li"); t = t.substring(2); }
            else b.put("type", "p");
            b.put("spans", spans(t));
            blocks.add(b);
        }
        return blocks;
    }

    static List<Map<String, Object>> spans(String t) {
        List<Map<String, Object>> out = new ArrayList<>();
        int i = 0; StringBuilder plain = new StringBuilder();
        while (i < t.length()) {
            String mark = t.startsWith("**", i) ? "**" : t.charAt(i) == '*' ? "*" : t.charAt(i) == '`' ? "`" : null;
            int end = mark == null ? -1 : t.indexOf(mark, i + mark.length());
            if (mark != null && end > i + mark.length()) {
                if (plain.length() > 0) { out.add(span("text", plain.toString())); plain.setLength(0); }
                out.add(span(mark.equals("**") ? "b" : mark.equals("*") ? "em" : "code", t.substring(i + mark.length(), end)));
                i = end + mark.length();
            } else { plain.append(t.charAt(i)); i++; }
        }
        if (plain.length() > 0) out.add(span("text", plain.toString()));
        return out;
    }

    static Map<String, Object> span(String k, String v) { Map<String, Object> m = new LinkedHashMap<>(); m.put("kind", k); m.put("text", v); return m; }

    /** Depth of nested lists/maps. */
    public static int depth(Object o) {
        int d = 0;
        while (true) {
            if (o instanceof Map && !((Map<?, ?>) o).isEmpty()) { o = ((Map<?, ?>) o).values().iterator().next(); d++; }
            else if (o instanceof List && !((List<?>) o).isEmpty()) { o = ((List<?>) o).get(0); d++; }
            else return d;
        }
    }

    public static String describe(Object o) {
        return o == null ? "null" : o.getClass().getSimpleName() + ":" + String.valueOf(o);
    }
}
