package dev.lyn.env;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Zero-dependency .env loader and typed environment helpers. */
public final class LynEnv {
    private static final Map<String, String> OVERRIDES = new ConcurrentHashMap<>();
    /** Keys whose value in OVERRIDES came from a .env file (not from {@link #set}). */
    private static final Set<String> FROM_FILE = ConcurrentHashMap.newKeySet();

    private LynEnv() {}

    public static Map<String, String> load(Path path) { return load(path, false); }

    public static Map<String, String> load(Path path, boolean overwrite) {
        Map<String, String> loaded = new LinkedHashMap<>();
        if (path == null || !Files.isRegularFile(path)) return loaded;
        try {
            for (String raw : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                String line = (raw.startsWith("\ufeff") ? raw.substring(1) : raw).trim(); // a BOM some Windows editors write
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (line.startsWith("export ")) line = line.substring(7).trim();
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                String val = line.substring(eq + 1).trim();
                if (val.length() >= 2 && val.startsWith("\"") && val.endsWith("\"")) {
                    val = unescape(val.substring(1, val.length() - 1));
                } else if (val.length() >= 2 && val.startsWith("'") && val.endsWith("'")) {
                    val = val.substring(1, val.length() - 1);
                } else {
                    int hash = val.indexOf(" #");
                    if (hash >= 0) val = val.substring(0, hash).trim();
                }
                loaded.put(key, val);
                if (overwrite || (System.getenv(key) == null && !OVERRIDES.containsKey(key))) {
                    OVERRIDES.put(key, val);
                    FROM_FILE.add(key);
                }
            }
        } catch (IOException ignored) {}
        return loaded;
    }

    /** \n, \r, \t, \" and \\ of a value in double quotes; another backslash stays as it is. */
    private static String unescape(String v) {
        if (v.indexOf('\\') < 0) return v;
        StringBuilder out = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i), next = i + 1 < v.length() ? v.charAt(i + 1) : 0;
            int at = c == '\\' ? "nrt\"\\".indexOf(next) : -1;
            if (at < 0 || next == 0) { out.append(c); continue; }
            out.append("\n\r\t\"\\".charAt(at));
            i++;
        }
        return out.toString();
    }

    public static String get(String key) { return get(key, null); }

    public static String get(String key, String defaultVal) {
        String ov = OVERRIDES.get(key);
        if (ov != null && !ov.isEmpty()) return ov;
        String env = System.getenv(key);
        return (env != null && !env.isEmpty()) ? env : defaultVal;
    }

    public static int getInt(String key, int defaultVal) {
        String v = get(key);
        return v == null ? defaultVal : Integer.parseInt(v.trim());
    }

    public static boolean getBool(String key, boolean defaultVal) {
        String v = get(key);
        if (v == null) return defaultVal;
        String lc = v.trim().toLowerCase(Locale.ROOT);
        return lc.equals("1") || lc.equals("true") || lc.equals("yes") || lc.equals("on");
    }

    public static String require(String key) {
        String v = get(key);
        if (v == null) throw new IllegalStateException("Required environment variable " + key + " is missing");
        return v;
    }

    public static void set(String key, String value) {
        if (key == null || key.trim().isEmpty()) return;
        FROM_FILE.remove(key);
        if (value == null) OVERRIDES.remove(key);
        else OVERRIDES.put(key, value);
    }

    public static void unset(String key) {
        if (key != null) {
            FROM_FILE.remove(key);
            OVERRIDES.remove(key);
        }
    }

    public static Map<String, String> allLoaded() { return new LinkedHashMap<>(OVERRIDES); }

    /**
     * The value {@link #load} took from a .env file for this key, or null: null too for a key that only the process
     * environment or {@link #set} gave a value.
     */
    public static String loadedFromFile(String key) {
        if (key == null || !FROM_FILE.contains(key)) return null;
        return OVERRIDES.get(key);
    }

    public static void clear() {
        OVERRIDES.clear();
        FROM_FILE.clear();
    }
}
