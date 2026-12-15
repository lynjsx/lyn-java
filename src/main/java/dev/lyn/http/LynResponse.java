package dev.lyn.http;

import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.util.*;

public final class LynResponse {
    public final int status;
    public final Map<String, String> headers = new LinkedHashMap<>();
    public final byte[] bodyBytes;

    public LynResponse(int status, Map<String, String> headers, byte[] bodyBytes) {
        this.status = status;
        if (headers != null) this.headers.putAll(headers);
        this.bodyBytes = bodyBytes == null ? new byte[0] : bodyBytes;
    }

    public static LynResponse html(String html) { return html(html, 200, Collections.<String, String>emptyMap()); }
    public static LynResponse html(String html, int status, Map<String, String> extra) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "text/html; charset=utf-8");
        if (extra != null) h.putAll(extra);
        return new LynResponse(status, h, (html == null ? "" : html).getBytes(StandardCharsets.UTF_8));
    }

    public static LynResponse json(Object data) { return json(data, 200, Collections.<String, String>emptyMap()); }
    public static LynResponse json(Object data, int status) { return json(data, status, Collections.<String, String>emptyMap()); }
    public static LynResponse json(Object data, int status, Map<String, String> extra) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json; charset=utf-8");
        if (extra != null) h.putAll(extra);
        return new LynResponse(status, h, LynJson.stringify(data).getBytes(StandardCharsets.UTF_8));
    }

    public static LynResponse text(String txt, int status) {
        return new LynResponse(status, Java8.mapOf("Content-Type", "text/plain; charset=utf-8"),
            (txt == null ? "" : txt).getBytes(StandardCharsets.UTF_8));
    }

    public static LynResponse redirect(String location, int status) {
        return new LynResponse(status, Java8.mapOf("Location", location), new byte[0]);
    }

    public String body() { return new String(bodyBytes, StandardCharsets.UTF_8); }
    public String bodyString() { return body(); }

    public String header(String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) return e.getValue();
        }
        return null;
    }
}
