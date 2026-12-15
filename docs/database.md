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
LynDb.Model tasks = new LynDb.Model("tasks", "tasks");

Map<String, Object> created = tasks.create(mapOf("title", "Audit security", "col", "todo"));
tasks.updateById(created.get("id"), mapOf("col", "done"));
tasks.destroy(created.get("id"));
```
