package dev.lyn.compiled;

/** What staff ask for and a manager or lead decides. */
public sealed interface StaffRequest permits SwapRequest, TimeOffRequest {
    String id();

    String status();

    default boolean isPending() {
        return status().equals("pending");
    }
}
