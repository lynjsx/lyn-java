package dev.lyn.compiled;

import static dev.lyn.compiled.CoopStore.peso;

import java.util.List;

/** A member as the pages show one: the balances written out, the loans added up and the dividend estimated. */
public record MemberAccount(
    String id, String code, String name, String initials, String email,
    String role, String roleTitle, boolean isOfficer, double shareCapital, double savings, String bio,
    String shareCapitalFmt, String savingsFmt,
    double activeLoanBalance, String activeLoanBalanceFmt, int activeLoansCount, int pendingLoansCount,
    double estimatedDividend, String estimatedDividendFmt, String netEquityFmt, String dividendRateLabel
) {
    private static final double DIVIDEND_RATE = 0.085;

    static MemberAccount of(Member m, List<Loan> loans) {
        var active = loans.stream().filter(Loan::isActive).toList();
        var pending = (int) loans.stream().filter(Loan::isPending).count();
        var loanBalance = active.stream().mapToDouble(Loan::balance).sum();
        var dividend = m.shareCapital() * DIVIDEND_RATE;
        return new MemberAccount(
            m.id(), m.code(), m.name(), m.initials(), m.email(),
            m.role(), m.roleTitle(), m.isOfficer(), m.shareCapital(), m.savings(), m.bio(),
            peso(m.shareCapital()), peso(m.savings()),
            loanBalance, peso(loanBalance), active.size(), pending,
            dividend, peso(dividend), peso(m.shareCapital() + m.savings() - loanBalance), "8.5% est. p.a."
        );
    }
}
