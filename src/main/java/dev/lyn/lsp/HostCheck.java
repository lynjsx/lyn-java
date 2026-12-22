package dev.lyn.lsp;

import dev.lyn.LynConfig;
import dev.lyn.compiler.Analyzer;
import dev.lyn.compiler.FileCompiler;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.util.Java8;

import javax.tools.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/**
 * What javac says about a .lynj page: compiles the Java that Lyn generates for the editor's text, in-process with
 * the JDK's javax.tools compiler, together with the project's helper .java files (src/ and ui/) and the classpath
 * the project builds with, as {@code lynj serve}/{@code check} do. Each error in the page's own code comes back at
 * its .lynj line; errors in code Lyn generates are never reported. Nothing is written to disk.
 */
public final class HostCheck {
    private HostCheck() {}

    /** The class name the page compiles to here (any name works: nothing is loaded). */
    static final String CLASS_NAME = "LynPage";

    /** One problem javac found, at a 1-based .lynj line and column. */
    public static final class Problem {
        public final int line;
        public final int col;
        public final int endCol;
        public final boolean error;
        public final String message;

        Problem(int line, int col, int endCol, boolean error, String message) {
            this.line = line;
            this.col = col;
            this.endCol = endCol;
            this.error = error;
            this.message = message;
        }

        @Override
        public String toString() { return line + ":" + col + ": " + (error ? "error" : "warning") + ": " + message; }
    }

    private static volatile JavaCompiler javac;
    private static volatile boolean javacMissing;

    /** The JDK compiler, or null on a JRE (then there is nothing to check with). */
    public static JavaCompiler compiler() {
        if (javac == null && !javacMissing) {
            JavaCompiler c = null;
            try { c = ToolProvider.getSystemJavaCompiler(); } catch (Throwable ignored) {}
            if (c == null) javacMissing = true;
            javac = c;
        }
        return javac;
    }

    /**
     * Compiles the page's generated Java and returns javac's findings in the page's own code. The caller has
     * already compiled the page with Lyn's compiler ({@code cf}); {@code source} is that page's text.
     */
    public static List<Problem> check(CompiledFile cf, String source, Path projectRoot) {
        JavaCompiler c = compiler();
        if (c == null) return Collections.emptyList();
        String gen = cf.javaCode();
        List<File> helpers = new ArrayList<>();
        if (projectRoot != null) {
            LynConfig cfg = LynConfig.load(projectRoot);
            collectJava(cfg.root.resolve("src"), helpers);
            collectJava(cfg.uiDir, helpers);
        }
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        JavaFileObject page = new SimpleJavaFileObject(URI.create("string:///dev/lyn/compiled/" + cf.className() + ".java"),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) { return gen; }
        };
        try (StandardJavaFileManager std = c.getStandardFileManager(diags, null, StandardCharsets.UTF_8)) {
            JavaFileManager fm = new ForwardingJavaFileManager<JavaFileManager>(std) {
                // Class files go nowhere: this is a check, not a build
                @Override
                public JavaFileObject getJavaFileForOutput(Location location, String className, JavaFileObject.Kind kind, FileObject sibling) {
                    return new SimpleJavaFileObject(URI.create("mem:///" + className.replace('.', '/') + kind.extension), kind) {
                        @Override
                        public OutputStream openOutputStream() { return new OutputStream() { @Override public void write(int b) {} @Override public void write(byte[] b, int o, int l) {} }; }
                    };
                }
            };
            List<JavaFileObject> units = new ArrayList<>();
            units.add(page);
            for (JavaFileObject h : std.getJavaFileObjectsFromFiles(helpers)) units.add(h);
            String cp = System.getProperty("java.class.path", "");
            // Same options as the project build, minus output: -g changes nothing javac reports
            List<String> opts = Arrays.asList("-classpath", cp, "-proc:none", "-Xmaxerrs", "200");
            c.getTask(null, fm, diags, opts, null, units).call();
        } catch (IOException e) {
            return Collections.emptyList();
        }
        List<Problem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String[] srcLines = source.split("\n", -1);
        String[] genLines = gen.split("\n", -1);
        int[] map = cf.lineMap();
        // After a syntax error, older javac (JDK 8) goes on with a chain of errors that only follow from it; newer ones
        // stop. Show the first syntax error alone, as a newer javac would.
        Diagnostic<? extends JavaFileObject> firstSyntax = null;
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
            if (d.getSource() == page && d.getKind() == Diagnostic.Kind.ERROR && isSyntaxError(d.getCode())
                && (firstSyntax == null || d.getPosition() < firstSyntax.getPosition())) firstSyntax = d;
        }
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
            if (d.getSource() != page) continue; // a helper's own errors belong to that file (lynj check reports them)
            if (firstSyntax != null && d != firstSyntax) continue;
            boolean error = d.getKind() == Diagnostic.Kind.ERROR;
            if (!error && d.getKind() != Diagnostic.Kind.WARNING && d.getKind() != Diagnostic.Kind.MANDATORY_WARNING) continue;
            Problem p = locate(d, cf, gen, genLines, srcLines, map, error);
            if (p == null) continue;
            if (seen.add(p.line + ":" + p.col + ":" + p.message)) out.add(p);
        }
        return out;
    }

    /** javac's message without the line that names the generated class ("location: class LynPage"). */
    static String message(Diagnostic<? extends JavaFileObject> d, String className) {
        String msg = d.getMessage(Locale.getDefault());
        StringBuilder sb = new StringBuilder();
        for (String l : msg.split("\n")) {
            String t = l.trim();
            if (t.startsWith("location:") && t.contains(className)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(l.replace("dev.lyn.compiled." + className, "this page").replace(className, "this page"));
        }
        return sb.toString().trim();
    }

    /** Errors that come from the parser: when the page's own code is broken, javac may only notice on the next line. */
    static boolean isSyntaxError(String code) {
        if (code == null) return false;
        return code.contains(".expected") || code.contains("illegal.start") || code.contains("premature.eof")
            || code.contains("not.stmt") || code.contains("unclosed") || code.contains("illegal.char")
            || code.contains("orphaned") || code.contains("else.without.if") || code.contains("illegal.line.end")
            || code.contains("malformed") || code.contains("empty.char.lit") || code.contains("illegal.esc");
    }

    private static Problem locate(Diagnostic<? extends JavaFileObject> d, CompiledFile cf, String gen, String[] genLines,
                                  String[] srcLines, int[] map, boolean error) {
        int g = (int) d.getLineNumber();
        if (g <= 0 || g >= map.length) return null;
        int src = map[g];
        if (src == 0) {
            // Code Lyn generates is never reported. A syntax error javac first sees there was made on the page's
            // last line before it (an expression left open, a missing semicolon): report it on that line.
            if (!error || !isSyntaxError(d.getCode())) return null;
            int k = g - 1;
            while (k > 0 && (map[k] == 0 || genLines[k - 1].trim().isEmpty())) k--;
            if (k <= 0 || map[k] == 0) return null;
            g = k;
            src = map[g];
            String sl = src - 1 < srcLines.length ? srcLines[src - 1] : "";
            int end = rtrim(sl).length();
            return new Problem(src, Math.max(1, end), Math.max(1, end) + 1, true, message(d, cf.className()));
        }
        if (src > srcLines.length || srcLines[src - 1].trim().isEmpty()) {
            // A blank page line: what javac points at is code Lyn writes (a function's closing brace). Only a
            // syntax error the page's code left open is reported, on the page's last line before it.
            if (!error || !isSyntaxError(d.getCode())) return null;
            int l = Math.min(src, srcLines.length);
            while (l > 1 && srcLines[l - 1].trim().isEmpty()) l--;
            if (l < 1 || srcLines[l - 1].trim().isEmpty()) return null;
            int end = rtrim(srcLines[l - 1]).length();
            return new Problem(l, end, end + 1, true, message(d, cf.className()));
        }
        // The token javac points at, in the generated code
        String token = "";
        long sp = d.getStartPosition(), ep = d.getEndPosition(), pp = d.getPosition();
        if (sp >= 0 && ep > sp && ep <= gen.length() && ep - sp <= 120) token = gen.substring((int) sp, (int) ep);
        else if (pp >= 0 && pp < gen.length()) token = String.valueOf(gen.charAt((int) pp));
        if (token.indexOf('\n') >= 0) token = token.substring(0, token.indexOf('\n'));
        String idTok = leadingIdent(token);

        // Code Lyn wrote (a JSX return) maps to the line it starts on, and keeps most of the page's line breaks:
        // the error is at or after that line, by about the generated offset
        int runStart = g;
        while (runStart > 1 && map[runStart - 1] == src && cf.isRewritten(runStart - 1)) runStart--;
        int runEnd = g;
        while (runEnd + 1 < map.length && map[runEnd + 1] == src && cf.isRewritten(runEnd + 1)) runEnd++;
        boolean block = cf.isRewritten(g);
        int line = src;
        if (block) {
            int next = Integer.MAX_VALUE;
            for (int k = runEnd + 1; k < map.length; k++) if (map[k] > src) { next = map[k]; break; }
            int last = Math.min(srcLines.length, next == Integer.MAX_VALUE ? srcLines.length : Math.max(src, next - 1));
            int est = Math.min(last, src + (g - runStart));
            line = est;
            // Find where the error is by the page's own code just before it: the longest run of generated text
            // (spaces aside) ending at the error that also is in the page's lines for this block
            long at = pp >= 0 ? pp : sp;
            int[] hit = at >= 0 ? alignInBlock(gen, offsetOfLine(gen, runStart), (int) Math.min(at, gen.length()), srcLines, src, last, est) : null;
            if (hit != null) {
                int len = idTok.isEmpty() ? 1 : idTok.length();
                String hl = srcLines[hit[0] - 1];
                if (!idTok.isEmpty() && !hl.startsWith(idTok, hit[1])) {
                    int w = findWord(hl, idTok, 0);
                    if (w < 0) len = 1;
                    else hit[1] = w;
                }
                return new Problem(hit[0], hit[1] + 1, hit[1] + 1 + len, error, message(d, cf.className()));
            }
            if (!idTok.isEmpty()) {
                int found = -1;
                for (int l = est; l <= last && found < 0; l++) if (findWord(srcLines[l - 1], idTok, 0) >= 0) found = l;
                for (int l = est - 1; l >= src && found < 0; l--) if (findWord(srcLines[l - 1], idTok, 0) >= 0) found = l;
                if (found > 0) line = found;
            }
        }
        String sl = line - 1 < srcLines.length ? srcLines[line - 1] : "";
        String gl = g - 1 < genLines.length ? genLines[g - 1] : "";
        int genCol = (int) Math.max(1, d.getColumnNumber());
        int expect = Math.max(0, genCol - 1 - indent(gl) + indent(sl));
        int col = -1;
        if (!token.isEmpty()) {
            String needle = !idTok.isEmpty() && idTok.length() == token.length() ? idTok : token;
            col = closest(sl, needle, expect, !idTok.isEmpty() && idTok.length() == token.length());
        }
        int len = token.isEmpty() ? 1 : token.length();
        if (col < 0) {
            col = Math.min(expect, Math.max(0, rtrim(sl).length() - 1));
            if (col < indent(sl)) col = indent(sl);
            len = 1;
        }
        return new Problem(line, col + 1, col + 1 + Math.max(1, len), error, message(d, cf.className()));
    }

    private static int offsetOfLine(String text, int line) {
        int off = 0;
        for (int l = 1; l < line && off >= 0; l++) {
            int nl = text.indexOf('\n', off);
            if (nl < 0) return text.length();
            off = nl + 1;
        }
        return off;
    }

    /**
     * Where in the page's lines [from, to] the generated text gen[blockStart, at) ends, compared without white
     * space (a JSX return keeps the page's code but not all of its line breaks). Returns {line, col} (1-based line,
     * 0-based col) of the first non-space character after the match, or null when no run of characters matches
     * (2+ in up to 3 lines, else 3+).
     */
    static int[] alignInBlock(String gen, int blockStart, int at, String[] srcLines, int from, int to, int nearLine) {
        StringBuilder p = new StringBuilder();
        for (int i = Math.max(blockStart, at - 400); i < at; i++) if (!Character.isWhitespace(gen.charAt(i))) p.append(gen.charAt(i));
        StringBuilder s = new StringBuilder();
        List<int[]> pos = new ArrayList<>();
        for (int l = from; l <= to && l <= srcLines.length; l++) {
            String t = srcLines[l - 1];
            for (int c = 0; c < t.length(); c++) {
                if (Character.isWhitespace(t.charAt(c))) continue;
                s.append(t.charAt(c));
                pos.add(new int[] { l, c });
            }
        }
        String hay = s.toString();
        // Short runs only where there is little to confuse them with: in a line or two of the page
        int minRun = to - from <= 2 ? 2 : 3;
        for (int k = Math.min(p.length(), 80); k >= minRun; k--) {
            String needle = p.substring(p.length() - k);
            int best = -1, bestDist = Integer.MAX_VALUE;
            for (int i = hay.indexOf(needle); i >= 0; i = hay.indexOf(needle, i + 1)) {
                int endIdx = i + k; // first stripped char after the match
                int ln = endIdx < pos.size() ? pos.get(endIdx)[0] : to;
                int dist = Math.abs(ln - nearLine);
                if (dist < bestDist) { best = endIdx; bestDist = dist; }
            }
            if (best >= 0) {
                if (best < pos.size()) return new int[] { pos.get(best)[0], pos.get(best)[1] };
                int[] lastPos = pos.get(pos.size() - 1);
                return new int[] { lastPos[0], lastPos[1] + 1 };
            }
        }
        return null;
    }

    private static String leadingIdent(String s) {
        int i = 0;
        while (i < s.length() && (Character.isJavaIdentifierPart(s.charAt(i)))) i++;
        return i > 0 && Character.isJavaIdentifierStart(s.charAt(0)) ? s.substring(0, i) : "";
    }

    private static int findWord(String s, String w, int from) {
        int i = s.indexOf(w, from);
        while (i >= 0) {
            boolean before = i == 0 || !Character.isJavaIdentifierPart(s.charAt(i - 1));
            boolean after = i + w.length() >= s.length() || !Character.isJavaIdentifierPart(s.charAt(i + w.length()));
            if (before && after) return i;
            i = s.indexOf(w, i + 1);
        }
        return -1;
    }

    /** The occurrence of needle in s nearest to column expect (0-based), or -1. */
    private static int closest(String s, String needle, int expect, boolean word) {
        int best = -1;
        int i = word ? findWord(s, needle, 0) : s.indexOf(needle);
        while (i >= 0) {
            if (best < 0 || Math.abs(i - expect) < Math.abs(best - expect)) best = i;
            i = word ? findWord(s, needle, i + 1) : s.indexOf(needle, i + 1);
        }
        return best;
    }

    private static int indent(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
        return i;
    }

    private static String rtrim(String s) {
        int e = s.length();
        while (e > 0 && Character.isWhitespace(s.charAt(e - 1))) e--;
        return s.substring(0, e);
    }

    private static void collectJava(Path dir, final List<File> out) {
        if (!Files.isDirectory(dir)) return;
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
                    String n = d.getFileName() != null ? d.getFileName().toString() : "";
                    return d.equals(dir) || !(n.startsWith(".") || n.equals("node_modules")) ? FileVisitResult.CONTINUE : FileVisitResult.SKIP_SUBTREE;
                }

                @Override
                public FileVisitResult visitFile(Path f, BasicFileAttributes attrs) {
                    if (f.toString().endsWith(".java")) out.add(f.toFile());
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path f, IOException exc) { return FileVisitResult.CONTINUE; }
            });
        } catch (IOException ignored) {}
        Collections.sort(out);
    }

    /** The project a .lynj file belongs to: the nearest folder above it with lyn.json, else the parent of its ui/. */
    public static Path projectRoot(Path file) {
        if (file == null) return null;
        Path abs = file.toAbsolutePath().normalize();
        for (Path d = abs.getParent(); d != null; d = d.getParent()) {
            if (Files.isRegularFile(d.resolve("lyn.json"))) return d;
        }
        for (Path d = abs.getParent(); d != null; d = d.getParent()) {
            if (d.getFileName() != null && d.getFileName().toString().equals("ui") && d.getParent() != null) return d.getParent();
        }
        return null;
    }

    /**
     * Every server function of the project by name, as a build links them, with the open page's text in place of
     * its file on disk. Files that don't analyze are left out (the build reports them in their own file).
     */
    static Map<String, Analyzer.FnDef> projectFns(Path root, Path self) {
        Map<String, Analyzer.FnDef> fns = new HashMap<>();
        if (root == null) return fns;
        LynConfig cfg = LynConfig.load(root);
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(cfg.uiDir)) {
            try (java.util.stream.Stream<Path> s = Files.walk(cfg.uiDir)) {
                s.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".lynj")).forEach(p -> files.add(p.toAbsolutePath().normalize()));
            } catch (IOException ignored) {}
        }
        Collections.sort(files);
        for (Path p : files) {
            if (self != null && p.equals(self.toAbsolutePath().normalize())) continue;
            try {
                Analyzer.Analysis a = cachedAnalysis(p);
                for (Analyzer.FnDef fn : a.functions()) {
                    Analyzer.FnDef had = fns.get(fn.name);
                    if (had == null || (had.isPrivate && !fn.isPrivate)) fns.put(fn.name, fn);
                }
            } catch (Exception ignored) {}
        }
        return fns;
    }

    private static final Map<Path, Object[]> ANALYSES = Collections.synchronizedMap(new HashMap<>());

    private static Analyzer.Analysis cachedAnalysis(Path p) throws IOException {
        long mtime = Files.getLastModifiedTime(p).toMillis();
        Object[] hit = ANALYSES.get(p);
        if (hit != null && (Long) hit[0] == mtime) return (Analyzer.Analysis) hit[1];
        Analyzer.Analysis a = FileCompiler.analyze(Java8.readString(p), p.toString());
        ANALYSES.put(p, new Object[] { mtime, a });
        return a;
    }
}
