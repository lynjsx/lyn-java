package dev.lyn.compiled;

import java.util.List;

public record Dashboard(MemberAccount member, int pendingApprovals, List<Loan> loans, List<LedgerEntry> recentLedger) {}
