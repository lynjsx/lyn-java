package dev.lyn.compiled;

/** When a shift of a type starts and ends. */
record ShiftTime(String type, String range, int hours) {
    /** Any other type, or none, is a day shift. */
    static ShiftTime of(String type) {
        return switch (type == null ? "" : type) {
            case "evening" -> new ShiftTime("evening", "15:00-23:00", 8);
            case "night" -> new ShiftTime("night", "23:00-07:00", 8);
            case "long" -> new ShiftTime("long", "07:00-19:00", 12);
            default -> new ShiftTime("day", "07:00-15:00", 8);
        };
    }
}
