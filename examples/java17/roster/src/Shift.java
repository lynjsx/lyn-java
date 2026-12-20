package dev.lyn.compiled;

/** A shift of the week. It is open while nobody has it: the employee's id is empty then. */
public record Shift(
    String id, String employeeId, String employeeName, String deptCode, String deptColor,
    String dayKey, String dayLabel, String timeRange, int hours, String shiftType, String notes
) {
    boolean isOpen() {
        return employeeId.isEmpty();
    }

    Shift assignedTo(String empId, String empName) {
        return new Shift(id, empId, empName, deptCode, deptColor, dayKey, dayLabel, timeRange, hours, shiftType, notes);
    }

    /** "Sat 15:00-23:00 (8h)" */
    String summary() {
        return dayLabel + " " + timeRange + " (" + hours + "h)";
    }
}
