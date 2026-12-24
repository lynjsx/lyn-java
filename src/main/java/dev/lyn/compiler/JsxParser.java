package dev.lyn.compiler;

import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.JsxAst.*;
import dev.lyn.util.Java8;

import java.util.*;

/**
 * Scanner that extracts inline JSX trees from Java 8+ .lynj files into AST nodes,
 * replacing each root JSX expression with `__lyn_jsx__(N)` while preserving Java generics (`Map<K, V>`)
 * and `<` comparisons unambiguously.
 */
public final class JsxParser {
    public static final class ParseResult {
        private final String javaSource;
        private final List<JsxNode> nodes;

        public ParseResult(String javaSource, List<JsxNode> nodes) {
            this.javaSource = javaSource;
            this.nodes = nodes;
        }

        public String javaSource() { return javaSource; }
        public List<JsxNode> nodes() { return nodes; }
    }

    private static final Set<String> EXPR_PREV_KEYWORDS = Java8.setOf(
        "return", "case", "yield", "throw", "else"
    );

    private final String src;
    private final int len;
    private final String file;
    private final List<JsxNode> nodes = new ArrayList<>();

    public JsxParser(String source, String file) {
        this.src = source == null ? "" : source;
        this.len = this.src.length();
        this.file = file == null ? "<eval>" : file;
    }

    public ParseResult parse() {
        String javaSrc = scanJava(0, len, false);
        return new ParseResult(javaSrc, nodes);
    }

    private int[] lineStarts; // of the second line and those after it

    private int lineAt(int pos) {
        if (lineStarts == null) {
            int n = 0;
            for (int i = 0; i < len; i++) if (src.charAt(i) == '\n') n++;
            lineStarts = new int[n];
            for (int i = len - 1; i >= 0; i--) if (src.charAt(i) == '\n') lineStarts[--n] = i + 1;
        }
        int at = java.util.Arrays.binarySearch(lineStarts, pos);
        return at >= 0 ? at + 2 : -at;
    }

    /** The line of the first character of the code from pos on. */
    private int codeLine(int pos) {
        while (pos < len && Character.isWhitespace(src.charAt(pos))) pos++;
        return lineAt(pos);
    }

    private String scanJava(int start, int end, boolean stopAtBrace) {
        StringBuilder out = new StringBuilder();
        int i = start;
        int braceDepth = 0;
        boolean jsxAllowed = true;

        while (i < end) {
            char c = src.charAt(i);

            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                out.append(c);
                i++;
                continue;
            }

            if (c == '/' && i + 1 < end && src.charAt(i + 1) == '/') {
                int s = i;
                while (i < end && src.charAt(i) != '\n') i++;
                out.append(src, s, i);
                continue;
            }

            if (c == '/' && i + 1 < end && src.charAt(i + 1) == '*') {
                int s = i;
                i += 2;
                while (i + 1 < end && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i = Math.min(end, i + 2);
                out.append(src, s, i);
                continue;
            }

            if (c == '"' && i + 2 < end && src.charAt(i + 1) == '"' && src.charAt(i + 2) == '"') {
                int s = i;
                i += 3;
                while (i + 2 < end && !(src.charAt(i) == '"' && src.charAt(i + 1) == '"' && src.charAt(i + 2) == '"')) {
                    if (src.charAt(i) == '\\') i += 2;
                    else i++;
                }
                i = Math.min(end, i + 3);
                out.append(src, s, i);
                jsxAllowed = false;
                continue;
            }

            if (c == '"' || c == '\'') {
                int s = i++;
                while (i < end) {
                    char cc = src.charAt(i++);
                    if (cc == '\\' && i < end) { i++; continue; }
                    if (cc == c) break;
                }
                out.append(src, s, i);
                jsxAllowed = false;
                continue;
            }

            if (stopAtBrace) {
                if (c == '{') braceDepth++;
                else if (c == '}') {
                    if (braceDepth == 0) break;
                    braceDepth--;
                }
            }

            if (c == '<' && jsxAllowed && looksLikeJsx(i, end)) {
                int[] nextPos = new int[1];
                JsxNode node = parseJsxElement(i, end, nextPos);
                int idx = nodes.size();
                nodes.add(node);
                out.append("__lyn_jsx__(").append(idx).append(')');
                // Keep the source's line count: code after a multi-line JSX block stays on its own line number
                for (int k = i; k < nextPos[0]; k++) if (src.charAt(k) == '\n') out.append('\n');
                i = nextPos[0];
                jsxAllowed = false;
                continue;
            }

            if (i + 1 < end) {
                String two = src.substring(i, i + 2);
                if (two.equals("->") || two.equals("&&") || two.equals("||") || two.equals("==") || two.equals("!=")) {
                    out.append(two);
                    i += 2;
                    jsxAllowed = true;
                    continue;
                }
            }

            if (Character.isJavaIdentifierStart(c)) {
                int s = i++;
                while (i < end && Character.isJavaIdentifierPart(src.charAt(i))) i++;
                String word = src.substring(s, i);
                out.append(word);
                jsxAllowed = EXPR_PREV_KEYWORDS.contains(word);
                continue;
            }

            if (Character.isDigit(c)) {
                int s = i++;
                while (i < end && (Character.isDigit(src.charAt(i)) || src.charAt(i) == '.' || src.charAt(i) == '_')) i++;
                out.append(src, s, i);
                jsxAllowed = false;
                continue;
            }

            out.append(c);
            i++;
            jsxAllowed = (c == '(' || c == ',' || c == '=' || c == '?' || c == ':' || c == '{' || c == '[' || c == ';' || c == '!');
        }
        return out.toString();
    }

    private boolean looksLikeJsx(int pos, int end) {
        if (pos + 1 >= end) return false;
        char next = src.charAt(pos + 1);
        if (next == '>') return true;
        if (!Character.isLetter(next)) return false;
        int j = pos + 1;
        while (j < end && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '-' || src.charAt(j) == '_')) j++;
        if (j >= end) return false;
        char after = src.charAt(j);
        return after == '>' || after == '/' || after == ' ' || after == '\t' || after == '\r' || after == '\n';
    }

    private JsxNode parseJsxElement(int pos, int end, int[] nextOut) {
        int startLine = lineAt(pos);
        int i = pos + 1;

        if (i < end && src.charAt(i) == '>') {
            i++;
            List<JsxNode> children = new ArrayList<>();
            i = parseChildren(i, end, "", children, startLine);
            nextOut[0] = i;
            return new Fragment(children, startLine);
        }

        int nameStart = i;
        while (i < end && (Character.isLetterOrDigit(src.charAt(i)) || src.charAt(i) == '-' || src.charAt(i) == '_' || src.charAt(i) == ':')) i++;
        String tag = src.substring(nameStart, i);
        if (tag.isEmpty()) throw new CompileError("Expected JSX tag name", file, startLine, 1);

        boolean isComp = Character.isUpperCase(tag.charAt(0));
        List<Attr> attrs = new ArrayList<>();
        boolean selfClosing = false;

        while (i < end) {
            while (i < end && Character.isWhitespace(src.charAt(i))) i++;
            if (i >= end) throw new CompileError("Unclosed JSX opening tag <" + tag + ">", file, startLine, 1);
            if (src.charAt(i) == '/' && i + 1 < end && src.charAt(i + 1) == '>') {
                selfClosing = true;
                i += 2;
                break;
            }
            if (src.charAt(i) == '>') {
                i++;
                break;
            }
            int aStart = i;
            while (i < end && (Character.isLetterOrDigit(src.charAt(i)) || src.charAt(i) == '-' || src.charAt(i) == '_' || src.charAt(i) == ':')) i++;
            String aName = src.substring(aStart, i);
            if (aName.isEmpty()) throw new CompileError("Invalid JSX attribute in <" + tag + ">", file, lineAt(i), 1);

            while (i < end && Character.isWhitespace(src.charAt(i))) i++;
            if (i < end && src.charAt(i) == '=') {
                i++;
                while (i < end && Character.isWhitespace(src.charAt(i))) i++;
                if (i >= end) throw new CompileError("Expected attribute value for " + aName, file, lineAt(i), 1);
                char vc = src.charAt(i);
                if (vc == '"' || vc == '\'') {
                    int vs = ++i;
                    while (i < end && src.charAt(i) != vc) {
                        if (src.charAt(i) == '\\' && i + 1 < end) i += 2;
                        else i++;
                    }
                    String val = src.substring(vs, i);
                    if (i < end) i++;
                    attrs.add(new Attr(aName, "string", val));
                } else if (vc == '{') {
                    int exprEnd = findMatchingBrace(i, end);
                    if (exprEnd < 0) throw new CompileError("Unclosed '{' in attribute " + aName, file, lineAt(i), 1);
                    String inner = scanJava(i + 1, exprEnd, false).trim();
                    attrs.add(new Attr(aName, "expr", inner, codeLine(i + 1)));
                    i = exprEnd + 1;
                } else {
                    throw new CompileError("Expected quoted string or {expr} for attribute " + aName, file, lineAt(i), 1);
                }
            } else {
                attrs.add(new Attr(aName, "bool", "true"));
            }
        }

        List<JsxNode> children = new ArrayList<>();
        if (!selfClosing) {
            i = parseChildren(i, end, tag, children, startLine);
        }
        nextOut[0] = i;
        if (!isComp && tag.equalsIgnoreCase("table")) children = tableBody(children, startLine);
        return isComp ? new Component(tag, attrs, children, startLine) : new Element(tag, attrs, children, startLine);
    }

    private static final java.util.Set<String> TABLE_SECTIONS = new java.util.HashSet<>(java.util.Arrays.asList(
        "caption", "colgroup", "col", "thead", "tbody", "tfoot"));

    /**
     * Rows written straight in a <table> ({map(rows, r -> <tr>...</tr>)}, <tr>, a <Row/> component) go in a <tbody>,
     * on the server and in the browser alike: the HTML parser puts them in one anyway, which moved them away from the
     * markers the browser updates them by (NotFoundError on the first update).
     */
    private static List<JsxNode> tableBody(List<JsxNode> children, int line) {
        List<JsxNode> out = new ArrayList<>();
        List<JsxNode> rows = null;
        for (JsxNode c : children) {
            boolean section = c instanceof Element && TABLE_SECTIONS.contains(((Element) c).tag().toLowerCase(java.util.Locale.ROOT));
            boolean blank = c instanceof Text && ((Text) c).text().trim().isEmpty();
            if (section || (blank && rows == null)) {
                if (rows != null) { out.add(new Element("tbody", new ArrayList<Attr>(), rows, line)); rows = null; }
                out.add(c);
                continue;
            }
            if (rows == null) rows = new ArrayList<>();
            rows.add(c);
        }
        if (rows != null) out.add(new Element("tbody", new ArrayList<Attr>(), rows, line));
        return out;
    }

    private int parseChildren(int pos, int end, String expectedTag, List<JsxNode> children, int openLine) {
        int i = pos;
        StringBuilder textBuf = new StringBuilder();

        while (i < end) {
            char c = src.charAt(i);
            if (c == '<') {
                flushText(textBuf, children);
                if (i + 1 < end && src.charAt(i + 1) == '/') {
                    int cs = i + 2;
                    int ce = cs;
                    while (ce < end && src.charAt(ce) != '>') ce++;
                    if (ce >= end) throw new CompileError("Unclosed closing tag </" + expectedTag + ">", file, lineAt(i), 1);
                    String closeTag = src.substring(cs, ce).trim();
                    if (!closeTag.equals(expectedTag)) {
                        throw new CompileError("Mismatched closing tag </" + closeTag + ">; expected </" + expectedTag + ">", file, lineAt(i), 1);
                    }
                    return ce + 1;
                }
                int[] nextPos = new int[1];
                children.add(parseJsxElement(i, end, nextPos));
                i = nextPos[0];
                continue;
            }
            if (c == '{') {
                flushText(textBuf, children);
                int exprLine = lineAt(i);
                int exprEnd = findMatchingBrace(i, end);
                if (exprEnd < 0) throw new CompileError("Unclosed '{' in JSX expression", file, exprLine, 1);
                String inner = scanJava(i + 1, exprEnd, false).trim();
                // {/* a note */} shows nothing: only a comment isn't a value
                if (!JavaToJs.stripComments(inner).trim().isEmpty()) {
                    children.add(new Expr(inner, codeLine(i + 1)));
                }
                i = exprEnd + 1;
                continue;
            }
            textBuf.append(c);
            i++;
        }
        throw new CompileError("Unclosed JSX tag <" + (expectedTag.isEmpty() ? "" : expectedTag) + ">", file, openLine, 1);
    }

    private void flushText(StringBuilder buf, List<JsxNode> children) {
        if (buf.length() == 0) return;
        String raw = buf.toString();
        buf.setLength(0);
        if (raw.contains("\n") && Java8.isBlank(raw)) return;
        String norm = raw.replaceAll("[ \\t]*\\r?\\n[ \\t]*", " ");
        if (!norm.isEmpty()) {
            children.add(new Text(norm));
        }
    }

    public int findMatchingBrace(int openPos, int end) {
        int depth = 0;
        int i = openPos;
        while (i < end) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < end && src.charAt(i + 1) == '/') {
                while (i < end && src.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '/' && i + 1 < end && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < end && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i += 2;
                continue;
            }
            if (c == '"' || c == '\'') {
                i++;
                while (i < end) {
                    char cc = src.charAt(i++);
                    if (cc == '\\' && i < end) { i++; continue; }
                    if (cc == c) break;
                }
                continue;
            }
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
            i++;
        }
        return -1;
    }
}
