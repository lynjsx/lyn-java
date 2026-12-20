package dev.lyn.compiled;

/** A workspace account as the Admin Console shows it. */
public record TeamMember(String id, String name, String email, String role) {}
