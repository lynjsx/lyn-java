package dev.lyn.compiled;

import dev.lyn.AdminGroups;
import dev.lyn.Permissions;
import dev.lyn.auth.LynAuth;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** Thread-safe in-memory store for the TaskBoard showcase (Java 17). */
public final class TaskBoardStore {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);

    private static final List<Task> TASKS = new ArrayList<>();
    private static final List<Upload> UPLOADS = new ArrayList<>();
    private static final List<AuditEvent> AUDIT_LOGS = new ArrayList<>();
    private static final List<User> USERS = new ArrayList<>();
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
            new Task("t1", "Design .lynj JSX parser", "done", "high"),
            new Task("t2", "Ship Java 8 to Java 27 bytecode", "doing", "high"),
            new Task("t3", "Add live() SSE + ETag hub", "doing", "medium"),
            new Task("t4", "Test HTML5 Drag and Drop", "todo", "low")
        ));

        var demoHash = LynAuth.hashPassword("password", 10_000);
        USERS.addAll(List.of(
            new User("1", "Maya Lin", "maya@taskboard.dev", "admin", demoHash),
            new User("2", "Sam Patel", "sam@taskboard.dev", "lead", demoHash),
            new User("3", "Carol Viewer", "carol@taskboard.dev", "viewer", demoHash)
        ));

        logAudit("system.boot", "Seeded 4 sprint tasks and 3 demo accounts");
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
            registerUsers();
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

    private static void registerUsers() {
        LynAuth.registerUsers(USERS.stream().map(User::toAccount).toList());
    }

    private static int roleId(Map<String, Object> role) {
        if (role.get("id") instanceof Number id) return id.intValue();
        throw new IllegalStateException("Role without an id: " + role);
    }

    public static synchronized List<Task> list() {
        return List.copyOf(TASKS);
    }

    public static synchronized Task create(String title, String priority) {
        return create(title, priority, "todo");
    }

    public static synchronized Task create(String title, String priority, String col) {
        var task = new Task("t" + SEQ.incrementAndGet(), title, orDefault(col, "todo"), orDefault(priority, "medium"));
        TASKS.add(task);
        logAudit("task.create", "Created task " + task.id() + ": " + title + " (" + task.priority() + ")");
        return task;
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    /** The moved task, or null when there is none with this id. */
    public static synchronized Task move(String id, String col) {
        for (var i = 0; i < TASKS.size(); i++) {
            if (id.equals(TASKS.get(i).id())) {
                var moved = TASKS.get(i).moveTo(col);
                TASKS.set(i, moved);
                logAudit("task.move", "Moved task " + id + " to " + col);
                return moved;
            }
        }
        return null;
    }

    public static synchronized boolean remove(String id) {
        var removed = TASKS.removeIf(t -> id.equals(t.id()));
        if (removed) logAudit("task.delete", "Deleted task " + id);
        return removed;
    }

    public static synchronized PurgeReport purgeCompleted() {
        var before = TASKS.size();
        TASKS.removeIf(t -> t.col().equals("done"));
        var removed = before - TASKS.size();
        logAudit("task.purge", "Purged " + removed + " completed task(s)");
        return new PurgeReport(true, removed, TASKS.size());
    }

    public static synchronized ImportResult importTasksCsv(String csvText, boolean dryRun) {
        if (csvText == null || csvText.isBlank()) {
            return new ImportResult.Failure(false, "CSV content is empty");
        }
        var imported = 0;
        var errors = new ArrayList<CsvRow.Invalid>();
        for (var row : readCsv(csvText)) {
            if (row instanceof CsvRow.Invalid invalid) {
                errors.add(invalid);
            } else if (row instanceof CsvRow.Valid valid) {
                if (!dryRun) create(valid.title(), valid.priority(), valid.col());
                imported++;
            }
        }

        if (!dryRun && imported > 0) {
            logAudit("task.import", "Imported " + imported + " task(s) via CSV (skipped " + errors.size() + ")");
        }
        return new ImportResult.Report(true, dryRun, imported, errors.size(), errors, TASKS.size());
    }

    /** The lines below the header, which is the first one that isn't blank. */
    private static List<CsvRow> readCsv(String csvText) {
        var lines = csvText.lines().toList();
        var rows = new ArrayList<CsvRow>();
        List<String> headers = null;
        for (var i = 0; i < lines.size(); i++) {
            if (lines.get(i).isBlank()) continue;
            var cells = parseCsvLine(lines.get(i).trim());
            if (headers == null) {
                headers = cells.stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).toList();
            } else {
                rows.add(CsvRow.read(i + 1, headers, cells));
            }
        }
        return rows;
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

    public static synchronized List<TeamMember> listUsers() {
        return USERS.stream().map(User::withoutPassword).toList();
    }

    public static synchronized TeamMember inviteUser(String name, String email, String role) {
        var id = String.valueOf(USER_SEQ.incrementAndGet());
        var cleanRole = role == null || role.isBlank() ? "viewer" : role.trim().toLowerCase(Locale.ROOT);
        var user = new User(id, name.trim(), email.trim().toLowerCase(Locale.ROOT), cleanRole, LynAuth.hashPassword("password", 10_000));
        USERS.add(user);
        registerUsers();
        logAudit("team.invite", "Invited " + name.trim() + " <" + email.trim() + "> as " + cleanRole);
        return user.withoutPassword();
    }

    /** The newest entry first. */
    public static synchronized List<AuditEvent> auditLog() {
        var out = new ArrayList<>(AUDIT_LOGS);
        Collections.reverse(out);
        return out;
    }

    public static synchronized void logAudit(String event, String detail) {
        AUDIT_LOGS.add(new AuditEvent("ev_" + (AUDIT_LOGS.size() + 1), TS_FMT.format(Instant.now()), event, detail));
    }

    public static synchronized Upload recordUpload(String filename, int size, String contentType) {
        var upload = new Upload("up_" + (UPLOADS.size() + 1), filename, size, contentType);
        UPLOADS.add(upload);
        logAudit("upload.add", "Uploaded " + filename + " (" + size + " bytes)");
        return upload;
    }

    public static synchronized List<ChartBar> priorityChart() {
        return List.of(
            new ChartBar("High Priority", count(Task::priority, "high"), "#f43f5e"),
            new ChartBar("Medium Priority", count(Task::priority, "medium"), "#f59e0b"),
            new ChartBar("Low Priority", count(Task::priority, "low"), "#34d399")
        );
    }

    public static synchronized BoardStats stats() {
        return new BoardStats(
            TASKS.size(), count(Task::col, "todo"), count(Task::col, "doing"), count(Task::col, "done"), UPLOADS.size()
        );
    }

    private static int count(Function<Task, String> part, String value) {
        return (int) TASKS.stream().filter(t -> part.apply(t).equals(value)).count();
    }
}
