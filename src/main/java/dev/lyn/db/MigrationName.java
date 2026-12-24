package dev.lyn.db;

import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.regex.*;

/**
 * The class name of a new migration: M, the time in UTC and what it does, as in M2026_12_24_153000_create_books. Migrations
 * run by name, so the time is always later than that of every migration in the folder, also for two of one second.
 */
public final class MigrationName {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy_MM_dd_HHmmss");
    /** Today's names, and M20261224153000_create_books of lyn-java 0.8.0 and before. */
    private static final Pattern TIME = Pattern.compile("M(\\d{4})_?(\\d\\d)_?(\\d\\d)_?(\\d\\d)(\\d\\d)(\\d\\d)_.*\\.java");

    private MigrationName() {}

    public static String next(Path folder, String what) throws IOException { return next(folder, what, LocalDateTime.now(ZoneOffset.UTC)); }

    static String next(Path folder, String what, LocalDateTime now) throws IOException {
        LocalDateTime at = now.withNano(0);
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "M*.java")) {
                for (Path f : files) {
                    LocalDateTime there = timeOf(f.getFileName().toString());
                    if (there != null && !at.isAfter(there)) at = there.plusSeconds(1);
                }
            }
        }
        return "M" + STAMP.format(at) + "_" + what;
    }

    private static LocalDateTime timeOf(String file) {
        Matcher m = TIME.matcher(file);
        if (!m.matches()) return null;
        try {
            int[] n = new int[6];
            for (int i = 0; i < 6; i++) n[i] = Integer.parseInt(m.group(i + 1));
            return LocalDateTime.of(n[0], n[1], n[2], n[3], n[4], n[5]);
        } catch (DateTimeException noTime) {
            return null;
        }
    }
}
