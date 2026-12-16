package dev.lyn.http;

import com.sun.net.httpserver.*;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Zero-dependency HTTP/1.1 server powered by JDK's built-in com.sun.net.httpserver.HttpServer (Java 8+). */
public final class DevServer {
    private final LynApp app;
    private final String host;
    private final int port;
    private final boolean quiet;
    private HttpServer server;
    private ExecutorService executor;

    public DevServer(LynApp app, String host, int port) {
        this(app, host, port, true);
    }

    public DevServer(LynApp app, String host, int port, boolean quiet) {
        this.app = app;
        this.host = host == null ? "127.0.0.1" : host;
        this.port = port;
        this.quiet = quiet;
    }

    public DevServer start() throws IOException {
        // Bound how long a client may take to send its request (slowloris); operators can override it.
        if (System.getProperty("sun.net.httpserver.maxReqTime") == null) {
            System.setProperty("sun.net.httpserver.maxReqTime", "30");
        }
        server = HttpServer.create(new InetSocketAddress(host, port), 128);
        server.createContext("/", this::handleExchange);
        AtomicInteger seq = new AtomicInteger();
        executor = Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors()), r -> {
            Thread t = new Thread(r, "lyn-http-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(executor);
        server.start();
        if (!quiet && !LynApp.isLoopback(this.host)) {
            if (app.config().dev) {
                System.out.println("WARNING: dev mode is listening on " + this.host + " (not loopback): use --prod for public deployments.");
            }
        }
        if (!quiet) {
            System.out.println("Lyn Java dev server listening on " + baseUrl());
            System.out.println("Lyn Studio available at        " + baseUrl() + "/_lyn/studio");
            if (app.adminPanel() != null) {
                System.out.println("Lyn Admin UI:                  " + baseUrl() + app.adminPanel().prefix());
            }
        }
        return this;
    }

    public int actualPort() {
        return server != null ? server.getAddress().getPort() : port;
    }

    public String baseUrl() {
        return "http://" + host + ":" + actualPort();
    }

    public void stop() {
        if (server != null) server.stop(0);
        if (executor != null) executor.shutdownNow();
    }

    private void handleExchange(HttpExchange ex) throws IOException {
        try {
            Map<String, String> hdrs = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> e : ex.getRequestHeaders().entrySet()) {
                if (e.getValue() != null && !e.getValue().isEmpty()) {
                    hdrs.put(e.getKey().toLowerCase(Locale.ROOT), String.join(", ", e.getValue()));
                }
            }
            java.net.URI target = ex.getRequestURI();
            // Absolute-form ("GET http://other/admin") is for proxies, and "//other/admin" must not route as "/admin"
            if (target.getScheme() != null) {
                byte[] msg = "Bad request target".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                ex.getResponseHeaders().set("Connection", "close");
                ex.sendResponseHeaders(400, msg.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(msg); }
                return;
            }
            String path = target.getRawAuthority() != null
                ? "//" + target.getAuthority() + (target.getPath() == null ? "" : target.getPath())
                : target.getPath();
            String qs = target.getRawQuery();
            long max = app.config().bodyLimitFor(path, ex.getRequestHeaders().getFirst("Content-Type"));
            String cl = ex.getRequestHeaders().getFirst("Content-Length");
            byte[] body;
            try {
                if (max > 0 && cl != null && Long.parseLong(cl.trim()) > max) throw new Java8.TooLargeException(max);
                body = Java8.readAllBytes(ex.getRequestBody(), max);
            } catch (Java8.TooLargeException | NumberFormatException tooLarge) {
                byte[] msg = "{\"ok\":false,\"error\":\"Request body too large\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                ex.getResponseHeaders().set("Connection", "close");
                ex.sendResponseHeaders(tooLarge instanceof NumberFormatException ? 400 : 413, msg.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(msg); }
                return;
            }
            String ip = ex.getRemoteAddress() != null && ex.getRemoteAddress().getAddress() != null
                ? ex.getRemoteAddress().getAddress().getHostAddress() : "127.0.0.1";

            LynRequest req = new LynRequest(ex.getRequestMethod(), path, qs, hdrs, body, ip, null);
            LynResponse res = app.handle(req);

            Headers outHdrs = ex.getResponseHeaders();
            for (Map.Entry<String, String> e : res.headers.entrySet()) outHdrs.set(e.getKey(), e.getValue());
            if (res.status == 304 || res.status == 204) {
                ex.sendResponseHeaders(res.status, -1);
            } else {
                ex.sendResponseHeaders(res.status, res.bodyBytes.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(res.bodyBytes);
                }
            }
        } finally {
            ex.close();
        }
    }
}
