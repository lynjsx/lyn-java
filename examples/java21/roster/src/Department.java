package dev.lyn.compiled;

/** Lyn sends a record to the browser as an object with these names, in this order. */
public record Department(String code, String name, String color, int minDaily) {}
