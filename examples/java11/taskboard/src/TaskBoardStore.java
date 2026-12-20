package dev.lyn.compiled;

import static dev.lyn.util.Java8.linkedMap;

import dev.lyn.AdminGroups;
import dev.lyn.Permissions;
import dev.lyn.auth.LynAuth;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/** Thread-safe in-memory store for the TaskBoard showcase (Java 11). */
public final class TaskBoardStore {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final Set<String> PRIORITIES = Set.of("low", "medium", "high");
    private static final Set<String> COLUMNS = Set.of("todo", "doing", "done");

    private static final List<Map<String, Object>> TASKS = new ArrayList<>();
    private static final List<Map<String, Object>> UPLOADS = new ArrayList<>();
    private static final List<Map<String, Object>> AUDIT_LOGS = new ArrayList<>();
    private static final List<Map<String, Object>> USERS = new ArrayList<>();
    private static final AtomicInteger SEQ = new AtomicInteger(4);
    private static final AtomicInteger USER_SEQ = new AtomicInteger(3);

    static {
        reset();
        initAdminAndRbac();
    }

    private TaskBoardStore() {}

    public static synchronized void reset() {
        List.of(TASKS, UPLOADS, AUDIT_LOGS, USERS).forEach(List::clear);
        SEQ.set(4);
        USER_SEQ.set(3);

        TASKS.addAll(List.of(
            task("t1", "Design .lynj JSX parser", "done", "high"),
            task("t2", "Ship Java 8 to Java 27 bytecode", "doing", "high"),
            task("t3", "Add live() SSE + ETag hub", "doing", "medium"),
            task("t4", "Test HTML5 Drag and Drop", "todo", "low")
        ));

        var demoHash = LynAuth.hashPassword("password", 10_000);
        USERS.addAll(List.of(
            user("1", "Maya Lin", "maya@taskboard.dev", "admin", demoHash),
            user("2", "Sam Patel", "sam@taskboard.dev", "lead", demoHash),
            user("3", "Carol Viewer", "carol@taskboard.dev", "viewer", demoHash)
        ));

        logAudit("system.boot", "Seeded 4 sprint tasks and 3 demo accounts");
    }

    // Map.of() has no order, and the page and the JSON show the keys in this one
    private static Map<String, Object> task(String id, String title, String col, String priority) {
        return linkedMap("id", id, "title", title, "col", col, "priority", priority);
    }

    private static Map<String, Object> user(String id, String name, String email, String role, String passwordHash) {
        return linkedMap("id", id, "name", name, "email", email, "role", role, "password", passwordHash);
    }

    /** Idempotently registers Admin Console groups, demo accounts, Permission Objects, Roles, and User Groups. */
    public static synchronized boolean initAdminAndRbac() {
        if (AdminGroups.groups().isEmpty()) {
            AdminGroups.group("Dashboard", "dashboard", 1, "Live sprint KPIs and priority breakdown");
            AdminGroups.group("Tasks & Audit", "tasks", 2, "Inspect tasks, import CSV batches, and browse audit events");
            AdminGroups.group("Team & Access", "users", 3, "Manage workspace accounts and invite team members");
            AdminGroups.group("Operations", "settings", 4, "Server-only admin maintenance actions and diagnostics");
        }
        if (LynAuth.registeredUsersRaw().isEmpty()) {
            LynAuth.registerUsers(USERS);
        }

        Permissions.define("tasks.create", "Create Tasks", "Tasks", "Create new tasks on the Kanban board");
        Permissions.define("tasks.edit", "Edit & Move Tasks", "Tasks", "Move tasks across columns and edit details");
        Permissions.define("tasks.delete", "Delete Tasks", "Tasks", "Delete individual tasks from the board");
        Permissions.define("tasks.import", "Import Tasks (CSV)", "Tasks", "Bulk import tasks from a CSV file");
        Permissions.define("tasks.purge", "Purge Completed Tasks", "Tasks", "Remove all completed tasks in bulk");
        Permissions.define("audit.view", "View Audit Log", "Audit", "Read workspace audit trail entries");
        Permissions.define("team.manage", "Manage Team Members", "Team", "Invite and administer workspace users");
        Permissions.define("admin.access", "Admin Console Access", "System", "Access administrative widgets and console");

        if (Permissions.listRoles().isEmpty()) {
            var admin = roleId(Permissions.createRole(
                "Administrator", "admin", "Full wildcard access to all TaskBoard features and admin tools",
                List.of("*"), true
            ));
            var lead = roleId(Permissions.createRole(
                "Sprint Lead", "lead", "Manage sprint tasks, bulk CSV import, and inspect audit trails",
                List.of("tasks.create", "tasks.edit", "tasks.import", "audit.view"), false
            ));
            var viewer = roleId(Permissions.createRole(
                "Viewer", "viewer", "Read-only access to the sprint board and audit history",
                List.of("audit.view"), false
            ));

            Permissions.createUserGroup("Platform Admins", "platform_admins",
                "Workspace administrators with full access", List.of(admin), List.of("1"));
            Permissions.createUserGroup("Engineering", "engineering",
                "Product engineers and sprint leads", List.of(lead), List.of("2"));
            Permissions.createUserGroup("Observers", "observers",
                "Stakeholders with read-only visibility", List.of(viewer), List.of("3"));
        }
        return true;
    }

    private static int roleId(Map<String, Object> role) {
        return ((Number) role.get("id")).intValue();
    }

    public static synchronized List<Map<String, Object>> list() {
        return TASKS.stream().map(LinkedHashMap::new).collect(Collectors.toList());
    }

    public static synchronized Map<String, Object> create(String title, String priority) {
        return create(title, priority, "todo");
    }

    public static synchronized Map<String, Object> create(String title, String priority, String col) {
        var task = task("t" + SEQ.incrementAndGet(), title, orDefault(col, "todo"), orDefault(priority, "medium"));
        TASKS.add(task);
        logAudit("task.create", "Created task " + task.get("id") + ": " + title + " (" + task.get("priority") + ")");
        return new LinkedHashMap<>(task);
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    public static synchronized Map<String, Object> move(String id, String col) {
        var found = TASKS.stream().filter(t -> id.equals(t.get("id"))).findFirst();
        found.ifPresent(task -> {
            task.put("col", col);
            logAudit("task.move", "Moved task " + id + " to " + col);
        });
        return found.<Map<String, Object>>map(LinkedHashMap::new).orElse(null);
    }

    public static synchronized boolean remove(String id) {
        var removed = TASKS.removeIf(t -> id.equals(t.get("id")));
        if (removed) logAudit("task.delete", "Deleted task " + id);
        return removed;
    }

    public static synchronized Map<String, Object> purgeCompleted() {
        var before = TASKS.size();
        TASKS.removeIf(t -> "done".equals(t.get("col")));
        var removed = before - TASKS.size();
        logAudit("task.purge", "Purged " + removed + " completed task(s)");
        return linkedMap("ok", true, "removed", removed, "remaining", TASKS.size());
    }

    public static synchronized Map<String, Object> importTasksCsv(String csvText, boolean dryRun) {
        if (csvText == null || csvText.isBlank()) {
            return linkedMap("ok", false, "error", "CSV content is empty");
        }
        var lines = csvText.lines().collect(Collectors.toList());
        List<String> headers = null;
        var imported = 0;
        var errors = new ArrayList<Map<String, Object>>();

        for (var i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line.isBlank()) continue;
            var cells = parseCsvLine(line.trim());
            if (headers == null) {
                headers = cells.stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toList());
                continue;
            }
            var title = cell(cells, headers.indexOf("title")).orElse("");
            var priority = cell(cells, headers.indexOf("priority")).map(p -> p.toLowerCase(Locale.ROOT)).orElse("medium");
            var col = cell(cells, headers.indexOf("col")).map(c -> c.toLowerCase(Locale.ROOT)).orElse("todo");

            var problem = problemIn(title, priority, col);
            if (problem.isPresent()) {
                errors.add(linkedMap("row", i + 1, "reason", problem.get()));
                continue;
            }
            if (!dryRun) create(title, priority, col);
            imported++;
        }

        if (!dryRun && imported > 0) {
            logAudit("task.import", "Imported " + imported + " task(s) via CSV (skipped " + errors.size() + ")");
        }
        return linkedMap(
            "ok", true,
            "dryRun", dryRun,
            "imported", imported,
            "skipped", errors.size(),
            "errors", errors,
            "total", TASKS.size()
        );
    }

    /** The trimmed cell in a column; empty when the row or the file doesn't have it, or it is blank. */
    private static Optional<String> cell(List<String> cells, int column) {
        if (column < 0 || column >= cells.size()) return Optional.empty();
        return Optional.of(cells.get(column).trim()).filter(c -> !c.isEmpty());
    }

    private static Optional<String> problemIn(String title, String priority, String col) {
        if (title.length() < 2) return Optional.of("Title must be at least 2 characters");
        if (!PRIORITIES.contains(priority)) return Optional.of("Invalid priority '" + priority + "' (use low, medium, high)");
        if (!COLUMNS.contains(col)) return Optional.of("Invalid col '" + col + "' (use todo, doing, done)");
        return Optional.empty();
    }

    private static List<String> parseCsvLine(String line) {
        var out = new ArrayList<String>();
        var cell = new StringBuilder();
        var inQuotes = false;
        for (var i = 0; i < line.length(); i++) {
            var ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else if (ch == '"') {
                    inQuotes = false;
                } else {
                    cell.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                out.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(ch);
            }
        }
        out.add(cell.toString());
        return out;
    }

    public static synchronized List<Map<String, Object>> listUsers() {
        return USERS.stream().map(LynAuth::stripPassword).collect(Collectors.toList());
    }

    public static synchronized Map<String, Object> inviteUser(String name, String email, String role) {
        var id = String.valueOf(USER_SEQ.incrementAndGet());
        var cleanRole = role == null || role.isBlank() ? "viewer" : role.trim().toLowerCase(Locale.ROOT);
        var user = user(id, name.trim(), email.trim().toLowerCase(Locale.ROOT), cleanRole, LynAuth.hashPassword("password", 10_000));
        USERS.add(user);
        LynAuth.registerUsers(USERS);
        logAudit("team.invite", "Invited " + name.trim() + " <" + email.trim() + "> as " + cleanRole);
        return LynAuth.stripPassword(user);
    }

    /** The newest entry first. */
    public static synchronized List<Map<String, Object>> auditLog() {
        List<Map<String, Object>> out = AUDIT_LOGS.stream().map(LinkedHashMap::new).collect(Collectors.toList());
        Collections.reverse(out);
        return out;
    }

    public static synchronized void logAudit(String event, String detail) {
        AUDIT_LOGS.add(linkedMap(
            "id", "ev_" + (AUDIT_LOGS.size() + 1),
            "time", TS_FMT.format(Instant.now()),
            "event", event,
            "detail", detail
        ));
    }

    public static synchronized Map<String, Object> recordUpload(String filename, int size, String contentType) {
        var upload = linkedMap(
            "id", "up_" + (UPLOADS.size() + 1),
            "filename", filename,
            "size", size,
            "contentType", contentType
        );
        UPLOADS.add(upload);
        logAudit("upload.add", "Uploaded " + filename + " (" + size + " bytes)");
        return upload;
    }

    public static synchronized List<Map<String, Object>> priorityChart() {
        return List.of(
            linkedMap("label", "High Priority", "count", countWhere("priority", "high"), "color", "#f43f5e"),
            linkedMap("label", "Medium Priority", "count", countWhere("priority", "medium"), "color", "#f59e0b"),
            linkedMap("label", "Low Priority", "count", countWhere("priority", "low"), "color", "#34d399")
        );
    }

    public static synchronized Map<String, Object> stats() {
        return linkedMap(
            "total", TASKS.size(),
            "todo", countWhere("col", "todo"),
            "doing", countWhere("col", "doing"),
            "done", countWhere("col", "done"),
            "uploads", UPLOADS.size()
        );
    }

    private static int countWhere(String key, String value) {
        return (int) TASKS.stream().filter(t -> value.equals(t.get(key))).count();
    }
}
