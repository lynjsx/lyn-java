package dev.lyn.mail;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Zero-dependency Mailer supporting ArrayDriver, LogDriver, TCP SmtpDriver, and HTML component emails (Java 8+). */
public final class LynMail {
    public static final class Message {
        private final String to, from, subject, html, text;

        public Message(String to, String from, String subject, String html, String text) {
            this.to = to; this.from = from; this.subject = subject; this.html = html; this.text = text;
        }
        public String to() { return to; }
        public String from() { return from; }
        public String subject() { return subject; }
        public String html() { return html; }
        public String text() { return text; }
    }

    public interface Driver {
        void deliver(Message msg);
    }

    public static final class ArrayDriver implements Driver {
        private final List<Message> sent = Collections.synchronizedList(new ArrayList<Message>());
        @Override public void deliver(Message msg) { sent.add(msg); }
        public List<Message> sent() { return Collections.unmodifiableList(new ArrayList<Message>(sent)); }
        public void clear() { sent.clear(); }
    }

    public static final class LogDriver implements Driver {
        private final PrintStream out;
        public LogDriver() { this(System.out); }
        public LogDriver(PrintStream out) { this.out = out; }
        @Override public void deliver(Message msg) {
            out.println("[LynMail] " + dev.lyn.util.LogText.line("To: " + msg.to() + " | From: " + msg.from() + " | Subject: " + msg.subject()));
        }
    }

    public static final class SmtpDriver implements Driver {
        public enum Tls { NONE, STARTTLS, IMPLICIT }

        private final String host, domain;
        private final int port;
        private Tls tls = Tls.NONE;
        private String user, password;
        private javax.net.ssl.SSLSocketFactory sslFactory;

        public SmtpDriver(String host, int port, String domain) {
            this.host = host;
            this.port = port;
            this.domain = domain == null ? "localhost" : domain;
        }

        /** Upgrade with STARTTLS (port 587). A server that doesn't offer it is an error, never a plaintext fallback. */
        public SmtpDriver startTls() { this.tls = Tls.STARTTLS; return this; }

        /** TLS from the first byte (SMTPS, port 465). */
        public SmtpDriver implicitTls() { this.tls = Tls.IMPLICIT; return this; }

        /** AUTH PLAIN credentials: only ever sent over TLS, or to a loopback relay. */
        public SmtpDriver auth(String user, String password) { this.user = user; this.password = password; return this; }

        /** Custom trust (a private CA); the default is the JDK trust store. Hostname verification always applies. */
        public SmtpDriver sslSocketFactory(javax.net.ssl.SSLSocketFactory f) { this.sslFactory = f; return this; }

        private Socket wrapTls(Socket plain) throws IOException {
            javax.net.ssl.SSLSocketFactory f = sslFactory != null ? sslFactory : (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();
            javax.net.ssl.SSLSocket ssl = (javax.net.ssl.SSLSocket) f.createSocket(plain, host, port, true);
            javax.net.ssl.SSLParameters params = ssl.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS"); // verify the certificate is for this host name
            ssl.setSSLParameters(params);
            ssl.startHandshake();
            return ssl;
        }

        @Override
        public void deliver(Message msg) {
            checkAddress("from", msg.from());
            checkAddress("to", msg.to());
            checkHeader("subject", msg.subject());
            Socket sock = new Socket();
            try {
                sock.connect(new java.net.InetSocketAddress(host, port), 10_000);
                sock.setSoTimeout(30_000);
                boolean secure = false;
                if (tls == Tls.IMPLICIT) { sock = wrapTls(sock); secure = true; }
                BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = sock.getOutputStream();
                expect(in, "220");
                List<String> ehlo = cmdLines(out, in, "EHLO " + domain, "250");
                if (tls == Tls.STARTTLS) {
                    if (!offers(ehlo, "STARTTLS")) throw new IOException("SMTP server " + host + " does not offer STARTTLS");
                    cmd(out, in, "STARTTLS", "220");
                    sock = wrapTls(sock);
                    secure = true;
                    in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                    out = sock.getOutputStream();
                    cmdLines(out, in, "EHLO " + domain, "250"); // capabilities change after the upgrade
                }
                if (user != null) {
                    if (!secure && !isLoopbackHost(host)) {
                        throw new IOException("Refusing to send SMTP credentials to " + host + " without TLS (use startTls() or implicitTls())");
                    }
                    String plain = "\0" + user + "\0" + (password == null ? "" : password);
                    cmd(out, in, "AUTH PLAIN " + Base64.getEncoder().encodeToString(plain.getBytes(StandardCharsets.UTF_8)), "235");
                }
                cmd(out, in, "MAIL FROM:<" + envelope(msg.from()) + ">", "250");
                cmd(out, in, "RCPT TO:<" + envelope(msg.to()) + ">", "250");
                cmd(out, in, "DATA", "354");
                String ct = msg.html() != null ? "text/html; charset=utf-8" : "text/plain; charset=utf-8";
                String body = msg.html() != null ? msg.html() : (msg.text() == null ? "" : msg.text());
                String mime = "From: " + msg.from() + "\r\nTo: " + msg.to() + "\r\nSubject: " + encodeSubject(msg.subject())
                    + "\r\nMIME-Version: 1.0\r\nContent-Type: " + ct + "\r\n\r\n" + dotStuff(body) + "\r\n.\r\n";
                out.write(mime.getBytes(StandardCharsets.UTF_8));
                out.flush();
                expect(in, "250");
                cmd(out, in, "QUIT", "221");
            } catch (IOException e) {
                throw new RuntimeException("SMTP delivery failed: " + e.getMessage(), e);
            } finally {
                try { sock.close(); } catch (IOException ignored) {}
            }
        }

        private static boolean offers(List<String> ehlo, String ext) {
            for (String l : ehlo) {
                String t = l.length() > 4 ? l.substring(4).trim().toUpperCase(Locale.ROOT) : "";
                if (t.equals(ext) || t.startsWith(ext + " ")) return true;
            }
            return false;
        }

        private static boolean isLoopbackHost(String h) {
            String a = h == null ? "" : h.trim().toLowerCase(Locale.ROOT);
            return a.equals("localhost") || a.startsWith("127.") || a.equals("::1") || a.equals("[::1]");
        }

        private static List<String> cmdLines(OutputStream out, BufferedReader in, String line, String code) throws IOException {
            out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            List<String> lines = new ArrayList<>();
            String l;
            while ((l = in.readLine()) != null) {
                if (!l.startsWith(code)) throw new IOException("SMTP error: " + l);
                lines.add(l);
                if (l.length() < 4 || l.charAt(3) == ' ') return lines;
            }
            throw new IOException("SMTP connection closed unexpectedly");
        }

        /** CRLF line endings everywhere and RFC 5321 §4.5.2 dot-stuffing: a body line can never end DATA early. */
        static String dotStuff(String body) {
            String normalized = body.replace("\r\n", "\n").replace('\r', '\n');
            StringBuilder sb = new StringBuilder(normalized.length() + 16);
            for (String line : normalized.split("\n", -1)) {
                if (sb.length() > 0) sb.append("\r\n");
                if (line.startsWith(".")) sb.append('.');
                sb.append(line);
            }
            return sb.toString();
        }

        /** RFC 2047 B-encoding for non-ASCII subjects. */
        static String encodeSubject(String subject) {
            String s = subject == null ? "" : subject;
            for (int i = 0; i < s.length(); i++) {
                if (s.charAt(i) > 0x7e) {
                    return "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)) + "?=";
                }
            }
            return s;
        }

        private static void cmd(OutputStream out, BufferedReader in, String line, String code) throws IOException {
            out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            expect(in, code);
        }

        private static void expect(BufferedReader in, String code) throws IOException {
            String line;
            while ((line = in.readLine()) != null) {
                if (!line.startsWith(code)) throw new IOException("SMTP error: " + line);
                if (line.length() >= 4 && line.charAt(3) == ' ') return;
            }
            throw new IOException("SMTP connection closed unexpectedly");
        }
    }

    private static volatile Driver DRIVER = new ArrayDriver();
    private static volatile String DEFAULT_FROM = "noreply@localhost";

    private LynMail() {}

    /** Header values must not contain CR/LF/NUL (header and SMTP command injection). */
    static void checkHeader(String field, String value) {
        if (value == null) return;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\0') {
                throw new IllegalArgumentException("Mail " + field + " must not contain line breaks");
            }
        }
    }

    private static final java.util.regex.Pattern BARE_ADDR = java.util.regex.Pattern.compile("[^\\s<>@\",;]+@[^\\s<>@\",;]+");
    private static final java.util.regex.Pattern NAMED_ADDR = java.util.regex.Pattern.compile("[^<>\\r\\n]*<([^\\s<>@\",;]+@[^\\s<>@\",;]+)>");

    /** One address, bare ("a@b.c") or with a display name ("App <a@b.c>"); no line breaks or extra brackets. */
    static void checkAddress(String field, String addr) {
        if (addr == null || addr.trim().isEmpty()) throw new IllegalArgumentException("Mail " + field + " address is required");
        checkHeader(field, addr);
        String a = addr.trim();
        if (!BARE_ADDR.matcher(a).matches() && !(NAMED_ADDR.matcher(a).matches() && isOneName(a.substring(0, a.lastIndexOf('<'))))) {
            throw new IllegalArgumentException("Invalid mail " + field + " address");
        }
    }

    /** "x@evil.example, Ann <ann@app.example>" is two recipients: a ',' or ';' in a name must be inside quotes. */
    private static boolean isOneName(String name) {
        boolean quoted = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (quoted && c == '\\') i++;
            else if (c == '"') quoted = !quoted;
            else if (!quoted && (c == ',' || c == ';')) return false;
        }
        return !quoted;
    }

    /** The bare address for the SMTP envelope (MAIL FROM / RCPT TO). */
    static String envelope(String addr) {
        String a = addr.trim();
        java.util.regex.Matcher m = NAMED_ADDR.matcher(a);
        return m.matches() ? m.group(1) : a;
    }

    public static Driver driver() { return DRIVER; }
    public static void use(Driver d) { DRIVER = d; }
    public static void defaultFrom(String from) { DEFAULT_FROM = from; }
    public static void reset() { DRIVER = new ArrayDriver(); DEFAULT_FROM = "noreply@localhost"; }

    public static Message deliver(String to, String subject, String html, String text) {
        return deliver(to, DEFAULT_FROM, subject, html, text);
    }

    public static Message deliver(String to, String from, String subject, String html, String text) {
        String useFrom = from != null ? from : DEFAULT_FROM;
        checkAddress("to", to);
        checkAddress("from", useFrom);
        checkHeader("subject", subject);
        Message m = new Message(to, useFrom, subject, html, text);
        DRIVER.deliver(m);
        return m;
    }
}
