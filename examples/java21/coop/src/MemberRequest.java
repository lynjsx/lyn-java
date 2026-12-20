package dev.lyn.compiled;

import static dev.lyn.compiled.CoopStore.peso;

/** A request that isn't a loan: to become a member, or to add share capital. */
public record MemberRequest(
    String id, String category, String memberId, String applicantName, String detail,
    double amount, String amountFmt, String status, String reviewedBy, String remarks
) implements Application {
    static MemberRequest pending(String id, String category, String memberId, String applicantName, String detail, double amount) {
        return new MemberRequest(id, category, memberId, applicantName, detail, amount, peso(amount), "pending", "", "");
    }

    boolean isSubscription() {
        return category.equals("CBU Subscription");
    }

    MemberRequest reviewed(String newStatus, String reviewer, String newRemarks) {
        return new MemberRequest(id, category, memberId, applicantName, detail, amount, amountFmt, newStatus, reviewer, newRemarks);
    }
}
