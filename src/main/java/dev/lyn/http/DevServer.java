package dev.lyn.http;

import com.sun.net.httpserver.*;
import dev.lyn.util.Java8;

import java.io.*;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.Executors;

/** Zero-dependency HTTP/1.1 server powered by JDK's built-in com.sun.net.httpserver.HttpServer (Java 8+). */
public final class DevServer {
    private final LynApp app;
    private final String host;
    private final int port;
    private final boolean quiet;
    private HttpServer server;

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
        server = HttpServer.create(new InetSocketAddress(host, port), 128);
        server.createContext("/", this::handleExchange);
        server.setExecutor(Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors())));
        server.start();
        if (!quiet) {
            System.out.println("Lyn Java dev server listening on " + baseUrl());
            System.out.println("Lyn Studio available at        " + baseUrl() + "/_lyn/studio");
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
    }

    private void handleExchange(HttpExchange ex) throws IOException {
        try {
            Map<String, String> hdrs = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> e : ex.getRequestHeaders().entrySet()) {
                if (e.getValue() != null && !e.getValue().isEmpty()) {
                    hdrs.put(e.getKey().toLowerCase(Locale.ROOT), String.join(", ", e.getValue()));
                }
            }
            byte[] body = Java8.readAllBytes(ex.getRequestBody());
            String path = ex.getRequestURI().getPath();
            String qs = ex.getRequestURI().getRawQuery();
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
