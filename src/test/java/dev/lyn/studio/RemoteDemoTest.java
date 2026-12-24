package dev.lyn.studio;

import dev.lyn.LynConfig;
import dev.lyn.env.LynEnv;
import dev.lyn.ui.UiKit;
import dev.lyn.util.Java8;

import java.io.PrintStream;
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
            // These change System.err: one after the other
            mayOnlyCompute();
            knowsLynBase();
            readsOnlyClasses();
            rendersInItsOwnFolder();
            needsASandbox();
            if (SANDBOX == null && System.getenv("CI") == null) {
                System.err.println("[RemoteDemoTest] this system has no sandbox: the tests that run a demo are left out");
                return ASSERTIONS.get();
            }
            ok(SANDBOX != null, "CI has a sandbox (on Linux: apt-get install bubblewrap)");
            List<Future<Void>> all = new ArrayList<>();
            for (Callable<Void> part : Arrays.<Callable<Void>>asList(
                part(RemoteDemoTest::showsTheDemoOnce), part(RemoteDemoTest::theSystemHoldsBack), part(RemoteDemoTest::saysTheLimits),
                part(RemoteDemoTest::hasNothingOfTheApp), part(RemoteDemoTest::isStopped), part(RemoteDemoTest::saysWhatIsWrong),
                part(RemoteDemoTest::isStoppedWhenNobodyWaits))) all.add(pool.submit(part));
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

    /** What a demo may use: whatever isn't on the list, by whatever way it is named. */
    private static void mayOnlyCompute() throws Exception {
        String[][] refused = {
            { "java.lang.System.getenv", "String.valueOf(System.getenv())" },
            { "java.lang.System.getProperty", "System.getProperty(\"user.home\")" },
            { "java.lang.System.exit", "text(() -> System.exit(0))" },
            { "java.lang.System.load", "text(() -> System.load(\"/tmp/x.dylib\"))" },
            { "java.lang.System.setOut", "text(() -> System.setOut(null))" },
            { "java.lang.Runtime", "text(() -> { try { Runtime.getRuntime().exec(\"id\"); } catch (Exception e) { } })" },
            { "java.lang.Runtime", "text(Runtime.getRuntime()::gc)" },
            { "java.lang.ProcessBuilder", "text(() -> { try { new ProcessBuilder(\"id\").start(); } catch (Exception e) { } })" },
            { "java.lang.Thread", "text(() -> new Thread(() -> { }).start())" },
            { "java.lang.Class.forName", "text(() -> { try { Class.forName(\"java.lang.Runtime\"); } catch (Exception e) { } })" },
            { "java.lang.Class.getMethods", "String.valueOf(String.class.getMethods().length)" },
            { "java.lang.Class.getClassLoader", "String.valueOf(getClass().getClassLoader())" },
            { "java.lang.Class.getResource", "String.valueOf(getClass().getResource(\"/\"))" },
            { "java.lang.ClassLoader", "String.valueOf(ClassLoader.getSystemClassLoader())" },
            { "java.lang.invoke.MethodHandles.lookup", "String.valueOf(java.lang.invoke.MethodHandles.lookup())" },
            { "java.lang.reflect.Array", "String.valueOf(java.lang.reflect.Array.getLength(new int[2]))" },
            { "java.io.File", "String.valueOf(new java.io.File(\"/\").list().length)" },
            { "java.io.File", "String.valueOf(new java.io.File[0].length)" },
            { "java.io.FileReader", "text(() -> { try { new java.io.FileReader(\"/etc/passwd\"); } catch (Exception e) { } })" },
            { "java.io.PrintStream with new", "text(() -> { try { new java.io.PrintStream(\"out.txt\"); } catch (Exception e) { } })" },
            { "java.io.PrintStream.close", "text(() -> System.err.close())" },
            { "java.util.Formatter", "text(() -> { try { new Formatter(\"out.txt\"); } catch (Exception e) { } })" },
            { "java.util.Scanner", "new Scanner(\"a b\").next()" },
            { "java.util.ServiceLoader", "String.valueOf(ServiceLoader.load(Runnable.class))" },
            { "java.util.Timer", "text(() -> new Timer())" },
            { "java.util.concurrent.Executors", "String.valueOf(java.util.concurrent.Executors.newCachedThreadPool())" },
            { "java.nio.file.Paths", "String.valueOf(java.nio.file.Paths.get(\"/\"))" },
            { "java.net.URI", "java.net.URI.create(\"http://127.0.0.1/\").getHost()" },
            { "java.net.Socket", "text(() -> { try { new java.net.Socket(\"127.0.0.1\", 8080); } catch (Exception e) { } })" },
            { "javax.script.ScriptEngineManager", "String.valueOf(new javax.script.ScriptEngineManager())" },
            { "dev.lyn.env.LynEnv", "LynEnv.get(\"DEMO_TEST_SECRET\")" },
            { "dev.lyn.db.LynDb", "String.valueOf(LynDb.hasConnection())" },
            { "dev.lyn.http.LynApp", "String.valueOf(LynApp.class)" },
            { "dev.lyn.util.Java8.httpRequest", "text(() -> { try { dev.lyn.util.Java8.httpRequest(\"GET\", \"http://127.0.0.1/\", null, null, 1); } catch (Exception e) { } })" },
            { "dev.lyn.runtime.Page.request", "String.valueOf(Page.request())" },
            // What the generated class inherits, asked of itself, of a class of the demo and through a reference
            { "dev.lyn.runtime.LynBase.env", "env(\"HOME\", \"\")" },
            { "dev.lyn.runtime.LynBase.dispatchJob", "dispatchJob(\"x\", null)" },
            { "dev.lyn.runtime.LynBase.env", "home()" },
            { "dev.lyn.runtime.LynBase.env", "grandchild()" },
            { "dev.lyn.runtime.LynBase.env", "ask(LynBase::env)" },
        };
        String home = "private static String home() { class Mine extends LynBase { String env(int other) { return \"\"; } String home() { return env(\"HOME\", \"\"); } } return new Mine().home(); }\n", extra = "private static String text(Runnable r) { r.run(); return \"ran\"; }\n"
            + "private static String ask(java.util.function.BinaryOperator<String> of) { return of.apply(\"HOME\", \"\"); }\n";
        // (asked of a class of the demo whose parent is one too)
        String grandchild = "private static String grandchild() { class A extends LynBase { } class B extends A { String ask() { return this.env(\"HOME\", \"\"); } } return new B().ask(); }\n";
        Path dir = project(CARD);
        for (String[] r : refused) {
            Java8.writeString(dir.resolve("ui/demo.lynj"), (r[1].equals("home()") ? home : r[1].equals("grandchild()") ? grandchild : extra) + "public LynNode Demo() { return (<b>{" + r[1] + "}</b>); }");
            String said = rendersNothing(dir);
            ok(said.equals("[lyn-demo] a demo may not use " + r[0]), r[1] + ": " + said);
        }
        Java8.writeString(dir.resolve("ui/demo.lynj"), "public LynNode Demo() { return (<b>x</b>); }");
        Java8.writeString(dir.resolve("ui/component.lynj"), "private static final String HOME = System.getenv(\"HOME\");\n" + CARD);
        ok(rendersNothing(dir).contains("java.lang.System.getenv"), "the component is held to it as the demo is, before a field of it is set");

        // And what components do use
        String[] fine = {
            "String.format(Locale.ROOT, \"%.2f\", Math.sqrt(2)) + \"x\".repeat(1).length() + UUID.randomUUID()".replace("\"x\".repeat(1).length()", "1"),
            "Arrays.asList(3, 1, 2).stream().sorted(Comparator.reverseOrder()).map(String::valueOf).collect(java.util.stream.Collectors.joining(\",\"))",
            "java.time.LocalDate.of(2026, 1, 5).format(java.time.format.DateTimeFormatter.ofPattern(\"d MMM yyyy\", Locale.ENGLISH)) + new java.math.BigDecimal(\"1.10\")",
            "shown() + new int[] { 1, 2 }.clone().length + String[].class.getSimpleName()",
            "upper(join(\", \", listOf(1, 2))) + validate(mapOf(\"n\", 1), stringMap(\"n\", \"required\")) + java.time.DayOfWeek.valueOf(\"MONDAY\").ordinal()",
            "text(() -> { System.out.println(\"a\"); System.err.printf(\"%d\", 1); try { throw new IllegalStateException(\"x\"); } catch (RuntimeException e) { e.printStackTrace(); } })",
            "java.net.URLEncoder.encode(\"a b\") + new String(Base64.getEncoder().encode(\"x\".getBytes(java.nio.charset.StandardCharsets.UTF_8))) + dev.lyn.json.LynJson.stringify(listOf(1))",
        };
        extra = "private static String shown() { class Mine extends HashMap<String, Integer> { String env(String a, String b) { return a + b; } String shown() { put(\"a\", 1); return env(\"a\", \"b\") + size() + getOrDefault(\"a\", 0); } } return new Mine().shown(); }\n"
            + "private static String text(Runnable r) { r.run(); return \"ran\"; }\n";
        Java8.writeString(dir.resolve("ui/component.lynj"), CARD);
        PrintStream err = System.err;
        for (String f : fine) {
            Java8.writeString(dir.resolve("ui/demo.lynj"), extra + "public LynNode Demo() { return (<b>{" + f + "}</b>); }");
            String page;
            java.io.ByteArrayOutputStream said = new java.io.ByteArrayOutputStream();
            synchronized (err) {
                System.setErr(new PrintStream(said));
                try { page = RemoteDemo.render(dir, () -> { }); } finally { System.setErr(err); }
            }
            ok(page != null, f + ": " + said);
        }

        // Every component of the UI kit could be offered online
        for (String name : UiKit.catalog().keySet()) {
            LynConfig cfg = new LynConfig(Files.createTempDirectory("lyn-kit-").toRealPath());
            UiKit.add(name, Files.createDirectories(cfg.root.resolve("ui")), false);
            new dev.lyn.LynProject(cfg).inMemory(DemoRules::check).load().close();
            ok(!Files.exists(cfg.cacheDir), name + " passes, and its build wrote nothing");
        }
    }

    /** A helper that is added to LynBase has to be put on the list, or here because it isn't for a demo. */
    private static void knowsLynBase() {
        Set<String> not = new TreeSet<>(), expected = new TreeSet<>(Arrays.asList("env", "dispatchJob", "jobProgress", "emitEvent"));
        for (java.lang.reflect.Method m : dev.lyn.runtime.LynBase.class.getDeclaredMethods()) {
            if ((m.getModifiers() & (java.lang.reflect.Modifier.PUBLIC | java.lang.reflect.Modifier.PROTECTED)) == 0 || m.isSynthetic()) continue;
            if (!DemoRules.allows("dev.lyn.runtime.LynBase", m.getName())) not.add(m.getName());
        }
        ok(not.equals(expected), "what a demo can't use of LynBase: " + not);
    }

    private static void readsOnlyClasses() {
        for (byte[] junk : new byte[][] { {}, new byte[20], { (byte) 0xca, (byte) 0xfe, (byte) 0xba, (byte) 0xbe, 0, 0, 0, 52, 0, 2, 99 } }) {
            try {
                DemoRules.check(Collections.singletonMap("X", junk));
                throw new AssertionError("a class that isn't one was let through");
            } catch (IllegalArgumentException e) {
                ok(e.getMessage().startsWith("a class of the demo can't be read"), e.getMessage());
            }
        }
    }

    // What the process and the system hold back, tried by code that isn't held to the list

    private static List<String> probe(Path dir, String... what) throws Exception {
        String home = Paths.get(System.getProperty("java.home")).toRealPath().toString(),
            classes = Paths.get(DemoProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath().toString();
        List<String> command = new ArrayList<>(RemoteDemo.command(OS, SANDBOX, home, classes, dir.toString()));
        ok(command.remove(command.size() - 1).equals(dir.toString()) && command.remove(command.size() - 1).equals(RemoteDemo.class.getName()), "the program and its folder come last");
        command.add(DemoProbe.class.getName());
        command.addAll(Arrays.asList(what));
        Files.createDirectories(dir.resolve("tmp"));
        Process p = RemoteDemo.process(command, dir).redirectErrorStream(true).start();
        String said = new String(Java8.readAllBytes(p.getInputStream()), StandardCharsets.UTF_8);
        p.waitFor();
        return Arrays.asList(said.trim().split("\n"));
    }

    private static void theSystemHoldsBack() throws Exception {
        Path dir = Files.createTempDirectory("lyn demo \"é\" ").toRealPath(), secret = Files.createTempFile("lyn-demo-secret", "").toRealPath(), written = dir.resolve("written.txt");
        Java8.writeString(secret, "s3cr3t");
        Java8.writeString(dir.resolve("mine.txt"), "mine");
        try (java.net.ServerSocket server = new java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))) {
            String[] what = { "read:" + dir.resolve("mine.txt"), "write:" + written, "write:" + dir.resolve("mine.txt"), "read:" + secret, "connect:" + server.getLocalPort(), "exec:/bin/ls" };
            List<String> said = probe(dir, what);
            ok(said.get(0).equals("read: mine"), "its own folder: " + said);
            for (int i = 1; i < 5; i++) ok(said.get(i).contains(" refused"), what[i] + ": " + said.get(i));
            if (OS.startsWith("Mac")) ok(said.get(5).contains(" refused"), "nor another program: " + said.get(5));
            ok(!Files.exists(written) && Java8.readString(dir.resolve("mine.txt")).equals("mine"), "nothing was written or emptied");
            // The same probe outside of it: these are there to be found
            java.io.ByteArrayOutputStream open = new java.io.ByteArrayOutputStream();
            DemoProbe.probe(new PrintStream(open, true), what[3], what[4]);
            ok(open.toString().trim().replaceAll("\\s+", " ").equals("read: s3cr3t connect: done"), "what is open to it otherwise: " + open);
        }
    }

    /** What the command says for each system, on whatever system this runs. */
    private static void saysTheLimits() {
        List<String> shell = Arrays.asList("/bin/sh", "-c", "ulimit -f 0; ulimit -c 0; exec \"$@\"", "sh");
        String two = "/one.jar" + java.io.File.pathSeparator + "/two.jar";
        List<String> linux = RemoteDemo.command("Linux", "/x/bwrap", "/opt/jdk8/jre", two, "/tmp/d");
        String line = String.join(" ", linux);
        ok(line.startsWith("/x/bwrap --unshare-all --die-with-parent --new-session --proc /proc --dev /dev --ro-bind-try /usr /usr "), "Linux: " + line);
        ok(line.contains(" --ro-bind-try /opt/jdk8 /opt/jdk8 --ro-bind-try /one.jar /one.jar --ro-bind-try /two.jar /two.jar --ro-bind-try /tmp/d /tmp/d --chdir /tmp/d /bin/sh -c "), "what it sees: " + line);
        Set<String> options = new TreeSet<>(linux.subList(1, linux.indexOf("/bin/sh")));
        options.removeIf(o -> !o.startsWith("--"));
        ok(options.equals(new TreeSet<>(Arrays.asList("--unshare-all", "--die-with-parent", "--new-session", "--proc", "--dev", "--ro-bind-try", "--chdir"))), "and nothing it could write to: " + options);
        List<String> java = linux.subList(linux.indexOf("sh") + 1, linux.size());
        ok(linux.subList(linux.indexOf("/bin/sh"), linux.indexOf("sh") + 1).equals(shell), "no file grows");
        ok(java.get(0).equals(Paths.get("/opt/jdk8/jre/bin/java").toString()) && java.contains("-Xmx512m") && java.contains("-XX:MaxMetaspaceSize=256m"), "memory: " + java);
        List<String> mac = RemoteDemo.command("Mac OS X", "/x/sandbox-exec", "/a \"b\"\\c/jre", two, "/tmp/d");
        ok(mac.subList(0, 4).equals(shell) && mac.get(4).equals("/x/sandbox-exec") && mac.get(5).equals("-p"), "macOS: " + mac);
        String profile = mac.get(6);
        for (String rule : new String[] { "(deny network*)", "(deny process-fork)", "(deny process-exec*)", "(deny file-write*)", "(allow file-write* (literal \"/dev/null\"))", "(deny file-read-data)" }) {
            ok(profile.contains("\n" + rule + "\n"), rule);
        }
        ok(profile.contains("(subpath \"/a \\\"b\\\"\\\\c\") (subpath \"/one.jar\") (subpath \"/two.jar\") (subpath \"/tmp/d\"))"), "what may be read: " + profile);
    }

    private static final String OS = System.getProperty("os.name");
    /** This system's sandbox. CI has one on every system it tests on, so there these tests fail rather than run less. */
    private static final String SANDBOX = RemoteDemo.sandbox(OS, RemoteDemo.MAC_SANDBOX, RemoteDemo.LINUX_SANDBOX);

    /** Without a sandbox somebody else's code isn't run at all. */
    private static void needsASandbox() throws Exception {
        String there = Paths.get(System.getProperty("java.home"), "bin", OS.startsWith("Windows") ? "java.exe" : "java").toString(), none = "/no/such/program";
        Object[][] systems = { { "Mac OS X", there, none, there }, { "Mac OS X", none, there, null }, { "Linux", none, there, there }, { "Linux", there, none, null },
            { "Windows 11", there, there, null }, { "FreeBSD", there, there, null }, { "Linux", none, Files.createTempFile("bwrap", "").toString(), null } };
        for (Object[] s : systems) {
            if (OS.startsWith("Windows") && s[2].toString().contains("bwrap")) continue; // every file is a program there
            ok(Objects.equals(s[3], RemoteDemo.sandbox((String) s[0], (String) s[1], (String) s[2])), Arrays.toString(s));
        }
        for (String os : new String[] { "Linux", "Windows 11", OS }) {
            try {
                RemoteDemo.run("Card Demo", CARD, "public LynNode Demo() { return (<b>x</b>); }", LONG, LARGE, os, null);
                throw new AssertionError("it ran without a sandbox");
            } catch (IllegalStateException e) {
                ok(e.getMessage().equals(RemoteDemo.NO_SANDBOX) && e.getMessage().contains("aren't run on this system") && e.getMessage().contains("/usr/bin/bwrap"), e.getMessage());
            }
        }
        // One that doesn't start (Linux may keep bubblewrap from making its namespaces) is an answer too, not a demo without it
        try {
            RemoteDemo.run("Card Demo", CARD, "public LynNode Demo() { return (<b>x</b>); }", LONG, LARGE, OS, "/usr/bin/false");
            throw new AssertionError("it ran without a sandbox");
        } catch (IllegalStateException e) {
            ok(e.getMessage().startsWith("The demo "), e.getMessage());
        }
    }

    private static void hasNothingOfTheApp() throws Exception {
        List<String> said = probe(Files.createTempDirectory("lyn-demo-").toRealPath(), "property:demo.test.secret", "property:user.home", "env:");
        ok(said.get(0).equals("property: null") && said.get(1).contains("lyn-demo-"), "no property of the dev server, a home of its own: " + said);
        Set<String> names = new TreeSet<>(Arrays.asList(said.get(2).substring(5).split(",")));
        names.removeIf(n -> n.startsWith("__CF") || n.startsWith("JAVA_MAIN_CLASS") || n.equals("PWD") || n.equals("SHLVL") || n.equals("_") || n.equals("OLDPWD")); // (the system's and the shell's own)
        ok(names.contains("HOME") && names.contains("PATH"), "what Java needs: " + names);
        names.removeAll(Arrays.asList("PATH", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "LYN_JAVA_HOME", "SystemRoot", "SystemDrive", "windir", "PATHEXT", "ComSpec", "HOME", "TMPDIR", "TEMP", "TMP"));
        ok(names.isEmpty(), "nothing else of the environment: " + names);
    }

    private static void isStopped() {
        String endless = "public LynNode Demo() { while (System.nanoTime() != 0) { WHAT } return (<b>x</b>); }";
        ok(fails(endless.replace("WHAT", ""), LONG, LARGE).equals("The demo was stopped: it took longer than 10 seconds"), "its own code has 10 seconds");
        ok(fails(endless.replace("WHAT", ""), 1500, LARGE).equals("The demo was stopped: it took longer than 1 seconds"), "and Studio its own limit");
        ok(fails(endless.replace("WHAT", "System.out.println(\"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\");"), LONG, 200_000).equals("The demo was stopped: it wrote more than 195 KB"), "endless output");
        String large = fails("public LynNode Demo() { return (<b>{String.join(\"\", java.util.Collections.nCopies(300000, \"x\"))}</b>); }", LONG, 200_000);
        ok(large.equals("The demo was stopped: it wrote more than 195 KB"), "a page that is too large: " + large);
        String memory = fails("public LynNode Demo() { List<long[]> all = new ArrayList<>(); while (System.nanoTime() != 0) all.add(new long[1 << 20]); return (<b>{all.size()}</b>); }", LONG, LARGE);
        ok(memory.contains("heap space"), "endless memory: " + memory);
    }

    private static void saysWhatIsWrong() {
        String said = fails("public LynNode Demo() { return (<Card title={nothing} />); }", LONG, LARGE);
        ok(said.startsWith("The demo doesn't run: ") && said.contains("nothing") && !said.contains("lyn-studio-demo"), "a mistake in it: " + said);
        said = fails("public LynNode Demo() { if (System.nanoTime() != 0) throw new IllegalStateException(\"no demo today\"); return (<b>x</b>); }", LONG, LARGE);
        ok(said.contains("no demo today"), "an exception: " + said);
        said = fails("public LynNode Demo() { return (<b>{String.valueOf(System.getenv())}</b>); }", LONG, LARGE);
        ok(said.equals("The demo doesn't run: a demo may not use java.lang.System.getenv"), "what it may not do: " + said);
        String page = RemoteDemo.run("Card Demo", CARD, "public LynNode Demo() { System.out.println(\"printed\"); return (<b>é ☕</b>); }", LONG, LARGE);
        ok(page.contains("é ☕") && !page.contains("printed"), "what it prints isn't in its page");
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

    private static Path project(String component) throws Exception {
        Path dir = Files.createTempDirectory("lyn demo é ").toRealPath();
        Files.createDirectories(dir.resolve("ui"));
        Java8.writeString(dir.resolve("title.txt"), "</title><script>é ☕");
        Java8.writeString(dir.resolve("ui/component.lynj"), component);
        return dir;
    }

    /** What stderr says about a folder that gives no page. */
    private static String rendersNothing(Path dir) {
        java.io.ByteArrayOutputStream said = new java.io.ByteArrayOutputStream();
        PrintStream err = System.err;
        System.setErr(new PrintStream(said));
        try {
            boolean[] started = { false };
            String page = RemoteDemo.render(dir, () -> started[0] = true);
            if (page != null || started[0] && said.toString().contains("may not use")) throw new AssertionError("it ran: " + page);
        } finally {
            System.setErr(err);
        }
        return said.toString().trim();
    }

    /** The other process's side, here in this one. */
    private static void rendersInItsOwnFolder() throws Exception {
        Path dir = project(CARD);
        Java8.writeString(dir.resolve("ui/demo.lynj"), "public LynNode ShowCard() { return (<Card title=\"named otherwise\" />); }");
        String page = RemoteDemo.render(dir, () -> { });
        ok(page.contains("named otherwise") && page.contains("<title>&lt;/title&gt;&lt;script&gt;é ☕</title>"), "a demo component with another name: " + page);
        Java8.writeString(dir.resolve("ui/demo.lynj"), "// nothing here\n");
        ok(rendersNothing(dir).contains("defines no component"), "a file without a component");
        Files.delete(dir.resolve("title.txt"));
        ok(rendersNothing(dir).contains("title.txt"), "a folder that isn't complete");
    }
}
