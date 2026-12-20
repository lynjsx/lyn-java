package dev.lyn.compiled;

import static dev.lyn.util.Java8.linkedMap;

import java.util.Map;

/** A workspace account. Never return it from a server function: the password hash would go along. */
record User(String id, String name, String email, String role, String passwordHash) {
    /** What LynAuth and the Admin Console work with. */
    Map<String, Object> toAccount() {
        return linkedMap("id", id, "name", name, "email", email, "role", role, "password", passwordHash);
    }

    TeamMember withoutPassword() {
        return new TeamMember(id, name, email, role);
    }
}
