package dev.lyn;

import dev.lyn.cli.LynCli;
import dev.lyn.http.LynApp;
import dev.lyn.json.LynJson;
import dev.lyn.studio.Activity;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** {@code lynj clear} never deletes the app or somebody else's files, whatever folder lyn.json's "cache" names. */
public final class ClearTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("ClearTest PASSED (" + runAll() + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        foldersOfTheApp();
        otherFolders();
        lynCache();
        links();
        whatCannotBeDeleted();
        mails();
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
    }

    /** A throwaway app in {@code box/outer/app}, with {@code box/outside} beside it. Everything below is below the temp folder. */
    private static Path app(String cache) throws IOException {
        Path temp = Paths.get(System.getProperty("java.io.tmpdir")).toRealPath();
        Path box = Files.createTempDirectory("lynj clear ü-").toRealPath();
        if (!box.startsWith(temp) || box.equals(temp)) throw new IllegalStateException(box + " isn't in the temp folder");
        Path app = box.resolve("outer/app");
        String[] files = {
            "ui/pages/index.lynj", "public LynNode Home() { return (<p>home</p>); }", "ui/components/B.lynj", "public LynNode B() { return (<b>b</b>); }",
            "public/style.css", "p {}", "data/app.sqlite", "", "database/migrations/.gitkeep", "", "app/Rules.java", "package dev.lyn.compiled; class Rules {}",
            "storage/up.txt", "an upload", ".git/HEAD", "ref", ".env", "", "studio/mail/welcome.json", "{}", "compiled/mine.txt", "mine",
            "../../outside/precious.txt", "precious" };
        for (int i = 0; i < files.length; i += 2) write(app.resolve(files[i]).normalize(), files[i + 1]);
        cache(app, cache);
        return app;
    }

    private static void cache(Path app, String cache) throws IOException {
        Map<String, Object> json = Java8.linkedMap("name", "Mine", "database", "data/app.sqlite");
        if (cache != null) json.put("cache", cache);
        write(app.resolve("lyn.json"), LynJson.stringify(json));
    }

    private static void write(Path file, String text) throws IOException {
        if (!Files.isDirectory(file.getParent())) Files.createDirectories(file.getParent()); // (Java 8 fails on a link to a folder)
        Java8.writeString(file, text);
    }

    /** Everything two levels above the app, with what is in the files. */
    private static Map<String, String> all(Path app) throws IOException {
        Path box = app.getParent().getParent();
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> s = Files.walk(box)) {
            for (Path p : s.collect(Collectors.toList())) {
                out.put(box.relativize(p).toString().replace('\\', '/'), Files.isSymbolicLink(p) ? "-> " + Files.readSymbolicLink(p)
                    : Files.isDirectory(p) ? "folder" : Java8.readString(p));
            }
        }
        return out;
    }

    /** What {@code lynj clear} said, after its exit code. */
    private static String clear(Path app) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        int code = LynCli.run(new String[] { "clear", app.toString() }, new PrintStream(out, true, "UTF-8"), new PrintStream(err, true, "UTF-8"));
        ok((code == 0) == (err.size() == 0) && (code == 0) == (out.size() > 0), "errors go to stderr: " + out + err);
        return code + " " + out.toString("UTF-8") + err.toString("UTF-8");
    }

    /** Lyn's files as a build, Studio and the store of online components leave them. */
    private static void fill(Path app) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        eq(0, LynCli.run(new String[] { "cache", app.toString() }, new PrintStream(out), new PrintStream(out)), "lynj cache: " + out);
        Path cache = LynConfig.load(app).cacheDir;
        Activity studio = new Activity(cache);
        studio.renew();
        Activity.Mail m = new Activity.Mail();
        m.to = "a@example.com";
        studio.add(m, Activity.now());
        Activity.Run run = studio.runStarted("0123456789012345678901234567890123456789");
        if (run != null) run.ended(Activity.LastRun.failed(Activity.now(), "no"), Collections.singletonList("0123456789012345678901234567890123456789"));
        Runnable lock = studio.once("0123456789012345678901234567890123456789");
        if (lock != null) lock.run();
        write(cache.resolve("remote-ui-" + String.join("", Collections.nCopies(64, "a")) + ".json"), "{}");
        ok(Files.exists(cache.resolve("studio/mail")) && Files.exists(cache.resolve("studio/runs")) && Files.exists(cache.resolve("studio/on.json")), "Studio's files are there");
    }

    private static void refused(Path app, String cache, String holds) throws Exception {
        cache(app, cache);
        Map<String, String> before = all(app);
        eq("1 lyn.json's \"cache\" is " + cache + ", which holds " + holds + ": nothing was deleted", clear(app).trim(), cache + " is refused");
        eq(before, all(app), "and every file is there: " + cache);
        try {
            new LynProject(LynConfig.load(app)).clearCache();
            throw new AssertionError("clearCache() deletes " + cache);
        } catch (IllegalStateException e) {
            ok(e.getMessage().contains("nothing was deleted"), "clearCache() refuses it too: " + e);
        }
        eq(before, all(app), "with every file there: " + cache);
    }

    private static void foldersOfTheApp() throws Exception {
        Path app = app(null);
        for (String self : new String[] { ".", "./", "..", "../..", "ui/..", app.toString() }) refused(app, self, "the app itself");
        String[] own = { "ui", "ui", "ui/pages/..", "ui", "public", "public", "data", "data/app.sqlite", "data/app.sqlite", "data/app.sqlite",
            "database", "database/migrations", "database/migrations", "database/migrations", "app", "app", "storage", "storage", ".git", ".git", "lyn.json", "lyn.json" };
        for (int i = 0; i < own.length; i += 2) refused(app, own[i], "the app's " + own[i + 1]);
        if (Files.exists(app.resolve("UI"))) refused(app, "UI", "the app's ui"); // a file system where upper and lower case are the same

        Files.createSymbolicLink(app.getParent().resolve("link"), app);
        refused(app, "../link", "the app itself");
        Files.createSymbolicLink(app.resolve("sources"), app.resolve("ui"));
        refused(app, "sources", "the app's ui");

        // The name .lyn-cache alone doesn't make a folder Lyn's, and a database to come counts as well
        app = app(null);
        write(app.resolve(".lyn-cache/other.txt"), "x");
        write(app.resolve("lyn.json"), "{\"database\": \".lyn-cache/app.sqlite\"}");
        Map<String, String> before = all(app);
        ok(clear(app).startsWith("1 lyn.json's \"cache\" is " + app.resolve(".lyn-cache") + ", which holds the app's .lyn-cache/app.sqlite: "), "a database in .lyn-cache");
        eq(before, all(app), "nothing is deleted");
    }

    private static void otherFolders() throws Exception {
        for (String cache : new String[] { "tmp/lyn", "../shared", "storage/cache", "ui/cache" }) {
            Path app = app(cache), dir = app.resolve(cache).normalize();
            Map<String, String> before = all(app);
            fill(app);
            ok(clear(app).startsWith("0 "), "clear with " + cache);
            Map<String, String> after = all(app);
            after.remove("outer/app/tmp");
            eq(before, after, "Lyn's files are gone, and the empty folder: " + cache);

            for (String theirs : new String[] { "README.txt", "F_mine.txt", "Budget/2026.txt", "studio/plan.json", "studio/mail/letter.json", "compiled/a.txt" }) write(dir.resolve(theirs), "theirs");
            before = all(app);
            fill(app);
            ok(clear(app).contains("(files that aren't Lyn's stay)"), "clear says that others stay: " + cache);
            eq(before, all(app), "other people's files stay: " + cache);
        }
    }

    private static void lynCache() throws Exception {
        Path app = app(null);
        Map<String, String> before = all(app);
        eq("0 Cleared cache at " + app.resolve(".lyn-cache"), clear(app).trim(), "without a cache folder");
        eq(before, all(app), "nothing happens");
        fill(app);
        write(app.resolve(".lyn-cache/store/x.json"), "{}");
        eq("0 Cleared cache at " + app.resolve(".lyn-cache"), clear(app).trim(), "the default");
        eq(before, all(app), "it goes whole, and nothing else");
        LynAppTester t = new LynAppTester(new LynApp(LynConfig.load(app)));
        t.get("/").assertOk().assertSee("home");
        t.app().project().close();
    }

    private static void links() throws Exception {
        for (String cache : new String[] { ".lyn-cache", "tmp/lyn" }) {
            Path app = app(cache), outside = app.resolve("../../outside").normalize(), dir = app.resolve(cache);
            write(outside.resolve("mail/1700000000000000-0a1b2c3d.json"), "theirs");
            Files.createDirectories(dir.resolve("sub"));
            Files.createSymbolicLink(dir.resolve("sub/link"), outside);
            Files.createSymbolicLink(dir.resolve("studio"), outside);
            Files.createSymbolicLink(dir.resolve("nowhere"), outside.resolve("nothing"));
            ok(clear(app).startsWith("0 "), "links inside " + cache);
            eq("precious", Java8.readString(outside.resolve("precious.txt")), "are not followed");
            eq("theirs", Java8.readString(outside.resolve("mail/1700000000000000-0a1b2c3d.json")), "also where names are like Lyn's");
            if (cache.equals(".lyn-cache")) ok(!Files.exists(dir, LinkOption.NOFOLLOW_LINKS), "and .lyn-cache is gone");
        }
        for (String real : new String[] { "outside", "outside/.lyn-cache" }) {
            Path app = app("tmp"), to = app.resolve("../..").resolve(real).normalize();
            Files.createDirectories(to);
            Files.createSymbolicLink(app.resolve("tmp"), to);
            Map<String, String> before = all(app);
            fill(app);
            ok(clear(app).startsWith("0 "), "a link to " + real);
            eq(before, all(app), "Lyn's files are gone; the link stays, and so does the rest");
        }
    }

    private static void whatCannotBeDeleted() throws Exception {
        Path app = app("notes.txt");
        write(app.resolve("notes.txt"), "mine");
        eq("1 lyn.json's \"cache\" is notes.txt, which isn't a folder: nothing was deleted", clear(app).trim(), "a file");
        eq("mine", Java8.readString(app.resolve("notes.txt")), "stays");

        app = app(null);
        Path locked = app.resolve(".lyn-cache/locked"), free = app.resolve(".lyn-cache/free.txt");
        write(locked.resolve("a.txt"), "a");
        write(free, "b");
        if (locked.toFile().setWritable(false) && !Files.isWritable(locked)) { // root writes anywhere
            eq("1 Couldn't delete " + locked.resolve("a.txt"), clear(app).trim(), "what can't be deleted is named");
            ok(!Files.exists(free), "the rest is gone");
        }
        locked.toFile().setWritable(true);
    }

    /** Studio empties its list of mails: with "cache": "." that is the app's own studio/mail. */
    private static void mails() throws Exception {
        Path app = app(".");
        fill(app);
        Activity studio = new Activity(LynConfig.load(app).cacheDir);
        eq(1, studio.mails().size(), "Studio's mail");
        studio.clearMails();
        eq(0, studio.mails().size(), "is gone");
        ok(Files.exists(app.resolve("studio/mail/welcome.json")), "the app's file stays");
    }
}
