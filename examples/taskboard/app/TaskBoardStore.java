package dev.lyn.compiled;

import dev.lyn.AdminGroups;
import dev.lyn.Permissions;
import dev.lyn.auth.LynAuth;
import dev.lyn.util.Java8;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe in-memory store for the TaskBoard showcase (Java 8+ compatible). */
public final class TaskBoardStore {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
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
        TASKS.clear();
        UPLOADS.clear();
        AUDIT_LOGS.clear();
        USERS.clear();
        SEQ.set(4);
        USER_SEQ.set(3);

        TASKS.add(Java8.linkedMap("id", "t1", "title", "Design .lynj JSX parser", "col", "done", "priority", "high"));
        TASKS.add(Java8.linkedMap("id", "t2", "title", "Ship Java 8 to Java 27 bytecode", "col", "doing", "priority", "high"));
        TASKS.add(Java8.linkedMap("id", "t3", "title", "Add live() SSE + ETag hub", "col", "doing", "priority", "medium"));
        TASKS.add(Java8.linkedMap("id", "t4", "title", "Test HTML5 Drag and Drop", "col", "todo", "priority", "low"));

        String demoHash = LynAuth.hashPassword("password", 10_000);
        USERS.add(Java8.linkedMap("id", "1", "name", "Maya Lin", "email", "maya@taskboard.dev", "role", "admin", "password", demoHash));
        USERS.add(Java8.linkedMap("id", "2", "name", "Sam Patel", "email", "sam@taskboard.dev", "role", "lead", "password", demoHash));
        USERS.add(Java8.linkedMap("id", "3", "name", "Carol Viewer", "email", "carol@taskboard.dev", "role", "viewer", "password", demoHash));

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
            Map<String, Object> adminRole = Permissions.createRole(
                "Administrator", "admin", "Full wildcard access to all TaskBoard features and admin tools",
                Java8.listOf("*"), true
            );
            Map<String, Object> leadRole = Permissions.createRole(
                "Sprint Lead", "lead", "Manage sprint tasks, bulk CSV import, and inspect audit trails",
                Java8.listOf("tasks.create", "tasks.edit", "tasks.import", "audit.view"), false
            );
            Map<String, Object> viewerRole = Permissions.createRole(
                "Viewer", "viewer", "Read-only access to the sprint board and audit history",
                Java8.listOf("audit.view"), false
            );

            int adminRid = ((Number) adminRole.get("id")).intValue();
            int leadRid = ((Number) leadRole.get("id")).intValue();
            int viewerRid = ((Number) viewerRole.get("id")).intValue();

            Permissions.createUserGroup("Platform Admins", "platform_admins",
                "Workspace administrators with full access", Java8.listOf(adminRid), Java8.listOf("1"));
            Permissions.createUserGroup("Engineering", "engineering",
                "Product engineers and sprint leads", Java8.listOf(leadRid), Java8.listOf("2"));
            Permissions.createUserGroup("Observers", "observers",
                "Stakeholders with read-only visibility", Java8.listOf(viewerRid), Java8.listOf("3"));
        }
        return true;
    }

    public static synchronized List<Map<String, Object>> list() {
        List<Map<String, Object>> copy = new ArrayList<>(TASKS.size());
        for (Map<String, Object> t : TASKS) copy.add(new LinkedHashMap<>(t));
        return copy;
    }

    public static synchronized Map<String, Object> create(String title, String priority) {
        return create(title, priority, "todo");
    }

    public static synchronized Map<String, Object> create(String title, String priority, String col) {
        String id = "t" + SEQ.incrementAndGet();
        String prio = (priority == null || priority.isEmpty()) ? "medium" : priority;
        String column = (col == null || col.isEmpty()) ? "todo" : col;
        Map<String, Object> task = Java8.linkedMap("id", id, "title", title, "col", column, "priority", prio);
        TASKS.add(task);
        logAudit("task.create", "Created task " + id + ": " + title + " (" + prio + ")");
        return new LinkedHashMap<>(task);
    }

    public static synchronized Map<String, Object> move(String id, String col) {
        for (Map<String, Object> t : TASKS) {
            if (id.equals(t.get("id"))) {
                t.put("col", col);
                logAudit("task.move", "Moved task " + id + " to " + col);
                return new LinkedHashMap<>(t);
            }
        }
        return null;
    }

    public static synchronized boolean remove(String id) {
        Iterator<Map<String, Object>> it = TASKS.iterator();
        while (it.hasNext()) {
            if (id.equals(it.next().get("id"))) {
                it.remove();
                logAudit("task.delete", "Deleted task " + id);
                return true;
            }
        }
        return false;
    }

    public static synchronized Map<String, Object> purgeCompleted() {
        int removed = 0;
        Iterator<Map<String, Object>> it = TASKS.iterator();
        while (it.hasNext()) {
            if ("done".equals(it.next().get("col"))) {
                it.remove();
                removed++;
            }
        }
        logAudit("task.purge", "Purged " + removed + " completed task(s)");
        return Java8.linkedMap("ok", true, "removed", removed, "remaining", TASKS.size());
    }

    public static synchronized Map<String, Object> importTasksCsv(String csvText, boolean dryRun) {
        if (csvText == null || csvText.trim().isEmpty()) {
            return Java8.linkedMap("ok", false, "error", "CSV content is empty");
        }
        String[] lines = csvText.replace("\r\n", "\n").replace("\r", "\n").split("\n");
        List<String> headers = null;
        int imported = 0;
        int skipped = 0;
        List<Map<String, Object>> errors = new ArrayList<>();

        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i].trim();
            if (raw.isEmpty()) continue;
            List<String> cols = parseCsvLine(raw);
            if (headers == null) {
                headers = new ArrayList<>();
                for (String h : cols) headers.add(h.trim().toLowerCase(Locale.ROOT));
                continue;
            }
            int titleIdx = headers.indexOf("title");
            int prioIdx = headers.indexOf("priority");
            int colIdx = headers.indexOf("col");
            String title = titleIdx >= 0 && titleIdx < cols.size() ? cols.get(titleIdx).trim() : "";
            String prio = prioIdx >= 0 && prioIdx < cols.size() ? cols.get(prioIdx).trim().toLowerCase(Locale.ROOT) : "medium";
            String col = colIdx >= 0 && colIdx < cols.size() ? cols.get(colIdx).trim().toLowerCase(Locale.ROOT) : "todo";
            if (prio.isEmpty()) prio = "medium";
            if (col.isEmpty()) col = "todo";

            if (title.length() < 2) {
                skipped++;
                errors.add(Java8.linkedMap("row", i + 1, "reason", "Title must be at least 2 characters"));
                continue;
            }
            if (!"low".equals(prio) && !"medium".equals(prio) && !"high".equals(prio)) {
                skipped++;
                errors.add(Java8.linkedMap("row", i + 1, "reason", "Invalid priority '" + prio + "' (use low, medium, high)"));
                continue;
            }
            if (!"todo".equals(col) && !"doing".equals(col) && !"done".equals(col)) {
                skipped++;
                errors.add(Java8.linkedMap("row", i + 1, "reason", "Invalid col '" + col + "' (use todo, doing, done)"));
                continue;
            }
            if (!dryRun) {
                create(title, prio, col);
            }
            imported++;
        }

        if (!dryRun && imported > 0) {
            logAudit("task.import", "Imported " + imported + " task(s) via CSV (skipped " + skipped + ")");
        }
        return Java8.linkedMap(
            "ok", true,
            "dryRun", dryRun,
            "imported", imported,
            "skipped", skipped,
            "errors", errors,
            "total", TASKS.size()
        );
    }

    private static List<String> parseCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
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
        List<Map<String, Object>> out = new ArrayList<>(USERS.size());
        for (Map<String, Object> u : USERS) {
            out.add(LynAuth.stripPassword(u));
        }
        return out;
    }

    public static synchronized Map<String, Object> inviteUser(String name, String email, String role) {
        String id = String.valueOf(USER_SEQ.incrementAndGet());
        String cleanRole = (role == null || role.trim().isEmpty()) ? "viewer" : role.trim().toLowerCase(Locale.ROOT);
        Map<String, Object> u = Java8.linkedMap(
            "id", id,
            "name", name.trim(),
            "email", email.trim().toLowerCase(Locale.ROOT),
            "role", cleanRole,
            "password", LynAuth.hashPassword("password", 10_000)
        );
        USERS.add(u);
        LynAuth.registerUsers(USERS);
        logAudit("team.invite", "Invited " + name.trim() + " <" + email.trim() + "> as " + cleanRole);
        return LynAuth.stripPassword(u);
    }

    public static synchronized List<Map<String, Object>> auditLog() {
        List<Map<String, Object>> out = new ArrayList<>(AUDIT_LOGS.size());
        for (int i = AUDIT_LOGS.size() - 1; i >= 0; i--) {
            out.add(new LinkedHashMap<>(AUDIT_LOGS.get(i)));
        }
        return out;
    }

    public static synchronized void logAudit(String event, String detail) {
        AUDIT_LOGS.add(Java8.linkedMap(
            "id", "ev_" + (AUDIT_LOGS.size() + 1),
            "time", TS_FMT.format(Instant.now()),
            "event", event,
            "detail", detail
        ));
    }

    public static synchronized Map<String, Object> recordUpload(String filename, int size, String contentType) {
        Map<String, Object> rec = Java8.linkedMap(
            "id", "up_" + (UPLOADS.size() + 1),
            "filename", filename,
            "size", size,
            "contentType", contentType
        );
        UPLOADS.add(rec);
        logAudit("upload.add", "Uploaded " + filename + " (" + size + " bytes)");
        return rec;
    }

    public static synchronized List<Map<String, Object>> priorityChart() {
        int high = 0, med = 0, low = 0;
        for (Map<String, Object> t : TASKS) {
            String p = String.valueOf(t.get("priority"));
            if ("high".equals(p)) high++;
            else if ("medium".equals(p)) med++;
            else low++;
        }
        return Java8.listOf(
            Java8.linkedMap("label", "High Priority", "count", high, "color", "#f43f5e"),
            Java8.linkedMap("label", "Medium Priority", "count", med, "color", "#f59e0b"),
            Java8.linkedMap("label", "Low Priority", "count", low, "color", "#34d399")
        );
    }

    public static synchronized Map<String, Object> stats() {
        int todo = 0, doing = 0, done = 0;
        for (Map<String, Object> t : TASKS) {
            String c = String.valueOf(t.get("col"));
            if ("todo".equals(c)) todo++;
            else if ("doing".equals(c)) doing++;
            else if ("done".equals(c)) done++;
        }
        return Java8.linkedMap(
            "total", TASKS.size(),
            "todo", todo,
            "doing", doing,
            "done", done,
            "uploads", UPLOADS.size()
        );
    }
}
