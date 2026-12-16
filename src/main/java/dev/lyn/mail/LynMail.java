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
            out.println("[LynMail] To: " + msg.to() + " | From: " + msg.from() + " | Subject: " + msg.subject());
        }
    }

    public static final class SmtpDriver implements Driver {
        private final String host, domain;
        private final int port;

        public SmtpDriver(String host, int port, String domain) {
            this.host = host;
            this.port = port;
            this.domain = domain == null ? "localhost" : domain;
        }

        @Override
        public void deliver(Message msg) {
            try (Socket sock = new Socket()) {
                sock.connect(new java.net.InetSocketAddress(host, port), 10_000);
                sock.setSoTimeout(30_000);
                BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = sock.getOutputStream();
                expect(in, "220");
                cmd(out, in, "EHLO " + domain, "250");
                checkAddress("from", msg.from());
                checkAddress("to", msg.to());
                checkHeader("subject", msg.subject());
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
            }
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
        if (!BARE_ADDR.matcher(a).matches() && !NAMED_ADDR.matcher(a).matches()) {
            throw new IllegalArgumentException("Invalid mail " + field + " address");
        }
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
