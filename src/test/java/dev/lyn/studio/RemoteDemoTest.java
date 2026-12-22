package dev.lyn.studio;

import dev.lyn.env.LynEnv;
import dev.lyn.util.Java8;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Demos of online components: somebody else's code, run apart from the dev server, without its secrets and not for ever. */
public final class RemoteDemoTest {
    private static final AtomicInteger ASSERTIONS = new AtomicInteger();
    private static final String CARD = "public LynNode Card(String title) { int n = state(0); return (<button onClick={() -> { n++; }}>{title} {n}</button>); }";

    private RemoteDemoTest() {}

    public static int runAll() throws Exception {
        ASSERTIONS.set(0);
        LynEnv.set("DEMO_TEST_SECRET", "s3cr3t-of-the-app");
        System.setProperty("demo.test.secret", "s3cr3t-of-the-app");
        ExecutorService pool = Executors.newFixedThreadPool(4); // most of this is waiting for other processes
        try {
            List<Future<Void>> all = new ArrayList<>();
            for (Callable<Void> part : Arrays.<Callable<Void>>asList(
                part(RemoteDemoTest::showsTheDemoOnce), part(RemoteDemoTest::seesNothingOfTheApp), part(RemoteDemoTest::isStoppedWithWhatItStarted),
                part(RemoteDemoTest::canNotFillTheDisk), part(RemoteDemoTest::saysWhatIsWrong), part(RemoteDemoTest::findsChildrenOnJava8),
                part(RemoteDemoTest::isStoppedWhenNobodyWaits), part(RemoteDemoTest::rendersInItsOwnFolder))) all.add(pool.submit(part));
            for (Future<Void> f : all) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof Error) throw (Error) e.getCause();
                    throw e;
                }
            }
        } finally {
            pool.shutdownNow();
            System.clearProperty("demo.test.secret");
            LynEnv.unset("DEMO_TEST_SECRET");
        }
        return ASSERTIONS.get();
    }

    private interface Part { void run() throws Exception; }

    private static Callable<Void> part(Part p) { return () -> { p.run(); return null; }; }

    private static void ok(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
        ASSERTIONS.incrementAndGet();
    }

    private static String fails(String demo, long limitMs, long maxBytes) {
        try {
            RemoteDemo.run("Card Demo", CARD, demo, limitMs, maxBytes);
        } catch (IllegalStateException e) {
            return e.getMessage();
        }
        throw new AssertionError("the demo ran: " + demo);
    }

    private static final long LONG = 60_000, LARGE = 4L * 1024 * 1024;

    private static void showsTheDemoOnce() throws Exception {
        final String demo = "public LynNode Demo() { return (<div><Card title=\"From the demo\" /><i>{String.valueOf(System.nanoTime())}</i></div>); }";
        ExecutorService two = Executors.newFixedThreadPool(2);
        Future<String> a = two.submit(() -> RemoteDemo.page("Card & Co Demo", CARD, demo)), b = two.submit(() -> RemoteDemo.page("Card & Co Demo", CARD, demo));
        String page = a.get();
        two.shutdown();
        ok(page.contains("From the demo") && page.contains("padding:16px") && page.contains("<title>Card &amp; Co Demo</title>"), "the page: " + page);
        ok(page.contains("__lyn.register(\"Card\""), "with the component's own events");
        ok(page.equals(b.get()), "asked for twice at once, it ran once");
        ok(page.equals(RemoteDemo.page("Card & Co Demo", CARD, demo)), "and not again");
        ok(!page.equals(RemoteDemo.page("Card & Co Demo", CARD + "\n", demo)), "until the component changes");
    }

    private static void seesNothingOfTheApp() throws Exception {
        String demo = "public LynNode Demo() { return (<pre>{String.join(\"\\n\", new java.util.TreeMap<>(System.getenv()).keySet())}|{String.valueOf(System.getenv())}|"
            + "{String.valueOf(System.getProperties())}|{String.valueOf(dev.lyn.env.LynEnv.get(\"DEMO_TEST_SECRET\"))}|{System.getProperty(\"user.dir\")}|</pre>); }";
        String page = RemoteDemo.run("Card Demo", CARD, demo, LONG, LARGE);
        ok(!page.contains("s3cr3t"), "no value of .env, no property of the dev server");
        String shown = page.substring(page.indexOf("<pre>") + 5);
        Set<String> names = new HashSet<>(Arrays.asList(shown.substring(0, shown.indexOf('|')).replaceAll("<!--.*?-->", "").split("\n")));
        List<String> allowed = Arrays.asList("PATH", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "LYN_JAVA_HOME", "SystemRoot", "SystemDrive", "windir", "PATHEXT", "ComSpec",
            "HOME", "TMPDIR", "TEMP", "TMP");
        for (String name : System.getenv().keySet()) {
            if (!allowed.contains(name) && !name.startsWith("__CF") && !name.startsWith("JAVA_MAIN_CLASS")) ok(!names.contains(name), "the environment has no " + name);
        }
        String home = System.getProperty("user.home");
        ok(names.contains("HOME") && !page.contains("user.home=" + home + ",") && !page.contains("HOME=" + home + ","), "a home folder of its own");
        String[] parts = shown.replaceAll("<!--.*?-->", "").split("\\|");
        Path was = Paths.get(parts[parts.length - 2]);
        ok(was.toString().contains("lyn-studio-demo") && !Files.exists(was), "its folder was a temporary one, and is gone: " + was);
    }

    private static boolean running(String command) throws Exception {
        Process ps = new ProcessBuilder("ps", "-A", "-o", "args=").start();
        boolean found = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(ps.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) if (line.trim().equals(command)) found = true;
        }
        return found;
    }

    private static void isStoppedWithWhatItStarted() throws Exception {
        Path mark = Files.createTempFile("lyn-demo-started", "");
        String said = fails("public LynNode Demo() { try { new ProcessBuilder(\"sleep\", \"86397\").start(); java.nio.file.Files.write(java.nio.file.Paths.get(\""
            + mark + "\"), new byte[] { 1 }); while (System.nanoTime() != 0) Thread.sleep(50); } catch (Exception e) { throw new IllegalStateException(e); } return (<b>x</b>); }", 12_000, LARGE);
        ok(said.equals("The demo was stopped: it took longer than 12 seconds"), said);
        ok(Files.size(mark) == 1, "it had started a program");
        ok(!running("sleep 86397"), "which was stopped with it");
        Files.delete(mark);
    }

    private static void canNotFillTheDisk() {
        String endless = "public LynNode Demo() { while (System.nanoTime() != 0) System.out.println(\"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\"); return (<b>x</b>); }";
        ok(fails(endless, LONG, 200_000).equals("The demo was stopped: it wrote more than 195 KB"), "endless output");
        String large = fails("public LynNode Demo() { return (<b>{String.join(\"\", java.util.Collections.nCopies(300000, \"x\"))}</b>); }", LONG, 200_000);
        ok(large.startsWith("The demo was stopped: "), "a page that is too large: " + large);
    }

    private static void saysWhatIsWrong() {
        String said = fails("public LynNode Demo() { return (<Card title={nothing} />); }", LONG, LARGE);
        ok(said.startsWith("The demo doesn't run: ") && said.contains("nothing") && !said.contains("lyn-studio-demo"), "a mistake in it: " + said);
        said = fails("public LynNode Demo() { if (System.nanoTime() != 0) throw new IllegalStateException(\"no demo today\"); return (<b>x</b>); }", LONG, LARGE);
        ok(said.contains("no demo today"), "an exception: " + said);
        said = fails("public LynNode Demo() { System.exit(0); return (<b>x</b>); }", LONG, LARGE);
        ok(said.equals("The demo doesn't run: it ended without a page"), "one that ends the process: " + said);
        said = fails("public LynNode Demo() { System.exit(7); return (<b>x</b>); }", LONG, LARGE);
        ok(said.equals("The demo doesn't run: it said nothing"), "one that ends it as failed: " + said);
        said = fails("public LynNode Demo() { System.out.println(\"about to stop\"); Runtime.getRuntime().halt(9); return (<b>x</b>); }", LONG, LARGE);
        ok(said.equals("The demo doesn't run: about to stop"), "what it wrote last: " + said);
    }

    private static void findsChildrenOnJava8() throws Exception {
        Process p = new ProcessBuilder("sh", "-c", "sleep 86398 & wait").start();
        String pid;
        try {
            pid = String.valueOf(Process.class.getMethod("pid").invoke(p));
        } catch (NoSuchMethodException java8) {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            pid = String.valueOf(f.get(p));
        }
        List<String> below = Collections.emptyList();
        for (int i = 0; i < 100 && below.isEmpty(); i++) {
            Thread.sleep(50);
            below = RemoteDemo.idsBelow(pid);
        }
        ok(below.size() == 1 && running("sleep 86398"), "ps lists its child: " + below);
        ok(RemoteDemo.descendants(p).size() == 1, "so does the way of this Java");
        ok(!RemoteDemo.idsBelow(p).contains(pid), "itself is not one of them");
        RemoteDemo.kill(below.get(0));
        ok(p.waitFor(10, TimeUnit.SECONDS) && !running("sleep 86398"), "stopped by its id");
        RemoteDemo.kill(below.get(0)); // gone already
        ok(RemoteDemo.descendants(p).isEmpty(), "nothing is left below it");
    }

    private static void isStoppedWhenNobodyWaits() throws Exception {
        final String[] said = { "" };
        Thread t = new Thread(() -> {
            Thread.currentThread().interrupt();
            said[0] = fails("public LynNode Demo() { return (<b>x</b>); }", LONG, LARGE) + Thread.currentThread().isInterrupted();
        });
        t.start();
        t.join(30_000);
        ok(said[0].equals("The demo was stopped: Studio stopped waiting for ittrue"), said[0]);
    }

    /** The other process's side, here in this one. */
    private static void rendersInItsOwnFolder() throws Exception {
        Path dir = Files.createTempDirectory("lyn demo é ").toRealPath();
        Files.createDirectories(dir.resolve("ui"));
        Java8.writeString(dir.resolve("title.txt"), "</title><script>é ☕");
        Java8.writeString(dir.resolve("ui/component.lynj"), CARD);
        Java8.writeString(dir.resolve("ui/demo.lynj"), "public LynNode ShowCard() { return (<Card title=\"named otherwise\" />); }");
        ok(RemoteDemo.render(dir) == 0, "a demo component with another name");
        String page = Java8.readString(dir.resolve("page.html"));
        ok(page.contains("named otherwise") && page.contains("<title>&lt;/title&gt;&lt;script&gt;é ☕</title>"), page);
        Java8.writeString(dir.resolve("ui/demo.lynj"), "// nothing here\n");
        ok(RemoteDemo.render(dir) == 1, "a file without a component");
        Files.delete(dir.resolve("title.txt"));
        ok(RemoteDemo.render(dir) == 1, "a folder that isn't complete");
    }
}
