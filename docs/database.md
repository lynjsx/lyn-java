# Database, Query Builder, Model & Migrations (`LynDb`)

`LynDb` provides a zero-dependency SQLite3 backend **plus** native `java.sql.Connection` JDBC support for **PostgreSQL, MySQL, MariaDB and H2** (others, such as SQL Server, through `query()`/`execute()` with your own SQL) — with lazy connection registration, opt-in WAL mode, fluent query builder, LiveHub-aware `Model`, schema builder and migrations.

## Connecting & Lazy Registration

A project made with `lynj new` has a database already: `"database": "database/app.sqlite"` in `lyn.json` is the default connection, opened on the first query, unless `app/AppSetup.java` connects another one. It needs the `sqlite3` program on the `PATH` (`sudo apt install sqlite3`; macOS has it), no driver. The rest of this section is for other databases and for several of them.

```java
import dev.lyn.db.LynDb;
import java.sql.DriverManager;

// 1. Zero-driver SQLite3 (opt-in WAL = false by default to avoid per-request PRAGMA overhead)
LynDb.connect("database/app.sqlite");

// 2. Lazy connection registration (only connects on first query!)
LynDb.register("default", () -> new LynDb.Conn("database/app.sqlite", true, null));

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

```java
LynDb.Conn db = LynDb.connection("pg");
db.dialect();                              // POSTGRES, from the driver's product name
db.dialect(LynDb.Dialect.POSTGRES);        // or say it, for a compatible database
```

Names are quoted for the database: `` `title` `` on MySQL and MariaDB, `"title"` elsewhere. SQLite checks foreign keys only after `PRAGMA foreign_keys = ON` on the same connection.

## Migrations

```bash
lynj make:migration create_notes   # database/migrations/M2026_12_18_120000_create_notes.java
lynj migrate                       # runs what hasn't run, by name
lynj migrate:status                # also in Lyn Studio: Database -> Migrations
lynj migrate:rollback --step=1
```

```java
public final class M2026_12_18_120000_create_notes implements LynDb.Migration {
    public void up(LynDb.Conn db) {
        LynDb.Schema.create(db, "notes", t -> {
            t.id();
            t.foreignId("user_id").references("users").onDelete("cascade");
            t.string("title", 140);
            t.text("body").nullable();
            t.bool("done").defaultTo(false);
            t.timestamps();                // created_at, updated_at
            t.softDeletes();               // deleted_at
            t.index("user_id", "done");
        });
    }

    public void down(LynDb.Conn db) { LynDb.Schema.drop(db, "notes"); }
}
```

```java
LynDb.Schema.table(db, "notes", t -> {     // change a table
    t.string("slug").nullable().unique();
    t.dropColumn("body");
});
```

The same code makes the right table on SQLite, PostgreSQL and MySQL: also `integer`, `bigInteger`, `number`, `decimal(name, digits, decimals)`, `timestamp` and `unique(cols...)`. Each migration runs in a transaction, so one that fails leaves nothing behind (MySQL commits at every `CREATE` and `ALTER`). The error begins with the migration's name and says which ones ran before it; those stay.

### Raw SQL migrations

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

// Conditions
LynDb.table("tasks").whereIn("col", listOf("todo", "doing")).whereNotNull("title")
    .whereGroup(q -> q.where("priority", "high").orWhere("title", "LIKE", "urgent%"))
    .get();                                                  // also whereNotIn, whereNull

// Joins
LynDb.table("notes").join("users", "users.id", "=", "notes.user_id")   // or leftJoin
    .select("notes.title", "users.name as author").where("users.name", "Ann").get();

// One column, totals, groups
List<Object> titles = LynDb.table("tasks").orderBy("id", "ASC").pluck("title");
Number sum = LynDb.table("orders").sum("amount");            // also avg, min, max
LynDb.table("tasks").select("col", "count(*) as total").groupBy("col").having("count(*)", ">", 5).get();

// Insert or update, by a unique index
LynDb.table("users").upsert(mapOf("email", "ann@x.io", "name", "Ann"), "email");
LynDb.table("users").upsert(rows, listOf("email"), listOf("name"));    // update only name

// Update & Delete
LynDb.table("tasks").where("id", id).update(mapOf("col", "done"));
LynDb.table("tasks").where("id", id).delete();
int deleted = LynDb.table("tasks").where("id", id).deleteCount();   // also updateCount(...): 0 when no row was changed
```

`update` and `delete` (also `updateCount` and `deleteCount`) change every row that the conditions match. After `limit`, `offset`, `join`, `groupBy` or `having` they throw and change nothing: read the ids first, then `whereIn("id", ids)`.

Operators are `=`, `!=`, `<>`, `<`, `<=`, `>`, `>=`, `LIKE`, `NOT LIKE`, `IN` and `NOT IN` (`join` and `having` take the first seven). Any other throws `IllegalArgumentException`: it isn't read as `=`.

Query a secondary named connection with `LynDb.table("events", "pg")`. Lyn Studio's **Database** tab then lets you choose the connection.

## Model with Automatic LiveHub Broadcasts

Bind a `LynDb.Model` to a `liveChannel` so every `create`, `updateById`, and `destroy` automatically pushes a real-time event to subscribed `live()` components:

```java
LynDb.Model tasks = new LynDb.Model("tasks", "tasks").fillable("title", "col");

Map<String, Object> created = tasks.create(mapOf("title", "Audit security", "col", "todo"));
tasks.updateById(created.get("id"), mapOf("col", "done"));
tasks.destroy(created.get("id"));
```

### Relations, hidden columns, soft deletes

```java
LynDb.Model users = new LynDb.Model("users", null).fillable("name", "email").hidden("password");
LynDb.Model notes = new LynDb.Model("notes", "notes").fillable("title", "user_id").timestamps().softDeletes();
notes.belongsTo("user", users, "user_id");
users.hasMany("notes", notes, "user_id");                    // also hasOne

notes.all("user");                                           // each row has "user"; two queries in all
users.find(1, "notes.user");                                 // nested
notes.load(notes.query().limit(10).get(), "user");           // your own query

notes.destroy(id);                                           // sets deleted_at
notes.restore(id);
notes.withTrashed().get();
```

`hidden` columns are in no row that `all`, `find`, `create`, `updateById` or `load` returns, related rows included. `query().get()` returns them: pass its rows through `load`.

`query()` leaves out soft-deleted rows whatever `where` and `orWhere` say after it, also when it updates or deletes.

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
LynDb.Conn db = LynDb.connect("database/app.sqlite");   // the sqlite3 CLI driver, no JDBC jar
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

Values are always bound, never written into the SQL: on the sqlite3 CLI driver they go through the CLI's parameter table, so quotes, backslashes and newlines in a value are data. Text containing a NUL character is refused there (pass `byte[]`, or use JDBC). With sqlite3 3.44 to 3.47, control characters other than tabs and line breaks are stored correctly but read back wrong (an escape character as `u001b`): use 3.48 or newer, or JDBC. The bytes of a BLOB can be read back from 3.48 on too; before that, select `hex(column)`. Studio's SQL Runner shows both as they are with every version.

### Mass assignment

`create` and `updateById` usually receive a map straight from the browser (an RPC argument or a form). If that map could set any column, a user could send `{"title":"x","role":"admin"}`. A model is therefore closed until you say which columns it accepts:

- `fillable("title", "col")`: only these columns can be written (an allow-list; recommended).
- `guarded("role", "owner_id")`: every column except these.
- `guarded()` with no columns: every column, for models that never see client input.

A model with neither refuses to write (`IllegalStateException`). A key that isn't fillable, is guarded (in any letter case), or isn't a plain identifier (`is_admin;--`) is refused with a `400`; it is never silently dropped or rewritten. Set server-owned columns yourself after `create`, or with `LynDb.table(...)`, which is a developer API and isn't filtered.

Table and column names passed to the query builder must be plain identifiers (`[A-Za-z_][A-Za-z0-9_]*`), a column optionally with its table (`notes.title`). Anything else throws, rather than being rewritten to a different column.
