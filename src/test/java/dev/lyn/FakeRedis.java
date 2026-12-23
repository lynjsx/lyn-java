package dev.lyn;

import dev.lyn.util.Java8;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * As much of a Redis server as LynCache.RedisStore uses. It doesn't run Lua: it does itself what the store's two scripts
 * say. CI runs the same tests against a real server too (LYN_TEST_REDIS).
 */
public final class FakeRedis implements Closeable {
    public final Map<String, String> values = Collections.synchronizedMap(new TreeMap<String, String>());
    public final Map<String, Long> seconds = Collections.synchronizedMap(new HashMap<String, Long>());
    /** Commands that are answered with an error. */
    public final Set<String> failing = Collections.synchronizedSet(new HashSet<String>());
    public final int port;
    private volatile ServerSocket server;

    public FakeRedis() throws IOException { this(0); }

    public FakeRedis(int port) throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port));
        this.port = server.getLocalPort();
        ServerSocket mine = server;
        Thread t = new Thread(() -> {
            while (!mine.isClosed()) {
                try (Socket s = mine.accept()) {
                    if (mine.isClosed()) break; // (on Linux a connection can still come through while close() is at work)
                    s.setSoTimeout(3000);
                    BufferedInputStream in = new BufferedInputStream(s.getInputStream());
                    for (List<String> cmd; (cmd = command(in)) != null; s.getOutputStream().flush()) s.getOutputStream().write(answer(cmd).getBytes(StandardCharsets.UTF_8));
                } catch (IOException next) { /* the client went away, or this one closed */ }
            }
        }, "fake-redis");
        t.setDaemon(true);
        t.start();
    }

    @Override public void close() throws IOException { server.close(); }

    private static List<String> command(InputStream in) throws IOException {
        String first = line(in);
        if (first.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        for (int n = Integer.parseInt(first.substring(1)); n > 0; n--) {
            out.add(new String(Java8.readNBytes(in, Integer.parseInt(line(in).substring(1))), StandardCharsets.UTF_8));
            line(in);
        }
        return out;
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) if (c != '\r') b.append((char) c);
        return b.toString();
    }

    private static String bulk(String s) { return s == null ? "$-1\r\n" : "$" + s.getBytes(StandardCharsets.UTF_8).length + "\r\n" + s + "\r\n"; }

    private void put(String key, String value, Long ttl) {
        values.put(key, value);
        if (ttl == null) seconds.remove(key); else seconds.put(key, ttl);
    }

    private synchronized String answer(List<String> c) {
        String op = c.get(0).toUpperCase(Locale.ROOT);
        if (failing.contains(op)) return "-ERR " + op + " fails\r\n";
        switch (op) {
            case "AUTH": return "+OK\r\n";
            case "GET": return bulk(values.get(c.get(1)));
            case "SETEX": put(c.get(1), c.get(3), Long.parseLong(c.get(2))); return "+OK\r\n";
            case "SET":
                if (c.contains("NX") && values.containsKey(c.get(1))) return "$-1\r\n";
                put(c.get(1), c.get(2), c.contains("EX") ? Long.parseLong(c.get(c.size() - 1)) : null);
                return "+OK\r\n";
            case "INCRBY":
                values.merge(c.get(1), c.get(2), (a, b) -> String.valueOf(Long.parseLong(a) + Long.parseLong(b)));
                return ":" + values.get(c.get(1)) + "\r\n";
            case "EXPIRE": seconds.put(c.get(1), Long.parseLong(c.get(2))); return ":1\r\n";
            case "DEL": seconds.remove(c.get(1)); return values.remove(c.get(1)) == null ? ":0\r\n" : ":1\r\n";
            case "STRLEN": return ":" + (values.containsKey(c.get(1)) ? values.get(c.get(1)).getBytes(StandardCharsets.UTF_8).length : 0) + "\r\n";
            case "TTL": return ":" + (!values.containsKey(c.get(1)) ? -2 : seconds.containsKey(c.get(1)) ? seconds.get(c.get(1)) : -1) + "\r\n";
            case "FLUSHALL": values.clear(); seconds.clear(); return "+OK\r\n";
            case "SCAN": {
                // Two pages, and the pattern read as Redis does: a backslash makes the next character an ordinary one
                java.util.regex.Pattern like = java.util.regex.Pattern.compile(glob(c.get(3)), java.util.regex.Pattern.DOTALL);
                List<String> found = new ArrayList<>();
                for (String k : values.keySet()) if (like.matcher(k).matches()) found.add(k);
                int half = found.size() / 2;
                List<String> page = c.get(1).equals("0") ? found.subList(0, half) : found.subList(Math.min(half, found.size()), found.size());
                StringBuilder b = new StringBuilder("*2\r\n" + bulk(c.get(1).equals("0") ? "7" : "0") + "*" + page.size() + "\r\n");
                for (String k : page) b.append(bulk(k));
                return b.toString();
            }
            case "EVAL": {
                String key = c.get(3);
                if (c.size() == 5) return c.get(4).equals(values.get(key)) ? answer(Arrays.asList("DEL", key)) : ":0\r\n";
                long prev = values.containsKey(key) ? Long.parseLong(values.get(key)) : 0, n = Math.max(prev + 1, Long.parseLong(c.get(4)));
                put(c.get(5) + n, "{\"prev\":" + prev + "," + c.get(7), Long.parseLong(c.get(6)));
                put(key, String.valueOf(n), null);
                return bulk(String.valueOf(n));
            }
            default: return "-ERR unknown command '" + op + "'\r\n";
        }
    }

    private static String glob(String pattern) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '*') b.append(".*");
            else if (c == '?') b.append('.');
            else if (c == '[') b.append('[');
            else if (c == ']') b.append(']');
            else b.append(java.util.regex.Pattern.quote(String.valueOf(c == '\\' && i + 1 < pattern.length() ? pattern.charAt(++i) : c)));
        }
        return b.toString();
    }
}
