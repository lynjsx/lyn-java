package dev.lyn.runtime;

import java.util.*;

/** Thread-local per-request page metadata (title, head tags, HTTP status, headers, redirect, path). */
public final class Page {
    public static final class State {
        public String title;
        public final List<String> head = new ArrayList<>();
        public int status = 200;
        public final Map<String, String> headers = new LinkedHashMap<>();
        public String redirectUrl;
        public int redirectStatus = 302;
        public String path = "/";
        public Map<String, String> query = new LinkedHashMap<>();
        public Map<String, String> params = new LinkedHashMap<>();
    }

    private static final ThreadLocal<State> CURRENT = ThreadLocal.withInitial(State::new);

    private Page() {}

    public static State reset(String title, String path, Map<String, String> query, Map<String, String> params) {
        State st = new State();
        st.title = title;
        st.path = path == null ? "/" : path;
        if (query != null) st.query.putAll(query);
        if (params != null) st.params.putAll(params);
        CURRENT.set(st);
        return st;
    }

    public static State snapshot() { return CURRENT.get(); }

    public static String title(String value) {
        if (value != null) CURRENT.get().title = value;
        return CURRENT.get().title;
    }

    public static String title() { return CURRENT.get().title; }

    public static void head(String html) {
        if (html != null && !html.isEmpty()) CURRENT.get().head.add(html);
    }

    public static void meta(String name, String content) {
        if (name == null || content == null) return;
        String n = name.replace("\"", "&quot;");
        String c = content.replace("\"", "&quot;");
        head("<meta name=\"" + n + "\" content=\"" + c + "\">");
    }

    public static int status(int code) {
        CURRENT.get().status = code;
        return code;
    }

    public static void header(String name, String value) {
        CURRENT.get().headers.put(name, value);
    }

    public static String redirect(String url) { return redirect(url, 302); }

    public static String redirect(String url, int code) {
        State s = CURRENT.get();
        s.redirectUrl = url;
        s.redirectStatus = code;
        return url;
    }

    public static String path() { return CURRENT.get().path; }
    public static String query(String key) { return CURRENT.get().query.get(key); }
    public static String param(String key) {
        State s = CURRENT.get();
        return s.params.containsKey(key) ? s.params.get(key) : s.query.get(key);
    }
}
