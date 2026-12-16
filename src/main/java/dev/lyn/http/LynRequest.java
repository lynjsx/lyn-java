package dev.lyn.http;

import dev.lyn.json.LynJson;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public final class LynRequest {
    public final String method;
    public final String path;
    public final String queryString;
    public final Map<String, String> headers = new LinkedHashMap<>();
    public final byte[] rawBytes;
    public final String remoteAddr;
    public Object user;
    public Map<String, String> routeParams = new LinkedHashMap<>();
    /**
     * The client's address: the socket peer, or (when the peer is a configured trusted proxy) the address it reports
     * in X-Forwarded-For / X-Real-IP. Set by LynApp; rate limits key on it.
     */
    public String clientIp;
    /** Whether the client connected over HTTPS (the adapter says so, or a trusted proxy's X-Forwarded-Proto). */
    public boolean secure;
    /** Outcome of LynService.verifyRequest for this request (null: not checked yet), so middleware and app agree. */
    public Boolean serviceVerified;

    private static final Pattern BOUNDARY_RE = Pattern.compile("boundary=(?:\"([^\"]+)\"|([^\\s;]+))", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_RE = Pattern.compile("\\bname=\"([^\"]+)\"");
    private static final Pattern FILENAME_RE = Pattern.compile("\\bfilename=\"([^\"]*)\"");
    /** Multipart parts beyond this are ignored (the body size limit bounds memory; this bounds work). */
    public static final int MAX_MULTIPART_PARTS = 1000;

    private Map<String, String> parsedQuery;
    private Object parsedJson;
    private boolean jsonParsed;
    private Map<String, String> parsedForm;
    private Map<String, UploadedFile> parsedFiles;
    private boolean multipartParsed;

    public LynRequest(String method, String path, String queryString, Map<String, String> headers,
                      byte[] body, String remoteAddr) {
        this(method, path, queryString, headers, body, remoteAddr, null);
    }

    public LynRequest(String method, String path, String queryString, Map<String, String> headers,
                      byte[] body, String remoteAddr, Object user) {
        this.method = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        this.path = path == null || path.isEmpty() ? "/" : path;
        this.queryString = queryString == null ? "" : queryString;
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                this.headers.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
            }
        }
        this.rawBytes = body == null ? new byte[0] : body;
        this.remoteAddr = remoteAddr == null ? "127.0.0.1" : remoteAddr;
        this.user = user;
        this.clientIp = this.remoteAddr;
    }

    /** The client address rate limits and logs should use (see {@link #clientIp}). */
    public String clientIp() { return clientIp != null ? clientIp : remoteAddr; }

    public String rawBody() { return new String(rawBytes, StandardCharsets.UTF_8); }
    public String header(String name) { return headers.get(name.toLowerCase(Locale.ROOT)); }
    public String contentType() { return headers.getOrDefault("content-type", ""); }

    public Map<String, String> query() {
        if (parsedQuery == null) parsedQuery = parseUrlEncoded(queryString);
        return parsedQuery;
    }

    public String query(String key) { return query().get(key); }

    public Object json() {
        if (!jsonParsed) {
            jsonParsed = true;
            String s = rawBody().trim();
            if (!s.isEmpty()) {
                try { parsedJson = LynJson.parse(s); } catch (Exception ignored) {}
            }
        }
        return parsedJson;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> jsonMap() {
        Object v = json();
        return v instanceof Map<?, ?> ? (Map<String, Object>) v : Collections.<String, Object>emptyMap();
    }

    public Map<String, String> form() {
        if (contentType().toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
            ensureMultipart();
            return parsedForm;
        }
        if (parsedForm == null) parsedForm = parseUrlEncoded(rawBody());
        return parsedForm;
    }

    public Map<String, UploadedFile> files() {
        if (contentType().toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
            ensureMultipart();
            return parsedFiles;
        }
        return Collections.emptyMap();
    }

    public UploadedFile file(String field) { return files().get(field); }

    public Object param(String key) {
        if (routeParams.containsKey(key)) return routeParams.get(key);
        if (query().containsKey(key)) return query().get(key);
        if (contentType().toLowerCase(Locale.ROOT).contains("json")) {
            Map<String, Object> jm = jsonMap();
            if (jm.containsKey(key)) return jm.get(key);
        }
        return form().get(key);
    }

    private void ensureMultipart() {
        if (multipartParsed) return;
        multipartParsed = true;
        parsedForm = new LinkedHashMap<>();
        parsedFiles = new LinkedHashMap<>();

        Matcher bm = BOUNDARY_RE.matcher(contentType());
        if (!bm.find()) return;
        String boundary = bm.group(1) != null ? bm.group(1) : bm.group(2);
        String delim = "--" + boundary;
        String raw = new String(rawBytes, StandardCharsets.ISO_8859_1);

        String[] parts = raw.split(Pattern.quote(delim), MAX_MULTIPART_PARTS + 2);
        int limit = Math.min(parts.length, MAX_MULTIPART_PARTS + 1);
        for (int i = 1; i < limit; i++) {
            String part = parts[i];
            if (part.startsWith("--")) break;
            if (part.startsWith("\r\n")) part = part.substring(2);
            else if (part.startsWith("\n")) part = part.substring(1);
            if (part.endsWith("\r\n")) part = part.substring(0, part.length() - 2);
            else if (part.endsWith("\n")) part = part.substring(0, part.length() - 1);

            int sep = part.indexOf("\r\n\r\n");
            int sepLen = 4;
            if (sep < 0) { sep = part.indexOf("\n\n"); sepLen = 2; }
            if (sep < 0) continue;

            String hdrBlock = part.substring(0, sep);
            String bodyLatin = part.substring(sep + sepLen);
            Map<String, String> ph = new LinkedHashMap<>();
            for (String line : hdrBlock.split("\\r?\\n")) {
                int col = line.indexOf(':');
                if (col > 0) ph.put(line.substring(0, col).trim().toLowerCase(Locale.ROOT), line.substring(col + 1).trim());
            }
            String disp = ph.getOrDefault("content-disposition", "");
            Matcher nm = NAME_RE.matcher(disp);
            if (!nm.find()) continue;
            String field = nm.group(1);
            Matcher fm = FILENAME_RE.matcher(disp);
            byte[] partBytes = bodyLatin.getBytes(StandardCharsets.ISO_8859_1);
            if (fm.find()) {
                parsedFiles.put(field, new UploadedFile(
                    field, fm.group(1), ph.getOrDefault("content-type", "application/octet-stream"), partBytes
                ));
            } else {
                parsedForm.put(field, new String(partBytes, StandardCharsets.UTF_8));
            }
        }
    }

    private static Map<String, String> parseUrlEncoded(String s) {
        Map<String, String> out = new LinkedHashMap<>();
        if (s == null || s.isEmpty()) return out;
        for (String pair : s.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            out.put(urlDecode(k), urlDecode(v));
        }
        return out;
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }
}
