package dev.lyn.compiled;

import java.util.List;

/** What a CSV import answers: a report, or why the file could not be read at all. */
public sealed interface ImportResult {
    record Report(boolean ok, boolean dryRun, int imported, int skipped, List<CsvRow.Invalid> errors, int total) implements ImportResult {}

    record Failure(boolean ok, String error) implements ImportResult {}
}
