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
        public Map<String, CompMeta> meta() { return meta; }
        public Analysis analysis() { return analysis; }
    }

    private FileCompiler() {}

    public static CompiledFile compileSource(String source, String file, String className) {
        String hash = sha1Hex(source);
        String cls = (className != null && !Java8.isBlank(className))
            ? className
            : ("F_" + sha1Hex(file + "\0" + hash).substring(0, 12));

        Analysis analysis = new Analyzer(source, file).analyze();
        EmitResult emitted = new JavaEmitter(analysis, cls).emit();
        JsResult js = new JsEmitter(analysis, emitted.plans()).emit();

        String metaBlock = emitMetaMethods(js.meta());
        String javaCode = emitted.javaCode().replace("    // __LYN_META_SLOT__", metaBlock);

        return new CompiledFile(
            file, cls, "dev.lyn.compiled." + cls, hash, javaCode, js.components(), js.meta(), analysis
        );
    }

    public static CompiledFile compileFile(Path path, String className) throws IOException {
        String src = Java8.readString(path);
        return compileSource(src, path.toAbsolutePath().normalize().toString(), className);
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
