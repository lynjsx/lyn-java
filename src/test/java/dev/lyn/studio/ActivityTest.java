package dev.lyn.studio;

import dev.lyn.LynConfig;
import dev.lyn.env.LynEnv;
import dev.lyn.json.LynJson;
import dev.lyn.mail.LynMail;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What Studio keeps (mails and last runs): when, how much, for whom, and that it never gets in the app's way. And {@link Mask}. */
public final class ActivityTest {
    private static int assertions = 0;

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("--hold")) { hold(Paths.get(args[1]), args[2]); return; }
        System.out.println("ActivityTest PASSED (" + runAll() + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        try {
            masking();
            cuts();
            whenItKeeps();
            whoseFolder();
            mails();
            limits();
            sendingComesFirst();
            sendingIsKept();
            runs();
            runsOfOtherProcesses();
            locks();
        } finally {
            Activity.keepIn(null);
            LynMail.reset();
            LynEnv.clear();
        }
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

    private static final String DOTS = "••••••••";

    // ---------------------------------------------------------------------------------------------

    private static void masking() throws Exception {
        String[][] cases = {
            { "can't connect to redis://app:S3cr/et@1@cache.internal:6379/0: timeout", "can't connect to redis://" + DOTS + "@cache.internal:6379/0: timeout" },
            { "no route to app:S3cr/et@1@cache.internal", "no route to " + DOTS + "@cache.internal" },
            { "jdbc:postgresql://u:p@db/x?user=u&password=S3cr/et@1&ssl=true", "jdbc:postgresql://" + DOTS + "@1&ssl=true" },
            { "jdbc:postgresql://db/x?user=u&password=S3cr/et&ssl=true", "jdbc:postgresql://db/x?user=u&password=" + DOTS + "&ssl=true" },
            { "jdbc:oracle:thin:scott/tiger@//db:1521/x", DOTS + "@//db:1521/x" },
            { "password = \"two words\" passwd='it' PWD=x;Host=db", "password = " + DOTS + " passwd=" + DOTS + " PWD=" + DOTS + ";Host=db" },
            { "https://token@api.example/v1 (\"app:pw@db\")", "https://" + DOTS + "@api.example/v1 (\"" + DOTS + "@db\")" },
            { "mail to ann@x.example, or Bo <bo@x.example>", "mail to ann@x.example, or Bo <bo@x.example>" },
            { "Mail::to(ann@x.example) at 10:30 @home", DOTS + "@x.example) at 10:30 @home" },
            { "a: b@c d:@e @ :@", "a: b@c d:@e @ :@" },
            { "line one\n\tredis://a:b@h\nline  three", "line one\n\tredis://" + DOTS + "@h\nline  three" },
            { "redis://app@cache", "redis://" + DOTS + "@cache" },
            { "REDISS+SRV://u:p@h and mysql://v:q@i", "REDISS+SRV://" + DOTS + "@h and mysql://" + DOTS + "@i" },
            { "https://shop.example/path?x=1", "https://shop.example/path?x=1" },
            { "https://shop.example/@ann", "https://" + DOTS + "@ann" },
            { "(app:S3cr/et@1@cache.internal:6379/0)", "(" + DOTS + "@cache.internal:6379/0)" },
            { "dsn=app:S3cr@db/shop,next", "dsn=" + DOTS + "@db/shop,next" },
            { "for ':S3cr@cache'\tand `u:p@h`", "for '" + DOTS + "@cache'\tand `" + DOTS + "@h`" },
            { "{\"dsn\":\"app:S3cr@db\",\"to\":\"x\"}", "{\"dsn\":\"" + DOTS + "@db\",\"to\":\"x\"}" },
            { "{\"to\":\"ann@x.example\"}", "{\"to\":\"ann@x.example\"}" },
            { "to: ann@x.example, npm:@scope/x, @1:2, 12:30 @ home, a:b", "to: ann@x.example, npm:@scope/x, @1:2, 12:30 @ home, a:b" },
            { "", "" },
        };
        for (String[] c : cases) eq(c[1], Mask.secrets(c[0]), "what is left of " + c[0]);
        eq(null, Mask.secrets(null), "nothing of nothing");

        Path env = Files.createTempFile("lynj-mask-", ".env");
        Java8.writeString(env, "DB_PASSWORD='p w+1/é'\nSHORT_KEY=abc\nREGION=frankfurt\nAPI_TOKEN=tok-1234\nAPI_TOKEN_LONG=tok-1234-5678\n");
        LynEnv.load(env, true);
        try {
            eq("in frankfurt with " + DOTS + ", " + DOTS + ", " + DOTS + " and abc", Mask.secrets("in frankfurt with p w+1/é, p+w%2B1%2F%C3%A9, p%20w%2B1%2F%C3%A9 and abc"),
                "the values of .env's secrets, also as they stand in an address; not those of three letters");
            eq(DOTS + " " + DOTS, Mask.secrets("tok-1234-5678 tok-1234"), "the longer one first");
        } finally {
            LynEnv.clear();
            Files.delete(env);
        }

        String at = Mask.message(filled('x', 995) + " redis://app:S3cr/et@1@host/" + filled('y', 500));
        ok(at.length() == 1001 && at.endsWith(" redi…") && !at.contains("S3"), "masked first, then cut at 1,000 characters");
        ok(!Mask.message(filled('x', 980) + " redis://app:S3cr/et@1@host").contains("S3cr"), "so no half of a password is left");
        eq("java.lang.IllegalStateException", Mask.message(new IllegalStateException()), "an error without a message");
        eq("java.lang.IllegalStateException", Mask.message(new IllegalStateException(" ")), "nor with a blank one");
        eq("", Mask.message((String) null), "no message at all");
        long t0 = System.nanoTime();
        String quotes = Java8.repeat("\":\"", 21_000), schemes = Java8.repeat("://", 21_000);
        for (String odd : new String[] { Java8.repeat("a:", 32_000), Java8.repeat("a-", 32_000) + "@", quotes + "@", filled('@', 64_000), schemes + "@" }) Mask.message(odd);
        String hostile = filled(':', 60_000) + " " + filled('a', 60_000) + "@ password=" + filled('"', 60_000);
        Mask.message(hostile + filled('z', 12 << 20));
        ok((System.nanoTime() - t0) / 1e6 < 2000, "a message of 12 MB takes no time");
    }

    private static String filled(char c, int n) { return Java8.repeat(String.valueOf(c), n); }

    private static void cuts() {
        eq("abc", Mask.cut("abc", 3), "as long as it may be");
        eq("ab…", Mask.cut("abc", 2), "one longer");
        eq("a😀…", Mask.cut("a😀b", 2), "characters are code points");
        eq("a😀", Mask.cut("a😀", 2), "also when they are two chars");
        eq("é…", Mask.start("éé", 3), "bytes of UTF-8: no character is cut");
        eq("a…", Mask.start("a😀", 4), "of four bytes");
        eq("a😀", Mask.start("a😀", 5), "that just fits");
        eq("a…", Mask.start("a€b", 3), "of three");
        ok(Mask.isLonger("ab", 1) && !Mask.isLonger("ab", 2) && !Mask.isLonger("", 0), "isLonger");
    }

    // ---------------------------------------------------------------------------------------------

    private static final long DAY = 24 * 3600 * 1_000_000L;

    private static Path cache() throws Exception { return Files.createTempDirectory("lynj-activity-").toRealPath(); }

    private static List<String> names(Path dir) throws Exception {
        if (!Files.exists(dir)) return new ArrayList<>();
        try (Stream<Path> all = Files.walk(dir)) {
            return all.filter(p -> !p.equals(dir)).map(p -> dir.relativize(p).toString()).sorted().collect(Collectors.toList());
        }
    }

    private static Activity.Mail mail(String subject) {
        Activity.Mail m = new Activity.Mail();
        m.from = "shop@x.example"; m.to = "Ann <ann@x.example>"; m.subject = subject; m.transport = "smtp"; m.text = "Hello";
        return m;
    }

    private static void deliver(String subject) { LynMail.deliver("ann@x.example", subject, null, "Hello"); }

    private static void whenItKeeps() throws Exception {
        Path cache = cache();
        Activity store = new Activity(cache);
        LynMail.reset();
        Activity.keepIn(null);
        store.renew();
        eq(null, Activity.keeping(), "a process that isn't one of lynj's commands keeps nothing");
        deliver("not kept");
        Activity.keepIn(cache);
        ok(Activity.keeping() != null, "with Studio in use on this computer a command keeps");
        deliver("kept");
        eq(Java8.listOf("kept"), subjects(store), "the mail is there");

        Path none = cache();
        Activity.keepIn(none);
        eq(null, Activity.keeping(), "nobody opened Studio here");
        deliver("not kept");
        eq(Collections.emptyList(), names(none), "nothing is made then");

        // Another computer: a folder that was copied to a server, or shared by two containers
        Activity.keepIn(cache);
        java.util.function.Supplier<String> here = Activity.machine;
        Activity.machine = () -> "another.host";
        try {
            eq(null, Activity.keeping(), "on another machine nothing is kept");
            deliver("not kept");
            eq(1, store.mails().size(), "and nothing deleted");
            store.renew();
            ok(Activity.keeping() != null, "until Studio is used there");
        } finally {
            Activity.machine = here;
        }
        eq(null, Activity.keeping(), "then no longer here");
        store.renew();

        // A day after the last request to Studio
        java.util.function.LongSupplier clock = Activity.clock;
        try {
            Activity.clock = () -> clock.getAsLong() + DAY - 60_000_000L;
            ok(Activity.keeping() != null, "for a day");
            store.renew();
            Activity.clock = () -> clock.getAsLong() + 2 * DAY - 120_000_000L;
            ok(Activity.keeping() != null, "which each request to Studio starts again");
            Activity.clock = () -> clock.getAsLong() + 2 * DAY;
            deliver("not kept");
            eq(null, Activity.keeping(), "then no more");
        } finally {
            Activity.clock = clock;
        }
        eq(0, store.mails().size(), "and what was there is deleted");

        store.renew();
        FileTimeOf at = new FileTimeOf(cache.resolve("studio/on.json"));
        store.renew();
        eq(at.millis, new FileTimeOf(cache.resolve("studio/on.json")).millis, "one page of requests writes on.json once");
        for (String bad : new String[] { "", "{", "[]", "{\"machine\":\"" + Activity.machine.get() + "\"}", "{\"machine\":\"" + Activity.machine.get() + "\",\"until\":\"99999999999\"}", "{\"until\":99999999999}" }) {
            Java8.writeString(cache.resolve("studio/on.json"), bad);
            eq(null, Activity.keeping(), "an on.json that says nothing: " + bad);
        }
        store.renew();
        ok(Activity.keeping() != null, "a new one replaces it");

        LynEnv.set("LYN_ENV", "production");
        try {
            eq(null, Activity.keeping(), "nothing in production");
            deliver("not kept");
            new Activity(none).renew();
        } finally {
            LynEnv.unset("LYN_ENV");
        }
        eq(Collections.emptyList(), names(none), "nor does Studio there say that it is in use");
        eq(0, store.mails().size(), "nothing was kept");
        ok(!Activity.inTestRun(), "this suite isn't run by a test runner");
        ok(org.junit.fake.Runner.ask(Activity::inTestRun), "one that is started by JUnit is a test run");
    }

    private static final class FileTimeOf {
        final long millis;
        FileTimeOf(Path f) throws Exception { millis = Files.getLastModifiedTime(f).toMillis(); }
    }

    private static List<String> subjects(Activity store) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> m : store.mails()) out.add(String.valueOf(m.get("subject")));
        return out;
    }

    /** Only in folders that nobody else can write to, and with modes that let nobody else read. */
    private static void whoseFolder() throws Exception {
        if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) return;
        Path cache = cache();
        Activity store = new Activity(cache);
        store.renew();
        store.add(mail("one"), Activity.now());
        Activity.Run run = store.runStarted(filled('a', 40));
        store.once(filled('a', 40)).run();
        for (String name : names(cache)) {
            Path p = cache.resolve(name);
            eq(Files.isDirectory(p) ? "rwx------" : "rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(p)), name + ": for this user only");
        }
        run.ended(Activity.LastRun.ended(Activity.now(), 1, null), Java8.listOf(filled('a', 40)));
        eq("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(cache.resolve("studio/schedule.json"))), "schedule.json too");

        Activity.keepIn(cache);
        Files.setPosixFilePermissions(cache.resolve("studio"), PosixFilePermissions.fromString("rwxrwxrwx"));
        eq(null, Activity.keeping(), "a folder others can write to isn't trusted");
        store.renew();
        store.add(mail("two"), Activity.now());
        eq("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(cache.resolve("studio"))), "it is closed before anything goes in");

        Path linked = cache(), elsewhere = cache();
        Files.createSymbolicLink(linked.resolve("studio"), elsewhere);
        Activity through = new Activity(linked);
        through.renew();
        through.add(mail("x"), Activity.now());
        eq(null, through.runStarted(filled('b', 40)), "no run");
        eq(Collections.emptyList(), names(elsewhere), "a link leads nothing elsewhere");
        Java8.writeString(elsewhere.resolve("on.json"), LynJson.stringify(Java8.linkedMap("machine", Activity.machine.get(), "until", 99999999999L)));
        Activity.keepIn(linked);
        eq(null, Activity.keeping(), "nor is one followed to read");

        Path file = cache.resolve("studio/on.json"), other = Files.createTempFile("lynj-on-", ".json");
        Java8.writeString(other, Java8.readString(file));
        Files.delete(file);
        Files.createSymbolicLink(file, other);
        Activity.keepIn(cache);
        eq(null, Activity.keeping(), "nor a linked file");
        Process fifo = new ProcessBuilder("mkfifo", cache.resolve("studio/mail/9999999999999999-00000000.json").toString()).start();
        eq(0, fifo.waitFor(), "mkfifo");
        eq(Java8.listOf("two", "one"), subjects(store), "a pipe in the folder isn't waited for");
    }

    private static void mails() throws Exception {
        Path cache = cache();
        Activity store = new Activity(cache);
        eq(Collections.emptyList(), store.mails(), "none yet");
        eq(Collections.emptyList(), names(cache), "and reading makes no folder");
        Activity.Mail m = mail("Your <order>");
        m.html = "<p>Hi</p>"; m.text = ""; m.headers = Java8.mapOf("Content-Type", "text/html", "X-Id", "7");
        store.add(m, 1_700_000_000_123_456L); // too old: gone at once
        eq(Collections.emptyList(), store.mails(), "a mail of 2023 isn't kept");
        long at = Activity.now();
        store.add(m, at);
        Map<String, Object> got = store.mails().get(0);
        ok(String.valueOf(got.remove("id")).matches("\\d{16}-[0-9a-f]{8}"), "its id");
        eq(at / 1_000_000, ((Number) got.remove("sentAt")).longValue(), "when");
        eq(LynJson.stringify(Java8.linkedMap("from", "shop@x.example", "replyTo", null, "to", Java8.listOf("Ann <ann@x.example>"), "cc", Java8.listOf(), "bcc", Java8.listOf(),
            "recipients", 1, "subject", "Your <order>", "transport", "smtp", "status", "sent", "error", null, "text", null, "html", "<p>Hi</p>", "cut", false,
            "headers", Java8.listOf(Java8.linkedMap("name", "Content-Type", "value", "text/html"), Java8.linkedMap("name", "X-Id", "value", "7")), "attachments", Java8.listOf())),
            LynJson.stringify(got), "all of it, an empty text is none");

        Activity.Mail failed = mail("Failed");
        failed.status = "failed";
        failed.error = "535 for smtp://app:S3cr/et@1@mx " + filled('x', 2000);
        store.add(failed, Activity.now());
        String error = String.valueOf(store.mails().get(0).get("error"));
        ok(error.startsWith("535 for smtp://" + DOTS + "@mx ") && error.length() == 1001, "its error is masked and cut: " + error);
        failed.error = " ";
        store.add(failed, Activity.now());
        eq("The mail wasn't sent", store.mails().get(0).get("error"), "a failure always has a reason");
        failed.error = null;
        store.add(failed, Activity.now());
        eq("The mail wasn't sent", store.mails().get(0).get("error"), "without one too");
        failed.status = "sent"; failed.error = "x"; failed.to = null; failed.subject = null;
        store.add(failed, Activity.now());
        eq("null [] 0 ", store.mails().get(0).get("error") + " " + store.mails().get(0).get("to") + " " + store.mails().get(0).get("recipients") + " " + store.mails().get(0).get("subject"), "one that was sent has no error");

        for (String other : new String[] { "{", "[1]", "{}", "{\"sentAt\":1,\"status\":\"new\",\"to\":[],\"cc\":[],\"bcc\":[],\"headers\":[],\"attachments\":[]}",
            "{\"sentAt\":1,\"status\":\"sent\",\"to\":\"x\",\"cc\":[],\"bcc\":[],\"headers\":[],\"attachments\":[]}", "{\"status\":\"sent\",\"to\":[],\"cc\":[],\"bcc\":[],\"headers\":[],\"attachments\":[]}" }) {
            Java8.writeString(cache.resolve("studio/mail/" + String.format("%016d", Activity.now()) + "-0000000f.json"), other);
        }
        eq(5, store.mails().size(), "files another version wrote are passed over");
        Java8.writeString(cache.resolve("studio/mail/half.tmp"), "{");
        store.mails();
        ok(Files.exists(cache.resolve("studio/mail/half.tmp")), "one that is being written stays");
        Files.setLastModifiedTime(cache.resolve("studio/mail/half.tmp"), java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 120_000));
        store.mails();
        ok(!Files.exists(cache.resolve("studio/mail/half.tmp")), "one of a process that died is cleaned up");
        Java8.writeString(cache.resolve("studio/mail/other.tmp"), "{");
        store.clearMails();
        eq(Java8.listOf("studio", "studio/mail"), names(cache), "emptied");
    }

    private static void limits() throws Exception {
        Activity store = new Activity(cache());
        for (int i = 1; i <= 60; i++) store.add(mail("Mail " + i), Activity.now());
        List<String> kept = subjects(store);
        eq("50 Mail 60 Mail 11", kept.size() + " " + kept.get(0) + " " + kept.get(49), "the newest 50, newest first");

        store.clearMails();
        Activity.Mail big = mail(filled('s', 999) + "😀tail");
        big.html = filled('h', 300 << 10);
        big.text = filled('t', 256 << 10);
        big.to = filled('a', 5000);
        big.headers = new LinkedHashMap<>();
        for (int i = 0; i < 150; i++) big.headers.put("X-" + i, filled('v', 2000));
        store.add(big, Activity.now());
        Map<String, Object> m = store.mails().get(0);
        eq((256 << 10) + 1, String.valueOf(m.get("html")).length(), "256 KiB of HTML and the sign that there was more");
        ok(String.valueOf(m.get("html")).endsWith("h…") && Boolean.TRUE.equals(m.get("cut")), "which cut says too");
        eq(big.text, m.get("text"), "a text of 256 KiB fits");
        eq(filled('s', 999) + "😀…", m.get("subject"), "a subject of 1,000 characters");
        eq(1001, String.valueOf(((List<?>) m.get("to")).get(0)).length(), "an address too");
        eq(100, ((List<?>) m.get("headers")).size(), "100 headers");
        big.html = null;
        store.add(big, Activity.now());
        eq(false, store.mails().get(0).get("cut"), "cut is about the text and the HTML");

        store.clearMails();
        Activity.Mail quarter = mail("quarter");
        quarter.html = filled('h', 200 << 10);
        for (int i = 0; i < 45; i++) store.add(quarter, Activity.now());
        ok(store.mails().size() == 40, "8 MiB in all: " + store.mails().size());

        store.clearMails();
        long old = Activity.now() - DAY + 30_000_000L;
        store.add(mail("nearly a day old"), old);
        eq(1, store.mails().size(), "nearly a day old");
        java.util.function.LongSupplier clock = Activity.clock;
        Activity.clock = () -> clock.getAsLong() + 60_000_000L;
        try { eq(0, store.mails().size(), "older than a day"); } finally { Activity.clock = clock; }
    }

    /** Whatever becomes of the copy, the mail goes out, once, and what the mailer throws comes out. */
    private static void sendingComesFirst() throws Exception {
        Path cache = cache();
        new Activity(cache).renew();
        Activity.keepIn(cache);
        List<String> out = new ArrayList<>();
        LynMail.use(m -> out.add(m.subject()));
        Path studio = cache.resolve("studio");
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix") && !"root".equals(System.getProperty("user.name"))) {
            // A folder that can't be written: on.json can still be read
            Files.createDirectory(studio.resolve("mail"));
            Path blocked = cache.resolve("ro");
            Files.move(studio, blocked);
            Files.createDirectory(studio);
            Files.move(blocked.resolve("on.json"), studio.resolve("on.json"));
            Files.setPosixFilePermissions(studio, PosixFilePermissions.fromString("rwx------"));
            Java8.writeString(studio.resolve("mail"), "a file where the folder should be");
            deliver("one");
            eq(Java8.listOf("one"), out, "sent, though nothing could be kept");
            Files.delete(studio.resolve("mail"));
        }
        LynMail.use(m -> { out.add(m.subject()); throw new IllegalStateException("550 mailbox full"); });
        String said = null;
        try { deliver("two"); } catch (IllegalStateException e) { said = e.getMessage(); }
        eq("550 mailbox full", said, "a failure comes out as it was");
        eq("two failed 550 mailbox full", summary(cache), "and is kept");
        LynMail.use(m -> { throw new StackOverflowError(); });
        boolean thrown = false;
        try { deliver("three"); } catch (StackOverflowError e) { thrown = true; }
        ok(thrown && summary(cache).equals("three failed java.lang.StackOverflowError"), "an Error too: " + summary(cache));
        int before = new Activity(cache).mails().size();
        for (String bad : new String[] { "nobody", "a@b.example\r\nBcc: c@d.example" }) {
            try { LynMail.deliver(bad, "x", null, "y"); throw new AssertionError("accepted " + bad); } catch (IllegalArgumentException refused) { /* expected */ }
        }
        eq(before, new Activity(cache).mails().size(), "an address that is refused before the mailer has it isn't kept");

        // 12 MB, and more: what isn't kept isn't looked at
        LynMail.use(m -> out.add(m.subject()));
        char[] huge = new char[12 << 20];
        Arrays.fill(huge, '\ud800'); // no character: it can't be written as UTF-8
        LynMail.deliver("ann@x.example", "huge", new String(huge), null);
        Map<String, Object> m = new Activity(cache).mails().get(0);
        ok("huge".equals(m.get("subject")) && Boolean.TRUE.equals(m.get("cut")) && String.valueOf(m.get("html")).length() <= (256 << 10) + 1, "12 MB that aren't text: sent, kept in part");
    }

    private static String summary(Path cache) {
        Map<String, Object> m = new Activity(cache).mails().get(0);
        return m.get("subject") + " " + m.get("status") + " " + m.get("error");
    }

    private static final class OwnMailer implements LynMail.Driver {
        @Override public void deliver(LynMail.Message m) { }
    }

    private static void sendingIsKept() throws Exception {
        Path cache = cache();
        Activity store = new Activity(cache);
        store.renew();
        Activity.keepIn(cache);
        Map<String, LynMail.Driver> drivers = new LinkedHashMap<>();
        drivers.put("memory logged", new LynMail.ArrayDriver());
        drivers.put("log logged", new LynMail.LogDriver(new java.io.PrintStream(new java.io.ByteArrayOutputStream())));
        drivers.put("OwnMailer sent", new OwnMailer());
        drivers.put("custom sent", m -> { });
        drivers.put("custom sent ", new LynMail.Driver() { @Override public void deliver(LynMail.Message m) { } });
        drivers.put("smtp failed", new LynMail.SmtpDriver("127.0.0.1", 1, null));
        drivers.put("resend failed", LynMail.HttpApiDriver.resend("re_key").baseUrl("http://127.0.0.1:1"));
        drivers.put("postmark failed", LynMail.HttpApiDriver.postmark("pm_key").baseUrl("http://127.0.0.1:1"));
        drivers.put("mailgun failed", LynMail.HttpApiDriver.mailgun("mg_key", "x.example").baseUrl("http://127.0.0.1:1"));
        for (Map.Entry<String, LynMail.Driver> d : drivers.entrySet()) {
            LynMail.use(d.getValue());
            try { LynMail.deliver("ann@x.example", "Shop <shop@x.example>", "Hi", "<b>x</b>", "x"); } catch (RuntimeException refused) { /* kept as failed */ }
            Map<String, Object> m = store.mails().get(0);
            eq(d.getKey().trim(), m.get("transport") + " " + m.get("status"), "transport and status");
            eq("failed".equals(m.get("status")), m.get("error") != null, "an error only for one that failed");
            eq(d.getKey().startsWith("smtp") ? "[{name=MIME-Version, value=1.0}, {name=Content-Type, value=text/html; charset=utf-8}]" : "[]", String.valueOf(m.get("headers")), "the headers it was built with");
            ok(!m.toString().contains("_key"), "never a key");
        }
        LynMail.reset();
        deliver("by default");
        eq("by default logged null", summary(cache), "a mailer that nobody configured keeps it in memory");
        LynMail.queue("ann@x.example", "later", null, "x");
        eq("by default logged null", summary(cache), "a queued mail isn't sent yet");
        LynMail.deliverQueued(Java8.linkedMap("to", "ann@x.example", "from", "a@b.example", "subject", "later", "text", "x"));
        eq("later logged null", summary(cache), "once a worker sends it, it is there");
        dev.lyn.queue.LynQueue.reset();

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> all = new ArrayList<>();
        store.clearMails();
        for (int i = 0; i < 40; i++) { int n = i; all.add(pool.submit(() -> deliver("n" + n))); }
        for (Future<?> f : all) f.get();
        pool.shutdown();
        eq(40, new HashSet<>(subjects(store)).size(), "40 mails of 8 threads at once");
    }

    // ---------------------------------------------------------------------------------------------

    private static void runs() throws Exception {
        List<String> keys = Activity.taskKeys(Java8.listOf("clean", "report", "clean"));
        eq(3, new HashSet<>(keys).size(), "two tasks of one name have two keys");
        eq(keys.subList(0, 2), Activity.taskKeys(Java8.listOf("clean", "report")), "which another task doesn't change");
        eq("0:clean", Activity.taskId(0, "clean"), "an id");
        Path cache = cache();
        Activity store = new Activity(cache);
        eq(Collections.emptyMap(), store.runs(), "none yet");
        eq(Collections.emptyList(), names(cache), "and reading makes no folder");
        long at = Activity.now();
        Activity.Run run = store.runStarted(keys.get(0));
        Activity.TaskState going = store.runs().get(keys.get(0));
        ok(going.running && going.last == null, "it runs, and none has ended");
        Activity.Run second = store.runStarted(keys.get(0));
        run.ended(Activity.LastRun.ended(at, 1_234_567, new IllegalStateException("redis://app:S3cr/et@1@h")), keys);
        Activity.TaskState state = store.runs().get(keys.get(0));
        ok(state.running, "the second one still runs");
        eq(Java8.linkedMap("startedAt", at / 1_000_000, "status", "failed", "durationMs", 1.23, "error", "redis://" + DOTS + "@h"), state.last.toMap(), "the first one failed");
        second.ended(Activity.LastRun.ended(at, 5_000_000, null), keys);
        state = store.runs().get(keys.get(0));
        ok(!state.running && state.last.status().equals("ran") && state.last.durationMs == 5.0, "the last one ran");
        eq(Java8.listOf("studio", "studio/runs", "studio/schedule.json", "studio/schedule.lock"), names(cache), "no marks are left");

        // The run that started last counts, whichever ended last
        Activity.Run early = store.runStarted(keys.get(1)), late = store.runStarted(keys.get(1));
        late.ended(Activity.LastRun.ended(at, 1, null), keys);
        early.ended(Activity.LastRun.ended(at, 1, new RuntimeException("earlier")), keys);
        eq("ran", store.runs().get(keys.get(1)).last.status(), "of two at once the one that started last");
        store.runStarted(keys.get(2)).ended(Activity.LastRun.ended(at, 1, null), keys.subList(0, 1));
        eq(Collections.singleton(keys.get(0)), store.runs().keySet(), "tasks that are gone are forgotten");

        Path file = cache.resolve("studio/schedule.json");
        String good = "{\"at\":\"1700000000000000-0000000a\",\"status\":\"ran\",\"durationMs\":null,\"error\":null}";
        Java8.writeString(file, "{\"a\":" + good + ",\"b\":7,\"c\":{\"at\":\"soon\",\"status\":\"ran\"},\"d\":{\"at\":\"1700000000000000-0000000a\",\"status\":\"failed\"},"
            + "\"e\":{\"at\":\"1700000000000000-0000000a\",\"status\":\"ran\",\"error\":\"x\"},\"f\":{\"at\":\"1700000000000000-0000000a\",\"status\":\"skipped\"}}");
        eq(Collections.singleton("a"), store.runs().keySet(), "what can't be read isn't there");
        eq(null, store.runs().get("a").last.durationMs, "a time that isn't known");
        Java8.writeString(file, "nonsense");
        store.runStarted(keys.get(0)).ended(Activity.LastRun.ended(at, 1, null), keys);
        eq(1, store.runs().size(), "a file that can't be read is replaced");

        // Another process has the list for a moment, or for longer than a task is held up for
        Activity.Run brief = store.runStarted(keys.get(1));
        Activity.Lock list = Activity.lock(cache.resolve("studio/schedule.lock"));
        Thread other = new Thread(() -> {
            try { Thread.sleep(200); } catch (InterruptedException stop) { /* given back at once */ }
            list.close();
        });
        other.start();
        brief.ended(Activity.LastRun.ended(at, 1, null), keys);
        other.join();
        ok(store.runs().containsKey(keys.get(1)), "a run that ended meanwhile is noted all the same");
        Activity.Lock longer = Activity.lock(cache.resolve("studio/schedule.lock"));
        long start = System.nanoTime();
        store.runStarted(keys.get(2)).ended(Activity.LastRun.ended(at, 1, null), keys);
        ok(System.nanoTime() - start < 5_000_000_000L, "the task isn't held up");
        longer.close();
        ok(!store.runs().containsKey(keys.get(2)), "and goes without");

        // Many tasks that end at once
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 12; i++) many.add(String.format("%040x", i));
        ExecutorService pool = Executors.newFixedThreadPool(12);
        List<Future<?>> all = new ArrayList<>();
        for (String key : many) all.add(pool.submit(() -> store.runStarted(key).ended(Activity.LastRun.ended(at, 1, null), many)));
        for (Future<?> f : all) f.get();
        pool.shutdown();
        ok(store.runs().size() >= 11, "their results are all kept: " + store.runs().size());
    }

    /** In a process of its own: starts a run and waits to be killed. */
    private static void hold(Path cache, String key) throws Exception {
        Activity store = new Activity(cache);
        Runnable once = store.once(key);
        ok(once != null && store.runStarted(key) != null, "the run is noted");
        System.out.println("holding");
        System.out.flush();
        System.in.read();
    }

    private static void runsOfOtherProcesses() throws Exception {
        Path cache = cache();
        Activity store = new Activity(cache);
        String key = filled('c', 40);
        Process p = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"),
            ActivityTest.class.getName(), "--hold", cache.toString(), key).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            eq("holding", new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream())).readLine(), "the other process");
            ok(store.runs().get(key).running, "its run is seen");
            ok(store.runs().get(key).running, "also a second time: looking doesn't take its lock away");
            eq(null, store.once(key), "and its Run now can't be started again");
        } finally {
            p.destroyForcibly().waitFor();
        }
        Activity.TaskState state = store.runs().get(key);
        ok(!state.running, "a process that is gone runs nothing");
        eq("failed The task's process ended before it finished null", state.last.status() + " " + state.last.error + " " + state.last.durationMs, "its run failed");
        Runnable again = store.once(key);
        ok(again != null, "and its lock is free");
        again.run();
        store.runStarted(filled('d', 40)).ended(Activity.LastRun.ended(Activity.now(), 1, null), Java8.listOf(key, filled('d', 40)));
        eq(2, store.runs().size(), "the next run that ends writes it down");
        ok(names(cache).stream().noneMatch(n -> n.endsWith(".run")), "and takes its mark away: " + names(cache));
        Java8.writeString(cache.resolve("studio/runs/9999999999999999-0000000a-" + key + ".run"), "");
        ok(!store.runs().get(key).running && store.runs().get(key).last.startedAt < 9_999_999_999L, "a mark that isn't locked yet says nothing");
    }

    private static void locks() throws Exception {
        Path file = cache().resolve("x.lock");
        Activity.Lock lock = Activity.lock(file);
        eq(null, Activity.lock(file), "one at a time, in this process too");
        lock.close();
        Activity.Lock next = Activity.lock(file);
        ok(next != null, "until it is given back");
        // Another file of the same folder isn't held up, and a folder that isn't there is an error, not a lock
        Activity.lock(file.resolveSibling("y.lock")).close();
        boolean failed = false;
        try { Activity.lock(file.resolveSibling("none").resolve("z.lock")); } catch (java.io.IOException e) { failed = true; }
        ok(failed, "no folder");
        Activity.Lock none = null;
        try { none = Activity.lock(file.resolveSibling("none").resolve("z.lock")); } catch (java.io.IOException e) { /* the same again: it isn't taken for locked */ failed = false; }
        ok(none == null && !failed, "and nothing is remembered as locked by it");
        next.close();
        Path readOnly = Files.createTempFile("lynj-", ".x");
        Runnable free = new Activity(readOnly).once(filled('e', 40)); // its cache folder is a file
        ok(free != null, "where no lock can be made Run now goes on");
        free.run();
    }
}
