package dev.lyn.studio;

import dev.lyn.env.LynEnv;
import dev.lyn.util.Java8;

import java.net.URLEncoder;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Takes secrets out of what Lyn Studio and the Admin Console show or keep of an error: a driver's message can repeat the
 * address it was given, password included. It is the one place that does so.
 */
public final class Mask {
    /** Stands where a secret was. */
    public static final String TEXT = "••••••••";

    private static final int MESSAGE = 1000;
    /** More of a message than this isn't even looked at. */
    private static final int MESSAGE_BYTES = 64 << 10;

    private static final Pattern SECRET_NAME = Pattern.compile(
        "SECRET|TOKEN|PASS|PWD|KEY|CREDENTIAL|AUTH|PRIVATE|DSN|DATABASE_URL|SALT|SIGN|COOKIE|SESSION|CERT", Pattern.CASE_INSENSITIVE);
    private static final Pattern PASSWORD = Pattern.compile("(?i)\\b(password|passwd|pwd)(\\s*+=\\s*+)(?:\"[^\"]*+\"?|'[^']*+'?|[^\\s;,&)]++)");

    private Mask() {}

    /** Whether a setting of this name holds a secret. */
    public static boolean isSecretName(String name) { return SECRET_NAME.matcher(name).find(); }

    /** An error's message for a developer, without its secrets, at most 1,000 characters; its class when it has none. */
    public static String message(Throwable e) {
        String m = e.getMessage();
        return message(m == null || Java8.isBlank(m) ? e.getClass().getName() : m);
    }

    /** What {@link #secrets} leaves of an error's message, at most 1,000 characters of it. */
    public static String message(String message) {
        return cut(secrets(start(message == null ? "" : message, MESSAGE_BYTES)), MESSAGE);
    }

    /**
     * The text without the user and password of an address (up to the last @ of the word: S3cr/et@1 is a password
     * somebody has), the values of {@code password=} and the like, and the values of the secret settings of .env.
     */
    public static String secrets(String text) {
        if (text == null || text.isEmpty()) return text;
        for (String value : secretValues()) if (text.contains(value)) text = text.replace(value, TEXT);
        if (text.indexOf('@') >= 0) text = addresses(text);
        return PASSWORD.matcher(text).replaceAll("$1$2" + TEXT);
    }

    /** The values of .env's secret settings, as they are and as they stand in an address, the longest first. */
    private static List<String> secretValues() {
        Set<String> values = new TreeSet<>(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
        for (String name : LynEnv.allLoaded().keySet()) {
            String value = isSecretName(name) ? LynEnv.loadedFromFile(name) : null;
            if (value == null || value.length() < 4) continue; // (a shorter one is in every text)
            values.add(value);
            try {
                String encoded = URLEncoder.encode(value, "UTF-8");
                values.add(encoded);
                values.add(encoded.replace("+", "%20"));
            } catch (java.io.UnsupportedEncodingException e) {
                throw new IllegalStateException(e);
            }
        }
        return new ArrayList<>(values);
    }

    private static String addresses(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int n = text.length();
        for (int i = 0; i < n; ) {
            int from = i;
            boolean space = Character.isWhitespace(text.charAt(i));
            while (i < n && Character.isWhitespace(text.charAt(i)) == space) i++;
            out.append(space ? text.substring(from, i) : address(text.substring(from, i)));
        }
        return out.toString();
    }

    private static String address(String word) {
        int at = word.lastIndexOf('@');
        if (at < 1) return word;
        int scheme = word.lastIndexOf("://", at - 3) < 0 ? -1 : word.indexOf("://");
        if (scheme >= 0) return word.substring(0, scheme + 3) + TEXT + word.substring(at);
        // Without a scheme too, app:secret@localhost: from the first colon with something behind it, not the one of {"to":"ann@example.com"}
        for (int colon = word.indexOf(':'); colon >= 0 && colon < at - 1; colon = word.indexOf(':', colon + 1)) {
            if (colon > 0 && word.charAt(colon - 1) == '"' && word.charAt(colon + 1) == '"') continue;
            int user = colon;
            while (user > 0 && "\"'`(<[{=,;".indexOf(word.charAt(user - 1)) < 0) user--;
            return word.substring(0, user) + TEXT + word.substring(at);
        }
        return word;
    }

    /** The start of a text of any size: at most {@code bytes} bytes of UTF-8. The rest is never looked at. */
    public static String start(String text, int bytes) {
        int end = startLength(text, bytes);
        return end == text.length() ? text : text.substring(0, end) + "…";
    }

    /** Whether {@link #start} leaves something out. */
    public static boolean isLonger(String text, int bytes) { return startLength(text, bytes) < text.length(); }

    private static int startLength(String text, int bytes) {
        int size = 0, i = 0;
        while (i < text.length()) {
            int c = text.codePointAt(i);
            size += c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (size > bytes) return i;
            i += Character.charCount(c);
        }
        return i;
    }

    /** At most {@code n} characters of a text, then … when there was more. No character is cut in half. */
    public static String cut(String text, int n) {
        if (text.length() <= n || text.codePointCount(0, text.length()) <= n) return text;
        return text.substring(0, text.offsetByCodePoints(0, n)) + "…";
    }
}
