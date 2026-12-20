package dev.lyn.compiled;

import static dev.lyn.compiled.CoopStore.peso;

public record LedgerEntry(
    String id, String date, String memberId, String memberName, String account, String type,
    double amount, String amountFmt, boolean isCredit, String balanceAfterFmt, String note
) {
    static LedgerEntry of(
        String id, String date, Member member, String account, String type, double amount, double balanceAfter, String note
    ) {
        var isCredit = amount >= 0;
        return new LedgerEntry(
            id, date, member.id(), member.name(), account, type,
            amount, (isCredit ? "+" : "-") + peso(Math.abs(amount)), isCredit, peso(balanceAfter), note
        );
    }
}
