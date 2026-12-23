package dev.lyn;

import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/**
 * One folder for everything a run of the tests writes, deleted when it ends, however it ends: the tests' own folders and
 * those of what they start. Also the caches of the projects in examples/ and test/ that weren't there before.
 */
final class TestFolder {
    private TestFolder() {}

    /** Before anything makes a temporary file: Java reads its setting once. */
    static void use() throws Exception {
        Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "lyn-java-tests-" + java.lang.management.ManagementFactory.getRuntimeMXBean().getName().replaceAll("[^A-Za-z0-9]", "-") + "-" + System.nanoTime());
        Files.createDirectories(dir);
        System.setProperty("java.io.tmpdir", dir.toString());
        Set<Path> before = new HashSet<>(caches());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (Path cache : caches()) if (!before.contains(cache)) BuildDirs.deleteTree(cache);
            // (a server that is stopping may still write)
            for (int i = 0; i < 50 && Files.exists(dir); i++) {
                BuildDirs.deleteTree(dir);
                try { if (Files.exists(dir)) Thread.sleep(100); } catch (InterruptedException e) { return; }
            }
            if (Files.exists(dir)) System.err.println("[tests] not everything could be deleted: " + dir);
        }));
    }

    private static List<Path> caches() {
        List<Path> out = new ArrayList<>();
        for (String at : new String[] { ".", "examples", "test/fixtures" }) {
            if (!Files.isDirectory(Paths.get(at))) continue;
            try (Stream<Path> dirs = Files.list(Paths.get(at))) {
                for (Path d : dirs.collect(Collectors.toList())) {
                    for (String name : new String[] { ".lyn-cache", ".lyn-queue" }) {
                        if (d.getFileName().toString().equals(name)) out.add(d.toAbsolutePath().normalize());
                        else if (Files.isDirectory(d.resolve(name))) out.add(d.resolve(name).toAbsolutePath().normalize());
                    }
                }
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        return out;
    }
}
