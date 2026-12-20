package dev.lyn.compiled;

import static dev.lyn.compiled.CoopStore.peso;

/** Lyn sends a record to the browser as an object with these names, in this order. */
public record Loan(
    String id, String borrowerId, String borrowerName, String loanType,
    double principal, String principalFmt, double balance, String balanceFmt, int termMonths, String monthlyFmt,
    String coMakerId, String coMakerName, String purpose, String status, String reviewedBy, String remarks
) implements Application {
    static Loan of(
        String id, Member borrower, String loanType, double principal, double balance, int termMonths,
        String coMakerId, String coMakerName, String purpose, String status, String reviewedBy
    ) {
        return new Loan(
            id, borrower.id(), borrower.name(), loanType,
            principal, peso(principal), balance, peso(balance), termMonths, peso(monthly(principal, termMonths)),
            coMakerId, coMakerName, purpose, status, reviewedBy, ""
        );
    }

    /** One percent of the principal per month, spread over the term. */
    private static double monthly(double principal, int termMonths) {
        var term = Math.max(1, termMonths);
        var totalInterest = principal * 0.01 * term;
        return (principal + totalInterest) / term;
    }

    boolean isActive() {
        return status.equals("active");
    }

    Loan reviewed(String newStatus, String reviewer, String newRemarks) {
        return new Loan(
            id, borrowerId, borrowerName, loanType, principal, principalFmt, balance, balanceFmt, termMonths, monthlyFmt,
            coMakerId, coMakerName, purpose, newStatus, reviewer, newRemarks
        );
    }
}
