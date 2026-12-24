package dev.lyn;

import dev.lyn.http.*;
import dev.lyn.util.Java8;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static dev.lyn.TestKit.*;

/** Headers as they go out on a real connection: an address in ASCII, and no character that becomes another one. */
public final class HeadersTest {
    private HeadersTest() {}

    public static int runAll() throws Exception { return run(HeadersTest::values, HeadersTest::redirects, HeadersTest::whatOthersSend); }

    private static LynResponse with(String name, String value) {
        LynResponse res = LynResponse.text("", 200);
        res.headers.put(name, value);
        return res.sanitizeHeaders();
    }

    private static void values() {
        String[][] addresses = {
            { "/a?b=c%20d#e", "/a?b=c%20d#e" }, { "/č", "/%C4%8D" }, { "/caf\u00e9 x", "/caf%C3%A9%20x" }, { "/į/other.example", "/%C4%AF/other.example" }, { "/čĊ", "/%C4%8D%C4%8A" },
            { "/\n/other.example", "/%0A/other.example" }, { "/\0/other.example", "/%00/other.example" }, { "/\t\u007f", "/%09%7F" }, { "/😀", "/%F0%9F%98%80" }, { "/\ud83d.", "/%EF%BF%BD." },
            { " https://shop.example/x ", "https://shop.example/x" }, { "", "" } };
        for (String[] a : addresses) for (String name : new String[] { "Location", "location" }) eq(a[1], with(name, a[0]).header(name), a[0]);
        eq("", with("Location", null).header("Location"), "none");
        String[][] others = { { "text", "text" }, { "caf\u00e9\t", "caf\u00e9\t" }, { "Ċ=į", "%C4%8A=%C4%AF" }, { "a\r\nb\0", "ab" }, { "😀", "%F0%9F%98%80" }, { "\u0100", "%C4%80" }, { "\u00ff", "\u00ff" } };
        for (String[] o : others) eq(o[1], with("X-Name", o[0]).header("X-Name"), o[0]);
        eq(null, with("X Name", "x").header("X Name"), "a name that is none");
    }

    /** The head of an answer, each byte as a character. */
    private static List<String> head(int port, String path) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(20_000);
            s.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost:" + port + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String all = new String(Java8.readAllBytes(s.getInputStream()), StandardCharsets.ISO_8859_1);
            ok(all.contains("\r\n\r\n"), path + " is answered: " + all);
            return Arrays.asList(all.substring(0, all.indexOf("\r\n\r\n")).split("\r\n|\r|\n", -1));
        }
    }

    private static String location(int port, String path) throws Exception {
        String found = null;
        for (String line : head(port, path)) {
            if (!line.toLowerCase(Locale.ROOT).startsWith("location:")) continue;
            eq(null, found, "one Location: " + path);
            found = line.substring(9).trim();
        }
        return found;
    }

    private static void redirects() throws Exception {
        LynApp app = app("lyn.json", "{\"loginPath\":\"/sign-in/ž\"}",
            "ui/pages/page.lynj", "public LynNode P() { Page.redirectLocal(Page.query(\"next\")); return (<p>x</p>); }",
            "ui/pages/any.lynj", "public LynNode Any() { Page.redirect(\"/in\" + Page.query(\"next\")); return (<p>x</p>); }",
            "ui/pages/away.lynj", "public LynNode Away() { Page.redirectExternal(\"https://shop.example\" + Page.query(\"next\")); return (<p>x</p>); }",
            "ui/pages/mine/[x].lynj", "@Auth\npublic LynNode Mine(String x) { return (<p>x</p>); }",
            "ui/api/go.lynj", String.join("\n",
                "@Route(\"/api/go\")", "public LynResponse go(LynRequest req) { return LynResponse.redirectLocal(req.query(\"next\")); }",
                "@Route(\"/api/hand\")", "public LynResponse hand(LynRequest req) { LynResponse r = LynResponse.text(\"\", 201); r.headers.put(\"location\", req.query(\"next\")); r.headers.put(\"X-Name\", req.query(\"next\")); return r; }",
                "@Route(\"/api/oauth\")", "public LynResponse oauth(LynRequest req) { return dev.lyn.auth.LynOAuth.custom(\"x\", \"https://id.example\" + req.query(\"next\"), \"https://id.example/t\", \"https://id.example/u\", \"scope č\", \"id\", \"secret\", \"https://app.example/back\").redirect(req); }"));
        DevServer server = new DevServer(app, "127.0.0.1", 0, true).start();
        try {
            int port = server.actualPort();
            String slash = "/%C4%AF/other.example", lines = "/%C4%8D%C4%8ASet-Cookie:%20a=b";
            for (String way : new String[] { "/page?next=", "/api/go?next=", "/api/hand?next=" }) {
                eq(slash, location(port, way + slash), way + " a character whose low byte is a slash");
                eq(lines, location(port, way + lines), way + " and one whose low byte is a line break");
            }
            for (String away : new String[] { "//other.example", "%C4%8D%C4%8A", "https://other.example/", "/%0A/other.example", "/%5Cother.example", "/%00/other.example" }) {
                for (String way : new String[] { "/page?next=", "/api/go?next=" }) eq("/", location(port, way + away), way + away);
            }
            eq("/in" + slash, location(port, "/any?next=" + slash), "Page.redirect");
            eq("https://shop.example" + slash, location(port, "/away?next=" + slash), "another site on purpose");
            eq("/sign-in/%C5%BE?next=%2Fmine%2F%C4%AF", location(port, "/mine/%C4%AF"), "sign-in's next");
            ok(location(port, "/api/oauth?next=/%C4%8D").startsWith("https://id.example/%C4%8D?"), "OAuth");
            List<String> hand = head(port, "/api/hand?next=" + lines);
            ok(hand.contains("X-name: /%C4%8D%C4%8ASet-Cookie: a=b"), "another header: " + hand);
            for (String line : hand) ok(!line.toLowerCase(Locale.ROOT).startsWith("set-cookie"), "nothing comes after it: " + hand);
        } finally {
            server.stop();
        }
    }

    /** Names of a million characters, and what a node answers that is no node. */
    private static void whatOthersSend() throws Exception {
        long start = System.nanoTime();
        eq("x.png", new UploadedFile("f", Java8.repeat(".", 1_000_000) + "x.png", "image/png", new byte[0]).safeFilename(), "dots in front");
        ok(System.nanoTime() - start < 5_000_000_000L, "at once");
        eq("upload.bin", new UploadedFile("f", "...", "image/png", new byte[0]).safeFilename(), "only dots");
        String cut = new UploadedFile("f", Java8.repeat("x", 195) + "\ud83d\ude00.png", "image/png", new byte[0]).safeFilename();
        eq(Java8.repeat("x", 195) + ".png", cut, "no half of a character");

        DevServer server = new DevServer(app("ui/api/x.lynj", "@Route(value = \"/_lyn/rpc2\", methods = {\"POST\"})\npublic LynResponse x() { return LynResponse.text(\"<h1>a proxy</h1>\", 200); }"), "127.0.0.1", 0, true).start();
        try {
            dev.lyn.service.LynService.register("billing", "http://127.0.0.1:" + server.actualPort(), "mesh-secret-0123456789abcdef0123456789", "/_lyn/rpc2");
            Throwable e = thrown(() -> dev.lyn.service.LynService.call("billing", "total", Collections.emptyList()));
            eq("Service 'billing' answered HTTP 200 without JSON", e.getMessage(), "says whose fault it is");
        } finally {
            dev.lyn.service.LynService.reset();
            server.stop();
        }
    }
}
