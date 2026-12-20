package dev.lyn.compiled;

public record RosterSummary(
    String weekLabel, int assignedShifts, int openShifts, int totalHours,
    int overtimeStaff, int pendingRequests, Persona persona
) {}
