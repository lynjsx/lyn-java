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
            try (Socket sock = new Socket(host, port)) {
                BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = sock.getOutputStream();
                expect(in, "220");
                cmd(out, in, "EHLO " + domain, "250");
                cmd(out, in, "MAIL FROM:<" + msg.from() + ">", "250");
                cmd(out, in, "RCPT TO:<" + msg.to() + ">", "250");
                cmd(out, in, "DATA", "354");
                String ct = msg.html() != null ? "text/html; charset=utf-8" : "text/plain; charset=utf-8";
                String body = msg.html() != null ? msg.html() : (msg.text() == null ? "" : msg.text());
                String mime = "From: " + msg.from() + "\r\nTo: " + msg.to() + "\r\nSubject: " + msg.subject()
                    + "\r\nMIME-Version: 1.0\r\nContent-Type: " + ct + "\r\n\r\n" + body + "\r\n.\r\n";
                out.write(mime.getBytes(StandardCharsets.UTF_8));
                out.flush();
                expect(in, "250");
                cmd(out, in, "QUIT", "221");
            } catch (IOException e) {
                throw new RuntimeException("SMTP delivery failed: " + e.getMessage(), e);
            }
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

    public static Driver driver() { return DRIVER; }
    public static void use(Driver d) { DRIVER = d; }
    public static void defaultFrom(String from) { DEFAULT_FROM = from; }
    public static void reset() { DRIVER = new ArrayDriver(); DEFAULT_FROM = "noreply@localhost"; }

    public static Message deliver(String to, String subject, String html, String text) {
        return deliver(to, DEFAULT_FROM, subject, html, text);
    }

    public static Message deliver(String to, String from, String subject, String html, String text) {
        Message m = new Message(to, from != null ? from : DEFAULT_FROM, subject, html, text);
        DRIVER.deliver(m);
        return m;
    }
}
