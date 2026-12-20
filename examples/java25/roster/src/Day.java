package dev.lyn.compiled;

/** A column of the week grid. */
public record Day(String key, String dow, String dateLabel, boolean isToday, boolean isWeekend) {}
