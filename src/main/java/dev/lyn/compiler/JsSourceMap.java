package dev.lyn.compiler;

import dev.lyn.json.LynJson;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Browser breakpoints: the code of a component as the dev server sends it to the local developer, with an inline source
 * map. Every statement of an event handler stands on a line of its own, so a breakpoint on its .lynj line stops there
 * and not in code that runs while the page loads.
 *
 * <p>The statements are marked before the handler is translated ({@link #mark}), and {@link #finish} turns the marks
 * into the map. Both use characters of the private use area, which translation leaves alone.
 */
final class JsSourceMap {
    private static final char OPEN = '\uE000', CLOSE = '\uE001';
    private static final String VLQ = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    private JsSourceMap() {}

    /** Whether a source can be marked: it has no such characters itself. */
    static boolean usable(String source) { return source != null && source.indexOf(OPEN) < 0 && source.indexOf(CLOSE) < 0; }

    /** The statements of a block (without its braces), each with a mark of its line before it. The block starts on line. */
    static String mark(String code, int line) {
        StringBuilder out = new StringBuilder();
        int len = code.length(), pos = 0;
        while (true) {
            int p = Analyzer.skipWsAndComments(code, pos);
            out.append(code, pos, p);
            if (p >= len) return out.toString();
            int end = JavaToJs.stmtEnd(code, p);
            if (end <= p) end = len;
            int at = line + newlines(code, p);
            if (code.charAt(p) != ';' && code.charAt(p) != '{') out.append(OPEN).append(at).append(';');
            out.append(inside(code.substring(p, end), at));
            pos = end;
        }
    }

    static boolean isMark(String statement) { return !statement.isEmpty() && statement.charAt(0) == OPEN; }
    /** What a mark is in the translated code. */
    static String translated(String mark) { return "\n" + mark.substring(0, mark.indexOf(';')) + CLOSE; }
    static String lineMark(int line) { return "\n" + OPEN + line + CLOSE; }

    /** Marks the blocks inside a statement: those of if, loops, try and lambdas, and the cases of a switch. */
    private static String inside(String st, int line) {
        StringBuilder out = new StringBuilder();
        Deque<String> heads = new ArrayDeque<>(); // the word before each open (
        String word = "", last = "{"; // the last word, and the last token (a word, "->" or one character)
        int len = st.length();
        for (int i = 0; i < len; i++) {
            char c = st.charAt(i);
            if (c == '"' || c == '\'') {
                int e = JavaToJs.skipQuoted(st, i);
                out.append(st, i, e);
                i = e - 1;
                last = "\"";
                continue;
            }
            int skip = Character.isWhitespace(c) || c == '/' ? Analyzer.skipWsAndComments(st, i) : i;
            if (skip > i) {
                out.append(st, i, skip);
                i = skip - 1;
                continue;
            }
            if (Character.isJavaIdentifierStart(c)) {
                int s = i;
                while (i < len && Character.isJavaIdentifierPart(st.charAt(i))) i++;
                last = word = st.substring(s, i);
                out.append(word);
                i--;
                continue;
            }
            if (c == '(') {
                heads.push(last);
            } else if (c == ')') {
                word = heads.isEmpty() ? "" : heads.pop();
            } else if (c == '{') {
                boolean sw = last.equals(")") && word.equals("switch");
                boolean block = last.equals(")") || last.equals("->") || last.equals("else") || last.equals("do") || last.equals("try") || last.equals("finally") || i == 0;
                int close = block ? Analyzer.findMatchingBrace(st, i) : -1;
                if (close > 0) {
                    String body = st.substring(i + 1, close);
                    int at = line + newlines(st, i);
                    out.append('{').append(sw ? cases(body, at) : mark(body, at)).append('}');
                    i = close;
                    last = "}";
                    continue;
                }
            }
            last = c == '>' && last.equals("-") ? "->" : String.valueOf(c);
            out.append(c);
        }
        return out.toString();
    }

    private static String cases(String code, int line) {
        StringBuilder out = new StringBuilder();
        int len = code.length(), pos = 0;
        while (true) {
            int p = Analyzer.skipWsAndComments(code, pos);
            out.append(code, pos, p);
            if (p >= len) return out.toString();
            int end;
            if (code.startsWith("case", p) || code.startsWith("default", p)) {
                int[] arrow = new int[1];
                int colon = JavaToJs.caseLabelEnd(code, p, arrow);
                if (colon < 0) return out.append(code.substring(p)).toString();
                pos = colon + (arrow[0] == 1 ? 2 : 1);
                out.append(code, p, pos);
                if (arrow[0] == 0) continue;
                p = pos;
                end = JavaToJs.stmtEnd(code, p);
                out.append(inside(code.substring(p, end), line + newlines(code, p)));
            } else {
                end = JavaToJs.stmtEnd(code, p);
                if (end <= p) end = len;
                int at = line + newlines(code, p);
                if (code.charAt(p) != ';' && code.charAt(p) != '{') out.append(OPEN).append(at).append(';');
                out.append(inside(code.substring(p, end), at));
            }
            pos = end;
        }
    }

    static int newlines(String s, int to) {
        int n = 0;
        for (int i = 0; i < to; i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    /** The code without its marks. */
    static String strip(String js) { return js.replaceAll(OPEN + "\\d+" + CLOSE, ""); }

    /**
     * The code to run while debugging, or null when it has no marks or isn't the code of the page otherwise.
     *
     * @param plain the component's code as it runs in production
     * @param file the absolute path of the .lynj file, source its text, handlers the {from, to} offsets of the handlers
     *     in the code: the map has only their text, so nothing that runs on the server gets to the browser with it
     */
    static String finish(String marked, String plain, String component, String file, String source, Collection<int[]> handlers) {
        if (marked.indexOf(OPEN) < 0 || !squeezed(strip(marked)).equals(squeezed(plain))) return null;
        StringBuilder js = new StringBuilder(), mappings = new StringBuilder();
        int before = 0;
        for (String line : marked.split("\n", -1)) {
            if (js.length() > 0) {
                js.append('\n');
                mappings.append(';');
            }
            if (line.indexOf(OPEN) == 0) {
                int src = Integer.parseInt(line.substring(1, line.indexOf(CLOSE))) - 1;
                mappings.append("AA").append(vlq(src - before)).append('A');
                before = src;
            }
            js.append(strip(line));
        }
        java.nio.file.Path path = java.nio.file.Paths.get(file);
        StringBuilder name = new StringBuilder();
        for (char c : (path.getFileName() + "." + component).toCharArray()) name.append(Character.isLetterOrDigit(c) || "._-[]".indexOf(c) >= 0 ? c : '_');
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("version", 3);
        map.put("sources", Collections.singletonList(path.toUri().toString()));
        map.put("sourcesContent", Collections.singletonList(only(source, handlers)));
        map.put("names", Collections.emptyList());
        map.put("mappings", mappings.toString());
        return js + "//# sourceURL=lyn:///" + name + ".js\n//# sourceMappingURL=data:application/json;charset=utf-8;base64,"
            + Base64.getEncoder().encodeToString(LynJson.stringify(map).getBytes(StandardCharsets.UTF_8)) + "\n";
    }

    private static String squeezed(String js) { return js.replaceAll("\\s+", ""); }

    /** The source with spaces for all but the code of the handlers (without its comments): lines and columns stay. */
    private static String only(String source, Collection<int[]> handlers) {
        StringBuilder out = new StringBuilder(source);
        for (int i = 0; i < out.length(); i++) if (out.charAt(i) != '\n' && out.charAt(i) != '\r') out.setCharAt(i, ' ');
        for (int[] h : handlers) {
            String code = Flow.blankComments(source.substring(h[0], h[1]));
            out.replace(h[0], h[1], code);
        }
        return out.toString();
    }

    private static String vlq(int n) {
        int v = n < 0 ? (-n << 1) | 1 : n << 1;
        StringBuilder out = new StringBuilder();
        do {
            int digit = v & 31;
            v >>= 5;
            out.append(VLQ.charAt(v > 0 ? digit | 32 : digit));
        } while (v > 0);
        return out.toString();
    }
}
