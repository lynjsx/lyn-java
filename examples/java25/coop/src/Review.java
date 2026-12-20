package dev.lyn.compiled;

/** A decision an officer took. */
public record Review(String id, String itemRef, String title, String decision, String reviewer, String remarks) {}
