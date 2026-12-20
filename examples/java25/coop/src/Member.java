package dev.lyn.compiled;

/** A member with the two balances of the account. */
record Member(
    String id, String code, String name, String initials, String email,
    String role, String roleTitle, boolean isOfficer, double shareCapital, double savings, String bio
) {
    Member addSavings(double amount) {
        return new Member(id, code, name, initials, email, role, roleTitle, isOfficer, shareCapital, savings + amount, bio);
    }

    Member addShareCapital(double amount) {
        return new Member(id, code, name, initials, email, role, roleTitle, isOfficer, shareCapital + amount, savings, bio);
    }
}
