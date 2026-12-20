package dev.lyn.compiled;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** One line of an imported CSV file: a task to create, or the reason it can't be one. */
public sealed interface CsvRow {
    record Valid(String title, String priority, String col) implements CsvRow {}

    record Invalid(int row, String reason) implements CsvRow {}

    /** Reads the cells of a line; number is the line's place in the file, from 1. */
    static CsvRow read(int number, List<String> headers, List<String> cells) {
        var title = cell(headers, cells, "title").orElse("");
        var priority = cell(headers, cells, "priority").map(p -> p.toLowerCase(Locale.ROOT)).orElse("medium");
        var col = cell(headers, cells, "col").map(c -> c.toLowerCase(Locale.ROOT)).orElse("todo");

        if (title.length() < 2) {
            return new Invalid(number, "Title must be at least 2 characters");
        }
        if (!Set.of("low", "medium", "high").contains(priority)) {
            return new Invalid(number, "Invalid priority '" + priority + "' (use low, medium, high)");
        }
        if (!Set.of("todo", "doing", "done").contains(col)) {
            return new Invalid(number, "Invalid col '" + col + "' (use todo, doing, done)");
        }
        return new Valid(title, priority, col);
    }

    /** The trimmed cell in a column; empty when the row or the file doesn't have it, or it is blank. */
    private static Optional<String> cell(List<String> headers, List<String> cells, String column) {
        var index = headers.indexOf(column);
        if (index < 0 || index >= cells.size()) return Optional.empty();
        return Optional.of(cells.get(index).trim()).filter(c -> !c.isEmpty());
    }
}
