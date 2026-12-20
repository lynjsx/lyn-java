package dev.lyn.compiled;

public record TimeOffRequest(
    String id, String employeeId, String employeeName, String deptCode, String deptColor,
    String type, String dates, String reason, String status, String reviewedBy
) implements StaffRequest {
    TimeOffRequest reviewed(String decision, String reviewer) {
        return new TimeOffRequest(
            id, employeeId, employeeName, deptCode, deptColor, type, dates, reason, decision, reviewer
        );
    }
}
