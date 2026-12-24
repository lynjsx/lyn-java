package dev.lyn;

import dev.lyn.util.Java8;

import java.io.IOException;
import java.nio.file.Paths;
import java.util.*;

/**
 * The names and types every port's Studio and Admin answers have: lyn-php's contract (test/fixtures/studio-api/shapes.txt)
 * read once, and answers compared with it.
 */
final class ContractShapes {
    /** What lyn-java sends besides: the pages leave it alone. */
    private static final Set<String> OWN = new HashSet<>(Arrays.asList("queue.jobs[].jobId", "queue.failed[].jobId", "ui/export.bundle.language", "ui/crud.migration",
        "schema.items[].params[].javaType", "rbac.permissions[].custom", "rbac.storageMode", "rbac/inspect.effectivePermissions"));
    private static final Map<String, Type> SHAPES = new LinkedHashMap<>();
    static {
        try {
            new Reader(Java8.readString(Paths.get("test/fixtures/studio-api/shapes.txt")).replaceAll("(?m)^#.*$", "")).readInto(SHAPES);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** word: any, string, number, bool, null or true; text: a literal; else a list, an object or one of several. */
    private static final class Type {
        String word, text;
        Type list, rest;
        List<Type> oneOf;
        Map<String, Type> fields;
        final Set<String> optional = new HashSet<>();
    }

    private ContractShapes() {}

    static Set<String> actions() { return SHAPES.keySet(); }

    /** Where {@code answer} isn't what the contract says for {@code action}; empty when it is, or for an action it doesn't have. */
    static List<String> problems(String action, Object answer) {
        List<String> out = new ArrayList<>();
        String name = action.split("\\?")[0];
        if (SHAPES.containsKey(name)) compare(answer, SHAPES.get(name), name, out);
        return out;
    }

    private static void compare(Object v, Type t, String at, List<String> out) {
        if (t.oneOf != null) {
            List<String> least = null;
            for (Type one : t.oneOf) {
                List<String> found = new ArrayList<>();
                compare(v, one, at, found);
                if (found.isEmpty()) return;
                if (least == null || found.size() < least.size()) least = found;
            }
            out.addAll(least);
        } else if (t.text != null) {
            if (!t.text.equals(v)) out.add(at + " is " + v + ", not \"" + t.text + "\"");
        } else if (t.word != null) {
            boolean fits = t.word.equals("any") || (t.word.equals("string") && v instanceof String) || (t.word.equals("number") && v instanceof Number)
                || (t.word.equals("bool") && v instanceof Boolean) || (t.word.equals("null") && v == null) || (t.word.equals("true") && Boolean.TRUE.equals(v));
            if (!fits) out.add(at + " is " + (v == null ? null : v.getClass().getSimpleName() + " " + v) + ", not " + t.word);
        } else if (t.list != null) {
            if (!(v instanceof List<?>)) out.add(at + " is no list: " + v);
            else for (Object one : (List<?>) v) compare(one, t.list, at + "[]", out);
        } else if (!(v instanceof Map<?, ?>)) {
            out.add(at + " is no object: " + v);
        } else {
            Map<?, ?> m = (Map<?, ?>) v;
            for (Map.Entry<String, Type> f : t.fields.entrySet()) {
                if (m.containsKey(f.getKey())) compare(m.get(f.getKey()), f.getValue(), at + "." + f.getKey(), out);
                else if (!t.optional.contains(f.getKey())) out.add(at + "." + f.getKey() + " is missing");
            }
            for (Map.Entry<?, ?> e : m.entrySet()) {
                String key = at + "." + e.getKey();
                if (t.fields.containsKey(String.valueOf(e.getKey())) || OWN.contains(key)) continue;
                if (t.rest != null) compare(e.getValue(), t.rest, key, out);
                else out.add(key + " is not in the contract");
            }
        }
    }

    private static final class Reader {
        private final String s;
        private int at = 0;
        Reader(String s) { this.s = s; }

        void readInto(Map<String, Type> out) {
            while (!word("").isEmpty()) {
                String name = word("/");
                at += name.length();
                eat("=");
                out.put(name, type());
            }
        }

        private Type type() {
            List<Type> all = new ArrayList<>(Collections.singletonList(one()));
            while (next("|")) { eat("|"); all.add(one()); }
            if (all.size() == 1) return all.get(0);
            Type t = new Type();
            t.oneOf = all;
            return t;
        }

        private Type one() {
            Type t = new Type();
            if (next("[")) {
                eat("[");
                t.list = type();
                eat("]");
            } else if (next("\"")) {
                int end = s.indexOf('"', at + 1);
                t.text = s.substring(at + 1, end);
                at = end + 1;
            } else if (next("{")) {
                eat("{");
                t.fields = new LinkedHashMap<>();
                while (!next("}")) {
                    if (next("<")) {
                        at = s.indexOf('>', at) + 1;
                        eat(":");
                        t.rest = type();
                    } else {
                        String name = word("");
                        at += name.length();
                        if (next("?")) { eat("?"); t.optional.add(name); }
                        eat(":");
                        t.fields.put(name, type());
                    }
                    if (next(",")) eat(",");
                }
                eat("}");
            } else {
                t.word = word("");
                at += t.word.length();
            }
            return t;
        }

        /** The name here, "" at the end. */
        private String word(String more) {
            next("");
            int end = at;
            while (end < s.length() && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '_' || more.indexOf(s.charAt(end)) >= 0)) end++;
            if (end == at && end < s.length()) throw new IllegalStateException("No name at: " + s.substring(at, Math.min(s.length(), at + 40)));
            return s.substring(at, end);
        }

        private boolean next(String mark) {
            while (at < s.length() && Character.isWhitespace(s.charAt(at))) at++;
            return s.startsWith(mark, at);
        }

        private void eat(String mark) {
            if (!next(mark)) throw new IllegalStateException("Expected " + mark + " at: " + s.substring(at, Math.min(s.length(), at + 40)));
            at += mark.length();
        }
    }
}
