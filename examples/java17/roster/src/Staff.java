package dev.lyn.compiled;

import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

record Staff(
    String id, String name, String initials, String deptCode, String deptName, String deptColor,
    String role, String title, int hourlyRate, int maxHours, String skills
) {
    static Staff of(
        String id, String name, Department dept, String role, String title, int hourlyRate, int maxHours, String skills
    ) {
        return new Staff(
            id, name, initials(name), dept.code(), dept.name(), dept.color(), role, title, hourlyRate, maxHours, skills
        );
    }

    private static String initials(String name) {
        return Stream.of(name.replace("Dr. ", "").replace(", RN", "").split("\\s+"))
            .limit(2)
            .map(part -> part.substring(0, 1).toUpperCase(Locale.ROOT))
            .collect(Collectors.joining());
    }

    boolean canManage() {
        return role.equals("manager") || role.equals("lead");
    }
}
