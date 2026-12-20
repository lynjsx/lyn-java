package dev.lyn.compiled;

/** The member of staff a visitor acts as, and whether that one may approve and schedule. */
public record Persona(
    String id, String name, String initials, String deptCode, String deptName, String deptColor,
    String role, String title, int hourlyRate, int maxHours, String skills,
    boolean canManage
) {
    static Persona of(Staff s) {
        return new Persona(
            s.id(), s.name(), s.initials(), s.deptCode(), s.deptName(), s.deptColor(),
            s.role(), s.title(), s.hourlyRate(), s.maxHours(), s.skills(), s.canManage()
        );
    }
}
