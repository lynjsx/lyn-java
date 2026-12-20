package dev.lyn.compiler;

import dev.lyn.compiler.Analyzer.Analysis;
import dev.lyn.compiler.JavaEmitter.EmitResult;
import dev.lyn.compiler.JsEmitter.CompMeta;
import dev.lyn.compiler.JsEmitter.JsResult;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Compiles a single .lynj source file into Java 8+ SSR code + tree-shaken JS island bundles. */
public final class FileCompiler {
    public static final class CompiledFile {
        private final String file;
        private final String className;
        private final String fqcn;
        private final String hash;
        private final String javaCode;
        private final Map<String, String> jsComponents;
        private final Map<String, CompMeta> meta;
        private final Analysis analysis;
        private int[] lineMap = new int[0];
        private Set<String> serverCalls = Collections.emptySet();
        private Map<String, String> debugJs = Collections.emptyMap();

        public CompiledFile(String file, String className, String fqcn, String hash, String javaCode,
                            Map<String, String> jsComponents, Map<String, CompMeta> meta, Analysis analysis) {
            this.file = file;
            this.className = className;
            this.fqcn = fqcn;
            this.hash = hash;
            this.javaCode = javaCode;
            this.jsComponents = jsComponents;
            this.meta = meta;
            this.analysis = analysis;
        }

        public String file() { return file; }
        public String className() { return className; }
        public String fqcn() { return fqcn; }
        public String hash() { return hash; }
        public String javaCode() { return javaCode; }
        public Map<String, String> jsComponents() { return jsComponents; }
        /** The code of interactive components with a source map to the .lynj file, when compiled for debugging. */
        public Map<String, String> debugJs() { return debugJs; }
        public Map<String, CompMeta> meta() { return meta; }
        public Analysis analysis() { return analysis; }

        /** Server functions this file's browser code calls; a project exposes only these on /_lyn/rpc. */
        public Set<String> serverCalls() { return serverCalls; }

        /** lineMap()[g] is the .lynj line generated Java line g (1-based) came from, or 0 for framework code. */
        public int[] lineMap() { return lineMap; }

        /** The .lynj line for a generated Java line, or 0 when the line is framework code. */
        public int sourceLine(int generatedLine) {
            return generatedLine > 0 && generatedLine < lineMap.length ? lineMap[generatedLine] : 0;
        }
    }

    private FileCompiler() {}

    public static CompiledFile compileSource(String source, String file, String className) {
        return compileAnalyzed(new Analyzer(source, file).analyze(), className, null);
    }

    /** The first step of a file's compilation, on its own: a project analyzes all its files before it compiles them. */
    public static Analysis analyze(String source, String file) {
        return new Analyzer(source, file).analyze();
    }

    /**
     * Compiles an analyzed file. projectFns: every server function of the project by name (null when the file is
     * compiled on its own), so browser code can call one defined in another file, and a call of an unknown function
     * is a compile error rather than a ReferenceError.
     */
    public static CompiledFile compileAnalyzed(Analysis analysis, String className, Map<String, Analyzer.FnDef> projectFns) {
        return compileAnalyzed(analysis, className, projectFns, false);
    }

    /** debug: also emit the browser code with source maps (CompiledFile.debugJs), for the dev server. */
    public static CompiledFile compileAnalyzed(Analysis analysis, String className, Map<String, Analyzer.FnDef> projectFns, boolean debug) {
        String source = analysis.rawSource();
        String file = analysis.file();
        String hash = sha1Hex(source);
        String cls = (className != null && !Java8.isBlank(className))
            ? className
            : ("F_" + sha1Hex(file + "\0" + hash).substring(0, 12));

        Set<String> publicFns = null;
        if (projectFns != null) {
            Analyzer.linkProject(analysis, projectFns);
            publicFns = new HashSet<>();
            for (Analyzer.FnDef fn : projectFns.values()) if (!fn.isPrivate) publicFns.add(fn.name);
        }
        EmitResult emitted = new JavaEmitter(analysis, cls).emit();
        JsEmitter emitter = new JsEmitter(analysis, emitted.plans(), publicFns);
        JsResult js = (debug ? emitter.forDebugging() : emitter).emit();

        String metaBlock = emitMetaMethods(js.meta());
        String javaCode = emitted.javaCode().replace("    // __LYN_META_SLOT__", metaBlock);

        CompiledFile cf = new CompiledFile(
            file, cls, "dev.lyn.compiled." + cls, hash, javaCode, js.components(), js.meta(), analysis
        );
        cf.lineMap = buildLineMap(emitted.lineMarks(), javaCode);
        cf.serverCalls = js.serverCalls();
        cf.debugJs = js.debug();
        return cf;
    }

    public static CompiledFile compileFile(Path path, String className) throws IOException {
        String src = Java8.readString(path);
        return compileSource(src, path.toAbsolutePath().normalize().toString(), className);
    }

    /** Expands the emitter's marks into one entry per generated line (the meta block at the end maps to 0). */
    static int[] buildLineMap(List<int[]> marks, String javaCode) {
        int lines = 1;
        for (int i = 0; i < javaCode.length(); i++) if (javaCode.charAt(i) == '\n') lines++;
        int[] map = new int[lines + 1];
        for (int k = 0; k < marks.size(); k++) {
            int[] m = marks.get(k);
            int end = k + 1 < marks.size() ? marks.get(k + 1)[0] : lines + 1;
            for (int g = m[0]; g < end && g <= lines; g++) {
                map[g] = m[1] == 0 ? 0 : (m[2] == 1 ? m[1] + (g - m[0]) : m[1]);
            }
        }
        return map;
    }

    private static String emitMetaMethods(Map<String, CompMeta> meta) {
        StringBuilder sb = new StringBuilder();
        sb.append("    private static List<String> __metaModules(String name) {\n        switch (name) {\n");
        for (Map.Entry<String, CompMeta> e : meta.entrySet()) {
            List<String> q = new ArrayList<>();
            for (String m : e.getValue().modules()) q.add(LynJson.quote(m));
            sb.append("            case ").append(LynJson.quote(e.getKey()))
              .append(": return Java8.listOf(").append(String.join(", ", q)).append(");\n");
        }
        sb.append("            default: return Collections.emptyList();\n        }\n    }\n");

        sb.append("    private static List<String> __metaJv(String name) {\n        switch (name) {\n");
        for (Map.Entry<String, CompMeta> e : meta.entrySet()) {
            List<String> q = new ArrayList<>();
            for (String h : e.getValue().jvHelpers()) q.add(LynJson.quote(h));
            sb.append("            case ").append(LynJson.quote(e.getKey()))
              .append(": return Java8.listOf(").append(String.join(", ", q)).append(");\n");
        }
        sb.append("            default: return Collections.emptyList();\n        }\n    }");
        return sb.toString();
    }

    public static String sha1Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] dig = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
