# Database, Query Builder, Model & Migrations (`LynDb`)

`LynDb` provides a zero-dependency SQLite3 backend **plus** native `java.sql.Connection` JDBC support for **PostgreSQL, MySQL, MariaDB, H2, Oracle, and SQL Server** — with lazy connection registration, opt-in WAL mode, fluent query builder, LiveHub-aware `Model`, and forward-only SQL migrations.

## Connecting & Lazy Registration

```java
import dev.lyn.db.LynDb;
import java.sql.DriverManager;

// 1. Zero-driver SQLite3 (opt-in WAL = false by default to avoid per-request PRAGMA overhead)
LynDb.connect("data/app.sqlite");

// 2. Lazy connection registration (only connects on first query!)
LynDb.register("default", () -> new LynDb.Conn("data/app.sqlite", true, null));

// 3. Any JDBC database (PostgreSQL, MySQL, H2, MariaDB, etc.)
LynDb.register("pg", () -> {
    try {
        java.sql.Connection c = DriverManager.getConnection(
            LynEnv.require("DATABASE_URL"),
            LynEnv.get("DB_USER", "postgres"),
            LynEnv.get("DB_PASS", "")
        );
        return new LynDb.Conn(":jdbc:", false, c);
    } catch (Exception e) {
        throw new RuntimeException(e);
    }
});
```

## Schema Migrations (`LynDb.Migrator`)

Forward-only migrations tracked in `_lyn_migrations`:

```java
Map<String, String> migrations = new LinkedHashMap<>();
migrations.put("001_create_tasks",
    "CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, col TEXT NOT NULL DEFAULT 'todo');");
migrations.put("002_add_priority",
    "ALTER TABLE tasks ADD COLUMN priority TEXT NOT NULL DEFAULT 'medium';");

List<String> applied = new LynDb.Migrator().run(migrations);
```

## Fluent Query Builder (`LynDb.table(...)`)

```java
// Insert (returns generated row ID on SQLite)
Long id = LynDb.table("tasks").insert(mapOf(
    "title", "Ship Java 8 support",
    "col", "doing",
    "priority", "high"
));

// Select with where, operators, IN, ordering, limit/offset
List<Map<String, Object>> urgent = LynDb.table("tasks")
    .select("id", "title", "col", "priority")
    .where("priority", "high")
    .where("col", "IN", listOf("todo", "doing"))
    .orderBy("id", "DESC")
    .limit(20)
    .get();

Map<String, Object> first = LynDb.table("tasks").where("id", id).first();
int total = LynDb.table("tasks").where("col", "done").count();
boolean hasAny = LynDb.table("tasks").where("priority", "high").exists();

// Update & Delete
LynDb.table("tasks").where("id", id).update(mapOf("col", "done"));
LynDb.table("tasks").where("id", id).delete();
```

Query a secondary named connection with `LynDb.table("events", "pg")`.

## Model with Automatic LiveHub Broadcasts

Bind a `LynDb.Model` to a `liveChannel` so every `create`, `updateById`, and `destroy` automatically pushes a real-time event to subscribed `live()` components:

```java
LynDb.Model tasks = new LynDb.Model("tasks", "tasks").fillable("title", "col");

Map<String, Object> created = tasks.create(mapOf("title", "Audit security", "col", "todo"));
tasks.updateById(created.get("id"), mapOf("col", "done"));
tasks.destroy(created.get("id"));
```

### Transactions

On a JDBC connection, `transaction(...)` commits when the work returns and rolls back when it throws (the exception is rethrown). Nested calls use SAVEPOINTs. A model's live event goes out only after COMMIT, and not at all after a ROLLBACK, so subscribers never re-read a row that isn't visible yet:

```java
LynDb.Conn db = LynDb.connection();
Map<String, Object> order = db.transaction(() -> {
    Map<String, Object> o = orders.create(mapOf("title", "Audit"));
    lines.create(mapOf("order_id", o.get("id"), "sku", "A-1"));
    return o;
}); // both live events are published here

db.afterCommit(() -> mailer.sendReceipt(order)); // your own work, also run after COMMIT
```

All threads share the JDBC connection. While a `transaction(...)` runs, statements from other threads wait for it (up to 30 seconds, then they throw), so they can't become part of it. Keep transactions short, and don't wait inside one for another thread that uses the same connection.

A transaction you begin on the JDBC connection yourself (`setAutoCommit(false)`) is seen too: the events wait until it is over and go out at the next write or `db.flushDeferred()`. Lyn can't tell its COMMIT from a ROLLBACK, so prefer `transaction(...)`.

```java
LynDb.Conn db = LynDb.connect("data/app.sqlite");   // the sqlite3 CLI driver, no JDBC jar
db.transaction(() -> {
    db.table("accounts").where("id", from).update(mapOf("balance", fromBalance - 100));
    db.table("accounts").where("id", to).update(mapOf("balance", toBalance + 100));
}); // one sqlite3 process from BEGIN IMMEDIATE to COMMIT; ROLLBACK if the work throws
```

On the sqlite3 CLI driver the same rules hold (SAVEPOINTs, `afterCommit`, other threads wait). Another process writing meanwhile waits up to 5 s for the lock.

### Bound values

```java
db.query("SELECT * FROM notes WHERE body = ? AND note <> '?'", listOf(userText)); // '?' in quotes stays text
```

Values are always bound, never written into the SQL: on the sqlite3 CLI driver they go through the CLI's parameter table, so quotes, backslashes and newlines in a value are data. Text containing a NUL character is refused there (pass `byte[]`, or use JDBC).

### Mass assignment

`create` and `updateById` usually receive a map straight from the browser (an RPC argument or a form). If that map could set any column, a user could send `{"title":"x","role":"admin"}`. A model is therefore closed until you say which columns it accepts:

- `fillable("title", "col")`: only these columns can be written (an allow-list; recommended).
- `guarded("role", "owner_id")`: every column except these.
- `guarded()` with no columns: every column, for models that never see client input.

A model with neither refuses to write (`IllegalStateException`). A key that isn't fillable, is guarded (in any letter case), or isn't a plain identifier (`is_admin;--`) is refused with a `400`; it is never silently dropped or rewritten. Set server-owned columns yourself after `create`, or with `LynDb.table(...)`, which is a developer API and isn't filtered.

Table and column names passed to the query builder must be plain identifiers (`[A-Za-z_][A-Za-z0-9_]*`). Anything else throws, rather than being rewritten to a different column.
