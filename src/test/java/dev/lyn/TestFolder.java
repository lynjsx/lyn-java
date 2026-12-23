package dev.lyn;

import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/**
 * The caches that a run of the tests writes in this checkout, in examples/ and test/, are deleted when it ends, however it
 * ends; those that were there before stay. (bin/test gives the run a temporary folder of its own and deletes that.)
 */
final class TestFolder {
    private TestFolder() {}

    static void use() {
        Set<Path> before = new HashSet<>(caches());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (Path cache : caches()) if (!before.contains(cache)) BuildDirs.deleteTree(cache);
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
