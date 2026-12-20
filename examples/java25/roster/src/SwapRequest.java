package dev.lyn.compiled;

public record SwapRequest(
    String id, String shiftId, String requesterId, String requesterName, String targetId, String targetName,
    String deptCode, String deptColor, String dayLabel, String reason, String status, String reviewedBy
) implements StaffRequest {
    SwapRequest reviewed(String decision, String reviewer) {
        return new SwapRequest(
            id, shiftId, requesterId, requesterName, targetId, targetName,
            deptCode, deptColor, dayLabel, reason, decision, reviewer
        );
    }
}
