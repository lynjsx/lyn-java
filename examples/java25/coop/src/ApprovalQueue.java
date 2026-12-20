package dev.lyn.compiled;

import java.util.List;

public record ApprovalQueue(int pendingCount, List<Loan> pendingLoans, List<MemberRequest> pendingRequests) {}
