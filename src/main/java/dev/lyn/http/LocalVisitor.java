package dev.lyn.http;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.*;
import java.util.regex.*;

/**
 * Whether a request comes from this computer, for what only the developer may use: Lyn Studio, hot reload, the Admin
 * Console without a sign-in and its quick sign-in.
 *
 * <p>A connection from 127.0.0.1 isn't enough: a tunnel (ngrok, cloudflared) or a reverse proxy runs on this computer
 * too, and connects from 127.0.0.1 for a visitor anywhere. Most say who they connect for in a header, so every address
 * in such a header has to be this computer's as well. Headers can only make a visitor less local: one who connects from
 * elsewhere and sends {@code X-Forwarded-For: 127.0.0.1} stays remote.
 *
 * <p>What passes on no address can't be told from a browser here: raw TCP ({@code ssh -R}, {@code ngrok tcp}), and
 * a proxy that isn't set to send X-Forwarded-For, such as nginx with only {@code proxy_pass}.
 */
public final class LocalVisitor {
    /** Headers in which proxies name the visitor's address, in the order a refusal names them. */
    private static final List<String> ADDRESS_HEADERS = Arrays.asList("x-forwarded-for", "x-real-ip", "cf-connecting-ip",
        "true-client-ip", "x-client-ip", "x-cluster-client-ip", "fly-client-ip");
    /** Also names that end like these: X-Original-Forwarded-For, Fastly-Client-IP. */
    private static final Pattern NAMES_AN_ADDRESS = Pattern.compile("(?:.*-)?(?:forwarded-for|real-ip|connecting-ip|client-ip)");
    /** The for= values of a Forwarded header (RFC 7239), each up to the next separator: what follows an address belongs to it. */
    private static final Pattern FORWARDED_FOR = Pattern.compile("(?:\\A|[;,])\\s*for\\s*=\\s*((?:\"[^\"]*\")?[^;,]*)", Pattern.CASE_INSENSITIVE);
    /** 192.0.2.1:4711, [2001:db8::1]:4711 or localhost, the port optional. */
    private static final Pattern WITH_PORT = Pattern.compile("(?:\\[([^\\[\\]]+)\\]|([^:\\[\\]]+))(?::\\d+)?");
    private static final String BYTE = "(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern IPV4 = Pattern.compile(BYTE + "(?:\\." + BYTE + "){3}");

    private LocalVisitor() {}

    /** Starts from the address that connected ({@link LynRequest#remoteAddr}), never from one a trusted proxy named. */
    public static boolean isLocal(LynRequest req) { return isLoopback(req.remoteAddr) && remoteHeader(req.headers) == null; }

    /** The first header that says the request was made for someone elsewhere, as "name: value", or null. */
    static String remoteHeader(Map<String, String> headers) {
        String found = null;
        int foundAt = Integer.MAX_VALUE;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            String value = e.getValue() == null ? "" : e.getValue().trim();
            if (value.isEmpty()) continue;
            // Every spelling counts (X_Forwarded_For, X.Real.IP): servers and gateways exist that read them as one
            String name = e.getKey().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "-");
            int at = ADDRESS_HEADERS.contains(name) ? ADDRESS_HEADERS.indexOf(name) : ADDRESS_HEADERS.size();
            if (at < foundAt && namesSomeoneElse(name, value, headers.get("host"))) {
                found = name + ": " + (value.length() > 100 ? value.substring(0, 100) : value);
                foundAt = at;
            }
        }
        return found;
    }

    private static boolean namesSomeoneElse(String name, String value, String host) {
        if (name.equals("forwarded")) {
            for (Matcher m = FORWARDED_FOR.matcher(value); m.find(); ) if (!isLocalHop(m.group(1))) return true;
        } else if (name.equals("x-forwarded-host")) {
            // A tunnel that asks for localhost here tells the name the visitor used
            for (String other : value.split(",")) {
                String n = other.replace("\"", "").trim();
                if (!n.isEmpty() && !isLocalHost(n) && !hostName(n).equals(hostName(host))) return true;
            }
        } else if (NAMES_AN_ADDRESS.matcher(name).matches()) {
            for (String hop : value.split(",")) if (!isLocalHop(hop)) return true;
        }
        return false;
    }

    /**
     * Whether one hop is this computer: an address, maybe with a port, maybe in quotes. Anything else ("unknown", two
     * addresses) is remote: a quote the visitor left open can swallow what the proxy added.
     */
    private static boolean isLocalHop(String hop) {
        String h = hop.trim();
        if (h.length() > 1 && h.startsWith("\"") && h.endsWith("\"")) h = h.substring(1, h.length() - 1).trim();
        if (h.isEmpty()) return true;
        Matcher m = WITH_PORT.matcher(h);
        InetAddress address = parse(!m.matches() ? h : m.group(1) != null ? m.group(1) : m.group(2));
        return address != null && address.isLoopbackAddress();
    }

    /** Whether an address is this computer's: 127.0.0.0/8 or ::1, also written [::1] or ::ffff:127.0.0.1. */
    public static boolean isLoopback(String address) {
        if (address == null) return false;
        String a = address.trim().toLowerCase(Locale.ROOT);
        if (a.startsWith("[") && a.endsWith("]")) a = a.substring(1, a.length() - 1);
        InetAddress parsed = parse(a);
        return a.equals("localhost") || (parsed != null && parsed.isLoopbackAddress());
    }

    /** An IP address as it is written in full (no 127.1, octal, hex, /8 or %zone), or null. Never asks DNS. */
    private static InetAddress parse(String a) {
        boolean v4 = IPV4.matcher(a).matches();
        if (!v4 && (!a.matches("[0-9A-Fa-f:]*:[0-9A-Fa-f.]*") || (a.indexOf('.') >= 0 && !IPV4.matcher(a.substring(a.lastIndexOf(':') + 1)).matches()))) return null;
        try {
            return InetAddress.getByName(v4 ? a : "[" + a + "]"); // in brackets nothing but an IPv6 address is accepted
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** Whether a Host header names this computer: localhost, *.localhost, 127.0.0.1 or [::1], with any port. */
    public static boolean isLocalHost(String host) {
        String name = hostName(host);
        return name.matches("[a-z0-9._-]+\\.localhost") || isLoopback(name); // ("localhost" too)
    }

    /** The name in a Host header, in lower case, without its port, IPv6 brackets or the dot at the end. */
    static String hostName(String host) {
        String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        Matcher m = WITH_PORT.matcher(h);
        if (m.matches()) h = m.group(1) != null ? m.group(1) : m.group(2);
        return h.endsWith(".") ? h.substring(0, h.length() - 1) : h;
    }

    /** For a refusal: which header told, when one did. Otherwise nothing. */
    public static String reason(LynRequest req) {
        String header = remoteHeader(req.headers);
        return header == null ? "" : ". This request is from another computer, or came through a proxy or tunnel (" + header
            + "): open it at localhost, on the port lynj serve shows";
    }
}
