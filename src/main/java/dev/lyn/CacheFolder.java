package dev.lyn;

import dev.lyn.util.LogText;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What {@code lynj clear} deletes. lyn.json's "cache" can name any folder, also one with the app or with somebody else's
 * files in it: a folder that holds something of the app is refused, one named .lyn-cache goes whole, and of any other
 * only the files that Lyn makes there. Links are removed, never followed.
 */
final class CacheFolder {
    private static final String NAME = ".lyn-cache";
    /** {@code lynj cache} writes F_*.java, Studio's list of online components remote-ui-*.json, and private files begin as .lyn-*.tmp. */
    private static final Pattern FILES = Pattern.compile("F_(?:\\d+_\\d+_[0-9a-f]{8}|[0-9a-f]{12})\\.java|remote-ui-[0-9a-f]{64}\\.json|\\.lyn-\\d+\\.tmp");
    /** The folder studio/ (see studio.Activity). An app can have one too: only files with these names go. */
    private static final Pattern STUDIO = Pattern.compile("on\\.json|schedule\\.json|schedule\\.lock|\\.lyn-\\d+\\.tmp");
    private static final Pattern MAIL = Pattern.compile("\\d{16}-[0-9a-f]{8}\\.json|\\.lyn-\\d+\\.tmp");
    private static final Pattern RUNS = Pattern.compile("\\d{16}-[0-9a-f]{8}-[0-9a-f]{40}\\.run|[0-9a-f]{40}\\.lock");

    private final List<String> stuck = new ArrayList<>();

    private CacheFolder() {}

    /** @throws IllegalStateException when nothing was deleted, or not everything; the message says why */
    static void clear(LynConfig cfg) {
        String written = "lyn.json's \"cache\" is " + LogText.line(cfg.cacheAsWritten());
        CacheFolder run = new CacheFolder();
        try {
            Path real;
            try {
                real = cfg.cacheDir.toRealPath();
            } catch (NoSuchFileException none) {
                return;
            }
            String held = heldBy(real, cfg);
            if (held != null) throw new IllegalStateException(written + ", which holds " + LogText.line(held) + ": nothing was deleted");
            if (!Files.isDirectory(real)) throw new IllegalStateException(written + ", which isn't a folder: nothing was deleted");

            if (real.getFileName().toString().equals(NAME)) {
                for (Path p : run.list(real)) run.tree(p);
            } else {
                run.files(real, FILES);
                Path studio = real.resolve("studio");
                run.folder(studio.resolve("mail"), studio, MAIL);
                run.folder(studio.resolve("runs"), studio, RUNS);
                run.folder(studio, studio, STUDIO);
            }
            // A link stays, and so does the folder it leads to
            if (!Files.isSymbolicLink(cfg.cacheDir) && run.list(real).isEmpty()) run.delete(real);
        } catch (IOException e) {
            throw new IllegalStateException("Can't read the cache folder " + LogText.line(String.valueOf(e.getMessage())) + ": not everything was deleted", e);
        }
        if (!run.stuck.isEmpty()) throw new IllegalStateException("Couldn't delete " + LogText.line(String.join(", ", run.stuck)));
    }

    /** What of the app is in this folder, or is this folder; null when nothing is. */
    private static String heldBy(Path folder, LynConfig cfg) throws IOException {
        if (holds(folder, cfg.root)) return "the app itself";
        List<Path> own = new ArrayList<>(cfg.sourceDirs());
        own.add(cfg.uiDir);
        own.addAll(cfg.moreSources);
        own.addAll(Arrays.asList(cfg.publicDir, cfg.migrationsDir, cfg.database));
        for (String name : new String[] { "app", "src", "storage", "lyn.json", ".git" }) own.add(cfg.root.resolve(name));
        for (Path p : own) {
            if (p == null || !holds(folder, p)) continue;
            Path at = p.toAbsolutePath().normalize();
            return "the app's " + (at.startsWith(cfg.root) ? cfg.root.relativize(at) : at);
        }
        return null;
    }

    /**
     * Whether {@code thing} is this folder or lies in it, as written or with links resolved. The file system compares, so
     * upper and lower case count where they do there. A thing that doesn't exist yet counts by the folders above it that do.
     */
    private static boolean holds(Path folder, Path thing) throws IOException {
        for (Path p = thing.toAbsolutePath().normalize(); p != null; p = p.getParent()) {
            if (!Files.exists(p)) continue;
            if (Files.isSameFile(folder, p)) return true;
            for (Path r = p.toRealPath(); r != null; r = r.getParent()) if (Files.isSameFile(folder, r)) return true;
        }
        return false;
    }

    private List<Path> list(Path dir) throws IOException {
        try (Stream<Path> all = Files.list(dir)) {
            return all.collect(Collectors.toList());
        }
    }

    /** Deletes a file, a link or a folder with all that is in it. */
    private void tree(Path p) {
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
            try {
                for (Path in : list(p)) tree(in);
            } catch (IOException unreadable) {
                stuck.add(p.toString());
                return;
            }
        }
        delete(p);
    }

    /** Deletes the files of {@code dir} with these names. */
    private void files(Path dir, Pattern names) throws IOException {
        for (Path p : list(dir)) {
            if (names.matcher(p.getFileName().toString()).matches() && !Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) delete(p);
        }
    }

    /** As {@link #files}, and then {@code dir} itself when it is empty. Not when it, or {@code above}, is a link: Lyn makes none. */
    private void folder(Path dir, Path above, Pattern names) throws IOException {
        if (!Files.isDirectory(above, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return;
        files(dir, names);
        if (list(dir).isEmpty()) delete(dir);
    }

    private void delete(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (DirectoryNotEmptyException notAll) {
            if (stuck.isEmpty()) stuck.add(p.toString()); // what is in it was named already, or was made just now
        } catch (IOException | RuntimeException e) {
            stuck.add(p.toString());
        }
    }
}
