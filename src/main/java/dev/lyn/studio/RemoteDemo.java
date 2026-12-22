package dev.lyn.studio;

import dev.lyn.LynConfig;
import dev.lyn.LynProject;
import dev.lyn.LynProject.PageRoute;
import dev.lyn.ui.UiKit;
import dev.lyn.util.Java8;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Runs the demo of a component from the online registry, which is somebody else's code: never in the dev server's own
 * process, but in a Java process of its own. That process gets no value of .env and no other setting of the app (only the
 * few environment variables Java itself needs), a temporary folder that is deleted afterwards, a minute, and room for
 * 4 MB of output. It still runs as the developer's user, so it can read what they can: a demo is code to trust before
 * it is opened.
 *
 * <p>Studio shows the page it makes in a sandboxed frame.
 */
public final class RemoteDemo {
    private static final int SECONDS = 60;
    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final int KEPT = 16;
    /** The environment variables passed on: what a Java process needs, nothing that could hold a secret. */
    private static final List<String> ENVIRONMENT = Arrays.asList("PATH", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "LYN_JAVA_HOME",
        "SystemRoot", "SystemDrive", "windir", "PATHEXT", "ComSpec");
    private static final String PAGE = "page.html", LOG = "log.txt";
    private static final Object ONE_AT_A_TIME = new Object();
    /** The pages made last, so that opening a demo again (or twice at once) runs nothing. */
    private static final Map<String, String> PAGES = new LinkedHashMap<String, String>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > KEPT; }
    };

    private RemoteDemo() {}

    /** The HTML page that shows {@code demo}, .lynj code that uses the component in {@code component}. */
    public static String page(String title, String component, String demo) {
        String key = String.join("\0", title, component, demo);
        synchronized (ONE_AT_A_TIME) {
            String page = PAGES.get(key);
            if (page == null) PAGES.put(key, page = run(title, component, demo, SECONDS * 1000L, MAX_BYTES));
            return page;
        }
    }

    private static final String NOBODY_WAITS = "Studio stopped waiting for it";

    static String run(String title, String component, String demo, long limitMs, long maxBytes) {
        Path dir = null;
        try {
            // The real path: a compiler and a demo would see two when the temporary folder is a symlink
            dir = Files.createTempDirectory("lyn-studio-demo").toRealPath();
            Path ui = Files.createDirectories(dir.resolve("ui")), tmp = Files.createDirectories(dir.resolve("tmp"));
            Java8.writeString(ui.resolve("component.lynj"), component);
            Java8.writeString(ui.resolve("demo.lynj"), demo);
            Java8.writeString(dir.resolve("title.txt"), title);

            ProcessBuilder pb = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-Djava.io.tmpdir=" + tmp, "-Duser.home=" + tmp, "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8",
                "-Xmx512m", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData",
                "-cp", framework(), RemoteDemo.class.getName(), dir.toString());
            pb.environment().clear();
            for (String name : ENVIRONMENT) if (System.getenv(name) != null) pb.environment().put(name, System.getenv(name));
            for (String name : new String[] { "HOME", "TMPDIR", "TEMP", "TMP" }) pb.environment().put(name, tmp.toString());
            Path log = dir.resolve(LOG), page = dir.resolve(PAGE);
            pb.directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());

            Process p = pb.start();
            p.getOutputStream().close();
            String stopped = null;
            Set<Object> started = new LinkedHashSet<>();
            long until = System.nanoTime() + limitMs * 1_000_000L;
            try {
                while (stopped == null && !p.waitFor(100, TimeUnit.MILLISECONDS)) {
                    started.addAll(descendants(p)); // what outlives the process could not be found any more
                    if (System.nanoTime() > until) stopped = "it took longer than " + limitMs / 1000 + " seconds";
                    else if (size(log) + size(page) > maxBytes) stopped = "it wrote more than " + maxBytes / 1024 + " KB";
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                stopped = NOBODY_WAITS;
            } finally {
                started.addAll(descendants(p));
                p.destroyForcibly();
                for (Object child : started) kill(child);
            }
            if (stopped == null && size(page) > maxBytes) stopped = "its page is larger than " + maxBytes / 1024 + " KB";
            if (stopped != null) throw new IllegalStateException("The demo was stopped: " + stopped);
            if (p.exitValue() != 0) throw new IllegalStateException("The demo doesn't run: " + problem(log, dir));
            if (!Files.exists(page)) throw new IllegalStateException("The demo doesn't run: it ended without a page");
            return Java8.readString(page);
        } catch (IOException e) {
            // Java 8 can notice the interrupt while it writes the files
            throw new IllegalStateException(Thread.currentThread().isInterrupted() ? "The demo was stopped: " + NOBODY_WAITS : "The demo could not be run: " + e.getMessage(), e);
        } finally {
            if (dir != null) deleteTree(dir);
        }
    }

    /** Where the classes of lyn-java itself are: the demo gets those, not the app's libraries. */
    private static String framework() {
        try {
            return Paths.get(RemoteDemo.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (Exception insideAnotherArchive) {
            return System.getProperty("java.class.path");
        }
    }

    private static long size(Path file) {
        try { return Files.size(file); } catch (IOException notThereYet) { return 0; }
    }

    /** What the process said last, without the temporary folder's name. */
    private static String problem(Path log, Path dir) throws IOException {
        String said = Java8.readString(log).trim();
        int from = said.lastIndexOf(FAILED);
        said = from >= 0 ? said.substring(from + FAILED.length()) : said.substring(Math.max(0, said.length() - 2000));
        said = said.replace(dir + "/", "").replace(dir.toString(), "").trim();
        return said.isEmpty() ? "it said nothing" : said.length() > 4000 ? said.substring(0, 4000) + "…" : said;
    }

    /**
     * The processes that {@code p} started, and those they started: ProcessHandles on Java 9 and later (by reflection:
     * lyn-java is compiled for Java 8), their ids on Java 8 for Linux and macOS.
     */
    static List<Object> descendants(Process p) {
        try {
            Object handle = Process.class.getMethod("toHandle").invoke(p);
            Object all = Class.forName("java.lang.ProcessHandle").getMethod("descendants").invoke(handle);
            return Arrays.asList(((java.util.stream.Stream<?>) all).toArray());
        } catch (ReflectiveOperationException java8) {
            return new ArrayList<Object>(idsBelow(p));
        }
    }

    static List<String> idsBelow(Process p) {
        List<String> found = new ArrayList<>();
        try {
            java.lang.reflect.Field pid = p.getClass().getDeclaredField("pid");
            pid.setAccessible(true);
            return idsBelow(String.valueOf(pid.get(p)));
        } catch (ReflectiveOperationException | RuntimeException unknown) {
            return found; // Windows
        }
    }

    /** The ids of the processes below one, as {@code ps} lists them. */
    static List<String> idsBelow(String pid) {
        List<String> found = new ArrayList<>(Collections.singletonList(pid));
        Map<String, List<String>> of = new HashMap<>();
        try {
            Process ps = new ProcessBuilder("ps", "-A", "-o", "ppid=", "-o", "pid=").start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(ps.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    String[] pair = line.trim().split("\\s+");
                    if (pair.length == 2) of.computeIfAbsent(pair[0], k -> new ArrayList<>()).add(pair[1]);
                }
            }
        } catch (IOException noSuchProgram) { /* none are found */ }
        for (int i = 0; i < found.size(); i++) found.addAll(of.getOrDefault(found.get(i), Collections.<String>emptyList()));
        found.remove(0);
        return found;
    }

    /** Ends a process {@link #descendants} found. */
    static void kill(Object child) {
        try {
            if (child instanceof String) new ProcessBuilder("kill", "-9", (String) child).start().waitFor();
            else Class.forName("java.lang.ProcessHandle").getMethod("destroyForcibly").invoke(child);
        } catch (IOException | ReflectiveOperationException goneAlready) { /* that is what was wanted */
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void deleteTree(Path dir) {
        try (java.util.stream.Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(f -> {
                try { Files.deleteIfExists(f); } catch (IOException leftForTheSystem) { /* a temporary folder */ }
            });
        } catch (IOException leftForTheSystem) { /* a temporary folder */ }
    }

    // ---------------------------------------------------------------------------------------------
    // In the other process

    private static final String FAILED = "[lyn-demo] ";

    public static void main(String[] args) {
        Thread limit = new Thread(() -> {
            try { Thread.sleep(SECONDS * 1000L); } catch (InterruptedException e) { return; }
            Runtime.getRuntime().halt(3); // the dev server that would have stopped it is gone
        }, "lyn-demo-limit");
        limit.setDaemon(true);
        limit.start();
        // halt: threads and shutdown hooks of the demo must not keep it open
        Runtime.getRuntime().halt(render(Paths.get(args[0])));
    }

    /** Compiles the two files in {@code dir} as an app of their own and writes the demo's page there; the exit code. */
    static int render(Path dir) {
        LynProject one = null;
        try {
            LynConfig cfg = new LynConfig(dir);
            cfg.navigation = "mpa";
            cfg.dev = false;
            cfg.title = Java8.readString(dir.resolve("title.txt"));
            one = new LynProject(cfg).load();
            String name = "Demo";
            if (!one.components().containsKey(name)) {
                List<String> names = UiKit.componentNames(Java8.readString(dir.resolve("ui/demo.lynj")), "demo.lynj");
                if (names.isEmpty()) throw new IllegalArgumentException("the demo's file defines no component");
                name = names.get(0);
            }
            PageRoute route = new PageRoute("/", Pattern.compile("/"), Collections.<String>emptyList(), name, Collections.<String>emptyList(), "", true);
            String html = one.renderPage(route, Collections.<String, String>emptyMap(), "/", Collections.<String, String>emptyMap(), null).html();
            Java8.writeString(dir.resolve(PAGE), html.replaceFirst("<body(?=[ >])",
                "<body style=\"margin:0;padding:16px;background:#f8fafc;font-family:ui-sans-serif,system-ui,sans-serif\""));
            return 0;
        } catch (Throwable e) {
            System.err.println(FAILED + (e.getMessage() != null ? e.getMessage() : e.toString()));
            return 1;
        } finally {
            if (one != null) one.close();
        }
    }
}
