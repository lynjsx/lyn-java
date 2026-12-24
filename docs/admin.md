# Application Admin Console & Granular RBAC (`/_lyn/admin`)

Lyn Java ships with a built-in **Application Admin Console** at `/_lyn/admin` paired with a **Granular RBAC & Permission Objects** engine (`dev.lyn.Permission`, `dev.lyn.Permissions`, `isAllowed()`, `is_allowed()`).

Unlike `/_lyn/studio` (which is a local developer diagnostics tool), `/_lyn/admin` is an **application-level admin portal** designed to work in both development and production. It automatically discovers your `@Admin` endpoints, server RPCs, admin-only functions, programmatic Java handlers, and `.lynj` Permission Objects — rendering grouped tabs, searchable/exportable tables, CSV imports, charts, audit logs, confirmation flows, and a full **Access Control** console for Roles, User Groups, and Effective Access Inspection.

---

## Built-in Documentation

The console's page is the same in every Lyn port; its guides are lyn-java's, in Java:

- **Topbar `Docs` tab** (`/_lyn/admin#docs/quickstart`) — opens the searchable 9-guide Java/LynJ reference covering Quickstart & Architecture, Discovery & Live Inspector, `@Admin` & Java API, Groups/Tabs & SVG Icons, Panel Types & Return Shapes, Forms/Fields & Validation, CSV Import & Export, Permissions & RBAC, and Login/Auth/Troubleshooting.
- **`Documentation` in the left sidebar of every tab** — links to the 9 guides.
- **Contextual `Tab Docs` button in every Group Tab** — expands an inline guide showing that tab's `AdminGroups.group(...)` config, live discovery breakdown of each panel in the tab, and copyable `.lynj` boilerplate.

---

## Quick Start

In development (`lynj serve` or `new LynApp(config)` with `config.dev = true`), `/_lyn/admin` is **enabled automatically** and prints its URL on startup:

```text
Lyn Java 0.7.3 serving /path/to/app (Java 17.0.19)
  App:           http://127.0.0.1:8080/
  Studio:        http://127.0.0.1:8080/_lyn/studio (loopback clients only)
  Lyn Admin UI:  http://127.0.0.1:8080/_lyn/admin
  Health:        http://127.0.0.1:8080/_lyn/health
```

Annotate any `.lynj` endpoint or server method with `@Admin`. It lists the function in the console, but doesn't protect its own address: anyone can open a `@Route` such as `/api/admin/stats` below. Add `@Auth("admin")` or `@Permission(...)`, or set `ability`, for data that isn't public:

```java
// ui/api/admin.lynj

@Route("/api/admin/stats")
@Admin(group = "Dashboard", type = Admin.STATS, title = "Board KPIs", order = 1)
public Map<String, Object> adminStats() {
    return mapOf("total", 42, "active", 18, "completed", 24);
}

@Route("/api/admin/tasks")
@Admin(
    group = "Tasks & Audit",
    type = Admin.TABLE,
    title = "All Tasks",
    order = 1,
    columns = {"id", "title", "col", "priority"}
)
public Map<String, Object> adminListTasks(String priority = "") {
    return mapOf("items", TaskBoardStore.list());
}
```

Customize group icons, descriptions, and tab order once during startup using `AdminGroups`:

```java
import dev.lyn.AdminGroups;

AdminGroups.group("Dashboard", "dashboard", 1, "Live KPIs and charts");
AdminGroups.group("Tasks & Audit", "tasks", 2, "Browse tasks, import CSVs, and view audit logs");
AdminGroups.group("Team & Access", "users", 3, "Manage workspace accounts");
AdminGroups.group("Operations", "settings", 4, "Server-only maintenance actions");
```

---

## Discovery Modes

`/_lyn/admin` combines four discovery sources:

1. **Explicit `@Admin` endpoints (`@Route` + `@Admin`)** — invoked over HTTP (`GET`/`POST`/`PUT`/`PATCH`/`DELETE`, including multipart file uploads).
2. **Server RPCs (`@Admin` or convention-matched)** — invoked via `/_lyn/rpc` with named JSON arguments.
3. **Admin-only `.lynj` functions (`@Admin` with no `@Route` and no browser callers)** — never exposed on public `/_lyn/rpc`; callable only via `POST /_lyn/admin/api/invoke` behind the Admin guard and `X-Lyn-Admin: 1` CSRF protection.
4. **Programmatic Java handlers (`AdminRegistry.register(...)`)** — register pure Java lambdas/methods directly in Java code without creating a `.lynj` file.

### Convention Auto-Discovery

When `autoDiscover` is enabled (the default), any endpoint or RPC matching one of these conventions is automatically discovered even without `@Admin`:

- Route path `/admin`, `/admin/*`, `/api/admin`, `/api/admin/*`, or containing `/admin/`
- Method name starting with `admin_` or `admin[A-Z]*`
- `@Auth("...admin...")` ability containing `admin`

Hide any convention-matched method from `/_lyn/admin` with `@Admin(hidden = true)`.

---

## The 9 Typed Renderers (`Admin.*`)

| Constant | Value | Auto-Loads | UI Rendered |
| :--- | :--- | :---: | :--- |
| `Admin.TABLE` | `"table"` | Yes | Searchable, sortable, paginated data table + Export CSV (+ Import CSV button when paired with an `Admin.IMPORT` item in the same group) |
| `Admin.STATS` | `"stats"` | Yes | Responsive KPI stat card grid + nested tables for array fields |
| `Admin.CHART` | `"chart"` | Yes | Horizontal bar chart with percentages and optional per-row `color` |
| `Admin.LOG` | `"log"` | Yes | Chronological log/audit viewer with instant filtering and CSV export |
| `Admin.DETAIL` | `"detail"` | Yes | Structured key/value inspector table for single records or diagnostics |
| `Admin.FORM` | `"form"` | No | Auto-generated typed form with field overrides (`@Admin.Field`) and inline 422 validation errors |
| `Admin.ACTION` | `"action"` | No | Operational button/command with optional `danger = true` styling and inline `confirm` prompt |
| `Admin.IMPORT` | `"import"` | No | CSV drag-and-drop uploader, Paste CSV editor, live table preview, Download Template CSV, and optional Dry Run checkbox |
| `Admin.CUSTOM` | `"custom"` | No | Generic renderer falling back to table/detail/JSON formatting |

### `@Admin` Annotation Reference

```java
@Admin(
    group = "Team & Access",          // Topbar tab name (default "General")
    type = Admin.FORM,                // One of Admin.TABLE/STATS/FORM/ACTION/LOG/DETAIL/CHART/IMPORT/CUSTOM
    title = "Invite Team Member",     // Card title (default humanized method name)
    description = "Send an invite",   // Card subtitle (falls back to Javadoc first paragraph)
    icon = "users",                   // Built-in SVG icon key (e.g. dashboard, users, tasks, settings, shield, key)
    order = 2,                        // Sort order inside the group tab (default 100)
    groupOrder = -1,                  // Optional fallback order for the group tab when AdminGroups.group() is not set
    ability = "team.manage",          // Optional ability needed in the console, at the @Route and over RPC
    columns = {"id", "name", "role"}, // Preferred table column order OR CSV template headers for Admin.IMPORT
    confirm = "Confirm action?",      // Inline confirmation prompt before executing
    danger = false,                   // Red danger accent & button
    autoLoad = "",                    // "true" or "false" to override default auto-load behavior
    submitLabel = "Send Invite",      // Custom submit button label
    hidden = false,                   // Exclude from /_lyn/admin discovery
    fields = {
        @Admin.Field(
            name = "role",
            label = "Workspace Role",
            type = "select",
            options = {"admin=Administrator", "lead=Sprint Lead", "viewer=Viewer"},
            help = "Determines the initial RBAC role."
        )
    }
)
```

---

## CSV Import (`Admin.IMPORT`)

Declare an endpoint accepting `UploadedFile file` and an optional `boolean dryRun = false`:

```java
@Route(value = "/api/admin/tasks/import", methods = {"POST"})
@Admin(
    group = "Tasks & Audit",
    type = Admin.IMPORT,
    title = "Import Tasks (CSV)",
    order = 2,
    columns = {"title", "priority", "col"},
    submitLabel = "Import Tasks"
)
public Map<String, Object> adminImportTasksCsv(UploadedFile file, boolean dryRun = false) {
    if (file == null) {
        return mapOf("ok", false, "error", "Upload a .csv file or paste CSV content");
    }
    return TaskBoardStore.importTasksCsv(file.text(), dryRun);
}
```

`Admin.IMPORT` automatically renders:

- Drag-and-drop `.csv` file zone and **Paste CSV** tab
- Live client-side RFC-4180 CSV preview (row count, column count, first 5 rows)
- **Download Template CSV** generated from `columns = {...}`
- Extra parameter controls (such as `Dry Run` checkbox)
- Automatic **Import CSV** shortcut button next to **Export CSV** on sibling `Admin.TABLE` cards in the same group tab

**Exporting tables as CSV:** cells that a spreadsheet would run as a formula (text starting with `=`, `+`, `-`, `@`, a tab or a line break) are exported with a leading `'`. Plain negative numbers are left alone.

---

## Programmatic Java Handlers (`AdminRegistry`)

Register Java handlers directly from bootstrap code without writing a `.lynj` file:

```java
import dev.lyn.Admin;
import dev.lyn.AdminRegistry;
import dev.lyn.util.Java8;

AdminRegistry.register(
    AdminRegistry.item("flush_cache", (args, req) -> {
        String prefix = String.valueOf(args.getOrDefault("prefix", "all"));
        return Java8.linkedMap("flushed", prefix, "ok", true);
    })
    .group("Operations")
    .type(Admin.ACTION)
    .title("Flush Application Cache")
    .description("Evict cached keys matching prefix")
    .danger(true)
    .confirm("Flush cached entries now?")
    .param("prefix", "String", "all", false)
);
```

---

## Authentication, Security & Production Deployment

`/_lyn/admin` is **fail-closed in production** (`LYN_ENV=production`, `APP_ENV=production`, or `lynj serve --prod`). Calling `app.admin()` in production without at least one authentication mechanism throws `IllegalStateException`.

### Production Configuration Options

```java
import dev.lyn.admin.AdminPanel;
import dev.lyn.auth.LynAuth;

// Option 1: RBAC / Ability Gate (recommended)
LynAuth.defineGate("admin", user -> /* check role or permission */);
app.admin(AdminPanel.config()
    .title("Acme Admin")
    .ability("admin")
    .allowedHosts("admin.acme.com")
);

// Option 2: Environment credentials (LYN_ADMIN_EMAIL / LYN_ADMIN_USER + LYN_ADMIN_PASSWORD_HASH)
// Set LYN_ADMIN_PASSWORD_HASH via LynAuth.hashPassword("...")
app.admin(AdminPanel.config().title("Acme Admin"));

// Option 3: Custom Authenticator callback
app.admin(AdminPanel.config()
    .title("Acme Admin")
    .authenticate((identifier, password, req) -> {
        if ("ops@acme.com".equalsIgnoreCase(identifier) && checkSecret(password)) {
            return Java8.linkedMap("id", 1, "name", "Ops", "email", identifier, "role", "admin");
        }
        return null;
    })
);

// Option 4: Custom Request Guard predicate
app.admin(AdminPanel.config()
    .title("Internal Admin")
    .guard(req -> "expected-token".equals(req.header("x-internal-token")))
);
```

### Built-In Login & Localhost Dev Quick Sign-In

- **Login page**: `GET /_lyn/admin/login` (automatically shown when authentication is required and `builtInLogin(true)` is active; set `.builtInLogin(false)` to redirect 302 to `LynAuth.loginRedirect()` instead). A development server without a password or another rule answers other computers, and visitors who come through a tunnel or proxy, with `403`, on this page too: nobody else can try passwords.
- **Login API**: `POST /_lyn/admin/api/login` — rate-limited to 10 attempts per 60 seconds per address (an IPv6 /64 counts as one) and 20 failures per 5 minutes per account (`HTTP 429` with `Retry-After`; addresses the account has signed in from are exempt from the account limit), constant-time PBKDF2 timing guard, HMAC-SHA256 `HttpOnly; SameSite=Lax` cookie (`lyn_admin_session`).
- **Who gets in**: with a `users` table or `LynAuth.registerUsers(...)`, a correct password isn't enough: the account needs an admin role (`admin`, `super`, `superadmin`, `super_admin`, `owner`), or the `admin.access` or `*` permission, or the ability you set with `.ability(...)`. If your accounts have no role at all, every one of them gets in, so set an ability.
- **Session end**: admin sessions last 8 hours. They end earlier when the account is deleted, its password or role changes, or the environment credentials change. Sessions from a custom `authenticate` callback can't be re-checked and last the full 8 hours.
- **While the database can't be reached**: as long as the `users` table decides who gets in, the console stays closed for everybody, you included: pages answer `403`, the API `503`, and the terminal or the log has the error. Start the database, or set `LYN_ADMIN_PASSWORD` to get in without it. A `guard` of your own goes on deciding.
- **Logout API**: `POST /_lyn/admin/api/logout` — clears `lyn_admin_session` cookie and permission cache.
- **Localhost Dev Quick Admin Sign-In**: `POST /_lyn/admin/api/dev-login` — shown on `/_lyn/admin/login` **only** in development, to a visitor [at this computer](studio-lsp-testing.md#who-counts-as-this-computer) (so not through a tunnel) who opens `localhost`, `*.localhost`, `127.x.x.x` or `[::1]` (a name in `LYN_ADMIN_HOSTS` isn't enough), and only while no `LYN_ADMIN_PASSWORD(_HASH)`, `guard`, `ability` or `authenticate` is set. It lists **only** admin-role accounts (`admin`, `super`, `superadmin`, `super_admin`, `owner`), rejects non-admin accounts with `403`, and is **strictly disabled in production** (`403`). Such a session works only on this computer, and ends when a password is set or the account is no longer an administrator. At a name of your own from `LYN_ADMIN_HOSTS` (`myapp.test`) the page says to open it at `localhost` instead.
- **Showing the console to someone else in development**: use an HTTP tunnel (ngrok, cloudflared), set `LYN_ADMIN_PASSWORD` and add the tunnel's name to `LYN_ADMIN_HOSTS`. Without a sign-in, the console answers only this computer. Raw TCP forwards (`ssh -R`, `ngrok tcp`) and proxies that pass on no address [can't be detected](studio-lsp-testing.md#who-counts-as-this-computer). An app behind a proxy of its own needs `proxy_set_header Host $host;` (nginx) or `ProxyPreserveHost On` (Apache), with its name in `LYN_ADMIN_HOSTS`.

### Built-In Security Headers & CSRF Protection

Every `/_lyn/admin` response carries:

- `Cache-Control: no-store`
- `X-Content-Type-Options: nosniff`
- `X-Frame-Options: DENY`
- `Content-Security-Policy: frame-ancestors 'none'`
- `Cross-Origin-Resource-Policy: same-origin`
- `Referrer-Policy: no-referrer`

Every `/_lyn/admin/api/*` request enforces `X-Lyn-Admin: 1`, rejects cross-site `Sec-Fetch-Site`, validates same-origin `Origin` against `Host`, and checks `Host` against `allowedHosts` / `LYN_ADMIN_HOSTS`. In development, `LYN_ADMIN_PASSWORD(_HASH)` doesn't switch that check off: `localhost`, IP addresses and the allowed names are answered.

---

## Granular RBAC & Permission Objects

Declare **Permission Objects** anywhere in your `.lynj` files using four idiomatic patterns. Lyn Java automatically discovers them at runtime for the `/_lyn/admin#rbac` **Access Control** console and enforces them identically during Java SSR, HTTP endpoints, RPC calls, and browser island reactivity.

### 1. JSX Element Tag (`permission="..."`)

```java
<div class="danger-zone" permission="tasks.delete">
    <button onClick={() -> { deleteTask(id); }}>Delete Task</button>
</div>
```

- When the active user lacks `"tasks.delete"`, the element is omitted completely on both Java SSR and browser island renders.
- The `permission` attribute is **always stripped** so it never leaks into DOM HTML.
- Supports OR lists (`permission="tasks.edit|tasks.manage"`).

### 2. JSX Component Tag (`<Component permission="..." />`)

```java
<BillingPanel permission="billing.view" plan={plan} />
```

### 3. Repeatable `@Permission` Annotation (Components, Endpoints & RPCs)

```java
// Guard a page or child component with an inline fallback component
@Permission(
    value = "billing.view",
    label = "View Billing Dashboard",
    group = "Billing",
    description = "Access invoices and subscription settings",
    fallback = "UpgradeNotice"
)
public LynNode BillingDashboard() {
    return (<section><h1>Billing</h1></section>);
}

// Guard an HTTP endpoint or server RPC (returns 401 for guest, 403 when missing permission)
@Route(value = "/api/tasks/{id}", methods = {"DELETE"})
@Permission(value = "tasks.delete", label = "Delete Tasks", group = "Tasks")
public Map<String, Object> removeTask(String id) {
    return mapOf("deleted", TaskBoardStore.remove(id));
}
```

### 4. Programmatic Checks (`isAllowed()` & `is_allowed()`)

Both `isAllowed("key")` and `is_allowed("key")` are available in top component bodies, JSX expressions, and Java server methods:

```java
public LynNode TaskToolbar() {
    boolean canEdit = isAllowed("tasks.edit|tasks.manage");
    return (
        <div class="toolbar">
            {canEdit ? (<button>Edit Board</button>) : null}
            {is_allowed("audit.view") ? (<a href="/audit">Audit Log</a>) : null}
        </div>
    );
}
```

On pages whose browser code asks for a permission, Lyn Java injects `<meta name="lyn-permissions" content='[...]'>` with the active user's effective permission keys (and merges it automatically during SPA navigation) so browser islands evaluate `__pe.jv.is_allowed(...)` reactively without extra round-trips.

### Wildcards, Roles, User Groups & Database Persistence

- **Wildcards**: `*` matches everything; `tasks.*` matches `tasks.create`, `tasks.delete`; `billing:*` matches `billing:read`, `billing:refund`.
- **Persistence**: When `LynDb.connect(...)` is active, `Permissions` auto-creates 7 tables (`lyn_permission_objects`, `lyn_roles`, `lyn_role_permissions`, `lyn_user_groups`, `lyn_user_group_members`, `lyn_group_roles`, `lyn_user_roles`). When no SQL database is attached, `Permissions` falls back cleanly to a thread-safe in-memory store: make its roles and groups in code (`Permissions.createRole(...)` in `app/AppSetup.java`), since the console's buttons for them are off without a database.
- **`LynAuth.can(...)` integration**: Calling `LynAuth.can("tasks.delete")` checks explicit gates defined via `LynAuth.defineGate(...)` first and seamlessly falls back to `Permissions.allowed("tasks.delete")` when no explicit gate is registered.

```java
import dev.lyn.Permissions;
import java.util.Arrays;

// Define metadata for programmatic permissions
Permissions.define("reports.export", "Export Reports", "Reports", "Download CSV exports");

// Create Roles with granular permissions
Map<String, Object> lead = Permissions.createRole(
    "Sprint Lead", "lead", "Manage sprint board",
    Arrays.asList("tasks.*", "audit.view")
);

// Create User Groups and assign Roles + Members
int leadId = ((Number) lead.get("id")).intValue();
Permissions.createUserGroup(
    "Engineering", "engineering", "Product engineering team",
    Arrays.asList(leadId), Arrays.asList("2")
);

// Inspect effective access for any user
Map<String, Object> snapshot = Permissions.inspectUser(2);
```

### Managing Access Control in `/_lyn/admin`

Access Control is for administrators (an admin role, or the `*` permission). Give someone else the `admin.rbac` permission to let them manage access as well: they can only grant, edit, assign or delete what they hold themselves. Other console users get `403` from `/_lyn/admin/api/rbac*`.

Open **Access Control** in the `/_lyn/admin` topbar (`/_lyn/admin#rbac`) to:

1. **Roles & Permissions** (`#rbac/roles`) — Create/edit/delete roles and toggle discovered Permission Objects grouped by category (including `*` full wildcard).
2. **User Groups** (`#rbac/groups`) — Group users into teams, attach multiple roles per group (unioned automatically), and preview effective permissions.
3. **Permission Objects** (`#rbac/permissions`) — Browse every permission object discovered from `.lynj` files (with source file, line number, component, and syntax tag) or define custom permissions.
4. **Access Inspector** (`#rbac/inspect`) — Pick any user and test live `isAllowed("key")` expressions with full traceability of which group/role granted each permission.
