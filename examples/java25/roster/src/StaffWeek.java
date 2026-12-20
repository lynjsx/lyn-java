package dev.lyn.compiled;

import java.util.List;

/** A member of staff with the hours of the week. */
public record StaffWeek(
    String id, String name, String initials, String deptCode, String deptName, String deptColor,
    String role, String title, int hourlyRate, int maxHours, String skills,
    int weekHours, int shiftCount, int overtimeHours, boolean isOvertime, int utilPct
) {
    static StaffWeek of(Staff s, List<Shift> shifts) {
        var hours = shifts.stream().mapToInt(Shift::hours).sum();
        return new StaffWeek(
            s.id(), s.name(), s.initials(), s.deptCode(), s.deptName(), s.deptColor(),
            s.role(), s.title(), s.hourlyRate(), s.maxHours(), s.skills(),
            hours, shifts.size(), Math.max(0, hours - s.maxHours()), hours > 40, percent(hours, s.maxHours())
        );
    }

    private static int percent(int hours, int maxHours) {
        return maxHours > 0 ? Math.min(150, (int) Math.round(hours * 100.0 / maxHours)) : 0;
    }
}
