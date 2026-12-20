package dev.lyn.compiled;

/** What members apply for and an officer decides. */
public sealed interface Application permits Loan, MemberRequest {
    String id();

    String status();

    default boolean isPending() {
        return status().equals("pending");
    }
}
