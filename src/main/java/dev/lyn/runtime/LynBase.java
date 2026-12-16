package dev.lyn.runtime;

import dev.lyn.LynErrors.ValidationError;
import dev.lyn.LynProject;
import dev.lyn.env.LynEnv;
import dev.lyn.events.LynEvents;
import dev.lyn.queue.LynQueue;
import dev.lyn.util.Java8;

import java.util.*;
import java.util.function.*;

/**
 * Superclass extended by every compiled .lynj file, providing all idiomatic Java 8+ SSR helpers
 * (`state`, `live`, `mapOf`, `listOf`, `map`, `filter`, `get`, `eq`, `upper`, `validate`, `zIndexNext`, `dispatchJob`, etc.).
 */
public abstract class LynBase {
    private static final Set<String> BOOL_ATTRS = Java8.setOf(
        "disabled", "checked", "selected", "readonly", "required",
        "multiple", "hidden", "open", "autofocus", "novalidate"
    );

    // --- Java 8+ Collection Literals usable in every .lynj file ---

    protected static Map<String, Object> mapOf(Object... kv) {
        return Java8.linkedMap(kv);
    }

    protected static Map<String, String> stringMap(String... kv) {
        return Java8.stringMap(kv);
    }

    @SafeVarargs
    protected static <T> List<T> listOf(T... items) {
        return Java8.listOf(items);
    }

    // --- Core JSX & Rendering Helpers ---

    protected static LynNode rawHtml(String html) { return new LynNode(html); }

    protected static LynNode renderComponent(String name, Map<String, Object> props) {
        return LynProject.renderActiveComponent(name, props);
    }

    protected static String _esc(Object val) {
        if (val == null || val instanceof Boolean) return "";
        if (val instanceof LynNode) return ((LynNode) val).html();
        String s = String.valueOf(val);
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    protected static String _attrEsc(Object val) {
        if (val == null) return "";
        return String.valueOf(val)
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;");
    }

    protected static String _renderChild(Object val) {
        if (val == null || val instanceof Boolean) return "";
        if (val instanceof LynNode) return ((LynNode) val).html();
        if (val instanceof Collection<?>) {
            StringBuilder sb = new StringBuilder();
            for (Object item : (Collection<?>) val) sb.append(_renderChild(item));
            return sb.toString();
        }
        return _esc(val);
    }

    private static final java.util.regex.Pattern ATTR_NAME = java.util.regex.Pattern.compile("[A-Za-z_:][-A-Za-z0-9_:.]*");
    private static final Set<String> URL_ATTRS = Java8.setOf(
        "href", "src", "action", "formaction", "xlink:href", "poster", "cite", "background",
        "data", "ping", "manifest", "codebase", "longdesc", "lowsrc", "dynsrc"
    );
    public static final String BLOCKED_URL = "about:invalid#lyn-blocked";
    private static final java.util.regex.Pattern SAFE_DATA_IMAGE =
        java.util.regex.Pattern.compile("^data:image/(?:png|gif|jpe?g|webp|avif|bmp|x-icon);", java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * Neutralizes script-capable URLs (javascript:, vbscript:, non-image data:) in URL attributes. Browsers ignore
     * ASCII whitespace/control characters inside the scheme, so those are stripped before checking.
     */
    public static String sanitizeUrl(String url) {
        if (url == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c > 0x20 && c != 0x7f) sb.append(c);
        }
        String compact = sb.toString().toLowerCase(Locale.ROOT);
        if (compact.startsWith("javascript:") || compact.startsWith("vbscript:")) return BLOCKED_URL;
        if (compact.startsWith("data:") && !SAFE_DATA_IMAGE.matcher(compact).find()) return BLOCKED_URL;
        return url;
    }

    protected static String _renderAttr(String name, Object val) {
        if (val == null || "html".equals(name)) return "";
        String attr = "className".equals(name) ? "class" : ("htmlFor".equals(name) ? "for" : name);
        if (attr == null || !ATTR_NAME.matcher(attr).matches()) return "";
        String lowerName = attr.toLowerCase(Locale.ROOT);
        // Expression values never become inline handlers or iframe documents (the compiler refuses these too)
        if (lowerName.startsWith("on") || lowerName.equals("srcdoc")) return "";
        if (BOOL_ATTRS.contains(attr.toLowerCase(Locale.ROOT))) {
            return truthy(val) ? (" " + attr) : "";
        }
        if (val instanceof Boolean) {
            return ((Boolean) val).booleanValue() ? (" " + attr + "=\"true\"") : "";
        }
        if ("style".equals(attr) && val instanceof Map<?, ?>) {
            Map<?, ?> m = (Map<?, ?>) val;
            List<String> parts = new ArrayList<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getValue() == null) continue;
                String k = String.valueOf(e.getKey()).replaceAll("([A-Z])", "-$1").toLowerCase(Locale.ROOT);
                parts.add(k + ": " + e.getValue());
            }
            return parts.isEmpty() ? "" : (" style=\"" + _attrEsc(String.join("; ", parts)) + "\"");
        }
        if (URL_ATTRS.contains(attr.toLowerCase(Locale.ROOT))) {
            return " " + attr + "=\"" + _attrEsc(sanitizeUrl(String.valueOf(val))) + "\"";
        }
        return " " + attr + "=\"" + _attrEsc(val) + "\"";
    }

    @SuppressWarnings("unchecked")
    protected static <T> T _prop(Map<String, Object> props, String name, T defVal, Class<?> target) {
        if (props == null || !props.containsKey(name)) return defVal;
        Object raw = props.get(name);
        try {
            return (T) ServerRegistry.coerce(raw, target, name);
        } catch (dev.lyn.LynErrors.HttpError e) {
            // Props come from the app's own templates: keep the lenient string conversion they always had
            if (target == String.class) return (T) String.valueOf(raw);
            throw e;
        }
    }

    protected static Map<String, Object> _mapOf(Object... kv) {
        return Java8.linkedMap(kv);
    }

    @SuppressWarnings("unchecked")
    protected static <T> T _contextGet(String key, T defVal) {
        ComponentContext ctx = ComponentContext.current();
        if (ctx == null) return defVal;
        if (!ctx.contextStore().has(key)) ctx.contextStore().set(key, defVal);
        return (T) ctx.contextStore().get(key, defVal);
    }

    protected static Map<String, Object> _liveSpec(String channel, String rpc, List<Object> args) {
        ComponentContext ctx = ComponentContext.current();
        long cur = ctx != null ? ctx.liveHub().cursor() : LiveHub.global().cursor();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("channels", Java8.listOf(channel));
        m.put("rpc", rpc);
        m.put("args", args != null ? args : Collections.emptyList());
        m.put("cursor", cur);
        return m;
    }

    // --- Idiomatic Stdlib Helpers (mirroring runtime/java.js `__pe.jv.*` 1:1!) ---

    protected static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean) return ((Boolean) v).booleanValue();
        if (v instanceof Number) return ((Number) v).doubleValue() != 0.0;
        if (v instanceof String) return !((String) v).isEmpty();
        return true;
    }

    protected static String str(Object v) { return v == null ? "" : String.valueOf(v); }

    protected static double num(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return Double.parseDouble(str(v).trim()); } catch (Exception e) { return 0.0; }
    }

    protected static boolean eq(Object a, Object b) {
        if (Objects.equals(a, b)) return true;
        return a != null && b != null && String.valueOf(a).equals(String.valueOf(b));
    }

    protected static boolean ne(Object a, Object b) { return !eq(a, b); }

    protected static Object get(Object obj, Object key) { return get(obj, key, null); }

    protected static Object get(Object obj, Object key, Object fallback) {
        if (obj == null) return fallback;
        if (obj instanceof Map<?, ?>) {
            Map<?, ?> m = (Map<?, ?>) obj;
            Object v = m.get(key);
            if (v == null && key != null) v = m.get(String.valueOf(key));
            return v != null ? v : fallback;
        }
        if (obj instanceof List<?> && key instanceof Number) {
            List<?> l = (List<?>) obj;
            int idx = ((Number) key).intValue();
            return (idx >= 0 && idx < l.size()) ? l.get(idx) : fallback;
        }
        return fallback;
    }

    protected static int size(Object v) {
        if (v instanceof Collection<?>) return ((Collection<?>) v).size();
        if (v instanceof Map<?, ?>) return ((Map<?, ?>) v).size();
        if (v instanceof String) return ((String) v).length();
        return 0;
    }

    protected static int len(Object v) { return size(v); }
    protected static boolean isEmpty(Object v) { return size(v) == 0; }
    protected static String upper(Object s) { return str(s).toUpperCase(Locale.ROOT); }
    protected static String lower(Object s) { return str(s).toLowerCase(Locale.ROOT); }
    protected static String trim(Object s) { return str(s).trim(); }

    protected static boolean contains(Object haystack, Object needle) {
        if (haystack instanceof Collection<?>) return ((Collection<?>) haystack).contains(needle);
        return str(haystack).contains(str(needle));
    }

    protected static String join(String sep, Collection<?> items) {
        List<String> parts = new ArrayList<>();
        if (items != null) for (Object x : items) parts.add(str(x));
        return String.join(sep, parts);
    }

    protected static <T, R> List<R> map(Collection<T> list, Function<T, R> fn) {
        if (list == null) return Collections.emptyList();
        List<R> out = new ArrayList<>(list.size());
        for (T item : list) out.add(fn.apply(item));
        return out;
    }

    protected static <T> List<T> filter(Collection<T> list, Predicate<T> pred) {
        if (list == null) return Collections.emptyList();
        List<T> out = new ArrayList<>();
        for (T item : list) if (pred.test(item)) out.add(item);
        return out;
    }

    protected static <T> T find(Collection<T> list, Predicate<T> pred) {
        if (list == null) return null;
        for (T item : list) if (pred.test(item)) return item;
        return null;
    }

    protected static <T> boolean any(Collection<T> list, Predicate<T> pred) {
        return find(list, pred) != null;
    }

    protected static <T> int count(Collection<T> list, Predicate<T> pred) {
        return filter(list, pred).size();
    }

    protected static <T> List<T> concat(Collection<T> list, T item) {
        List<T> out = new ArrayList<>(list != null ? list : Collections.<T>emptyList());
        out.add(item);
        return out;
    }

    // --- Framework & Full-Stack Battery Helpers ---

    protected static int zIndex(String layer) { return ZIndex.layer(layer, 0); }
    protected static int zIndex(String layer, int offset) { return ZIndex.layer(layer, offset); }
    protected static int zIndexNext(String layer) { return ZIndex.next(layer); }
    protected static void zIndexRelease(String layer, int val) { ZIndex.release(layer, val); }

    protected static LiveHub.Event liveNotify(String channel) { return liveNotify(channel, null); }
    protected static LiveHub.Event liveNotify(String channel, Object payload) {
        ComponentContext ctx = ComponentContext.current();
        LiveHub hub = ctx != null ? ctx.liveHub() : LiveHub.global();
        return hub.notify(channel, payload);
    }

    protected static void navigate(String url) {}
    protected static void navigate(String url, Map<String, Object> opts) {}

    protected static String env(String key, String defVal) { return LynEnv.get(key, defVal); }
    protected static String dispatchJob(String name, Map<String, Object> payload) { return LynQueue.dispatch(name, payload); }
    protected static Map<String, Object> jobProgress(String id) { return LynQueue.progress(id); }
    protected static void emitEvent(String name, Map<String, Object> payload) { LynEvents.emit(name, payload); }

    protected static Map<String, Object> validate(Map<String, Object> data, Map<String, String> rules) {
        Map<String, Object> errors = new LinkedHashMap<>();
        Map<String, Object> clean = new LinkedHashMap<>();
        Map<String, Object> input = data != null ? data : Collections.<String, Object>emptyMap();

        for (Map.Entry<String, String> entry : rules.entrySet()) {
            String field = entry.getKey();
            Object val = input.get(field);
            String sVal = val == null ? "" : String.valueOf(val);
            boolean present = val != null && !Java8.isBlank(sVal);

            for (String chk : entry.getValue().split("\\|")) {
                if ("required".equals(chk) && !present) {
                    errors.put(field, field + " is required");
                    break;
                }
                if (!present) continue;
                if (chk.startsWith("min:")) {
                    int n = Integer.parseInt(chk.substring(4));
                    if (sVal.length() < n) { errors.put(field, field + " must be at least " + n + " characters"); break; }
                } else if (chk.startsWith("max:")) {
                    int n = Integer.parseInt(chk.substring(4));
                    if (sVal.length() > n) { errors.put(field, field + " must be at most " + n + " characters"); break; }
                } else if ("email".equals(chk) && !sVal.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
                    errors.put(field, field + " must be a valid email"); break;
                } else if ("int".equals(chk) && !sVal.matches("^-?\\d+$")) {
                    errors.put(field, field + " must be an integer"); break;
                } else if (chk.startsWith("in:")) {
                    Set<String> allowed = new HashSet<>(Arrays.asList(chk.substring(3).split(",")));
                    if (!allowed.contains(sVal)) { errors.put(field, field + " must be one of: " + chk.substring(3)); break; }
                }
            }
            if (input.containsKey(field)) clean.put(field, val);
        }
        if (!errors.isEmpty()) throw new ValidationError("Validation failed", errors);
        return clean;
    }
}
