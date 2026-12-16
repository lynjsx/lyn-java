# Lyn Java (`.lynj`)

**Zero-dependency full-stack JSX-in-Java reactive web framework — supporting Java 8 through the latest JDK (Java 8, 11, 17, 21, 27+).**

Write server-rendered HTML, reactive browser state, HTML5 Drag-and-Drop, realtime `live()` subscriptions, file uploads with progress via `call()`, JSON endpoints, and durable background jobs in **pure Java `.lynj` files** — with **zero Maven/Gradle runtime dependencies**, **zero Node.js build step**, and **0 bytes of JavaScript** shipped for static components.

```java
public List<Map<String, Object>> listTasks() {
    return LynDb.table("tasks").orderBy("id", "DESC").get();
}

public Map<String, Object> createTask(String title) {
    validate(mapOf("title", title), stringMap("title", "required|min:2"));
    Long id = LynDb.table("tasks").insert(mapOf("title", trim(title), "col", "todo"));
    liveNotify("tasks", mapOf("action", "create", "id", id));
    return mapOf("id", id, "title", title);
}

public LynNode TaskList() {
    List<Map<String, Object>> tasks = live("tasks", listTasks());
    String title = state("");
    Page.title("Tasks (" + size(tasks) + ")");

    return (
        <section>
            <input value={title} onInput={e -> { title = e.target.value; }} />
            <button onClick={() -> {
                createTask(title);
                title = "";
                tasks = listTasks();
            }}>Add Task</button>
            <ul>
                {map(tasks, t -> (<li>{get(t, "title")}</li>))}
            </ul>
        </section>
    );
}
```

## Why Lyn Java?

- **Java 8 to Latest JDK**: Compiled to Java 8 bytecode (`major version 52`) and tested across Java 8+ APIs through OpenJDK 17 & 27. Works seamlessly in legacy Java 8 enterprise stacks, Spring Boot 2 (`javax.servlet`), Spring Boot 3 (`jakarta.servlet`), and standalone JDK `HttpServer`.
- **Zero Runtime Dependencies**: Uses only the JDK standard library (`javax.tools.JavaCompiler`, `com.sun.net.httpserver.HttpServer`, `java.sql`, `javax.crypto`, `java.net.HttpURLConnection`). Prebuilt minified browser runtime ships inside `lyn-java-0.1.0.jar`.
- **0 Bytes JS on Static Pages**: Pure display `.lynj` components render directly to HTML strings on the JVM with zero browser JavaScript emitted.
- **Zero `async`/`await` Boilerplate**: Calling a server method like `createTask(title)` inside an event handler automatically compiles to an awaited RPC over `POST /_lyn/rpc`.
- **Battery-Included Full Stack**:
  - `LynEnv` (`.env` loader + typed getters)
  - `LynDb` (lazy `register`, opt-in WAL SQLite3 + any JDBC `java.sql.Connection`, Query Builder, `Model` with `liveChannel`, `Migrator`)
  - `LynCache` (`MemoryStore`, `FileStore`, pure-Java TCP RESP2 `RedisStore`)
  - `LynQueue` (durable disk queue, exponential retries, live `job.progress(pct, msg)` → `jobProgress(id)`)
  - `LynSchedule` (5-field cron runner)
  - `LynStorage` (`LocalDisk` + pure-Java AWS SigV4 `S3Disk` for S3 / R2 / MinIO)
  - `LynMail` (`ArrayDriver`, `LogDriver`, pure-Java TCP `SmtpDriver`)
  - `LynAuth` (JCA `PBKDF2WithHmacSHA256`, HMAC-SHA256 signed sessions, constant-time CSRF, OAuth 2.0 PKCE `S256`)
  - `LynEvents` (synchronous domain event bus)
  - `LynService` (HMAC-SHA256 signed microservices RPC mesh + `lynj serve --split`)
- **Built-in Tooling**: `lynj` CLI, unified **Lyn Studio (`/_lyn/studio`)**, built-in **LSP 3.17** (`lynj lsp`), and fluent **`LynAppTester`**.

## Quick Start

```bash
# Scaffold a new project
./bin/lynj new myapp

# Start standalone JDK HttpServer + Lyn Studio
./bin/lynj serve myapp --port 8084

# Or run the included zero-JS Drag-and-Drop TaskBoard showcase
./bin/lynj serve examples/taskboard --port 8084
```

Open `http://127.0.0.1:8084/` for the app and `http://127.0.0.1:8084/_lyn/studio` for **Lyn Studio**.

## Documentation

| Guide | Topic |
|---|---|
| [Getting Started](docs/getting-started.md) | Requirements (JDK 8–latest), Maven/JAR install, project layout |
| [Common Snippets](docs/snippets.md) | Copy-pasteable `.lynj` & Java patterns |
| [CLI Reference](docs/cli.md) | `lynj new`, `serve`, `check`, `list`, `compile`, `queue:work`, `lsp` |
| [Components & State](docs/components.md) | `state()`, derived expressions, `call()`, HTML5 DnD, `zIndexNext()` |
| [Pages, Layouts & SPA](docs/pages.md) | File routing, `[id].lynj`, `layout.lynj`, reactive `Page.*`, `navigate()` |
| [UI Components](docs/ui-components.md) | Pre-built `DataTable`, `VirtualList`, `CrudPanel`, `Pagination`: beginner-friendly guide with use cases, saving to a database, customizing and troubleshooting; `lynj ui:add`, shareable bundles |
| [Shared Context](docs/context.md) | Cross-island `context()` sharing |
| [Browser Stdlib](docs/browser-stdlib.md) | Tree-shaken `__pe.jv.*` Java helpers |
| [Endpoints & Uploads](docs/endpoints.md) | `@Route`, `@Auth`, `@RateLimit`, `validate()`, multipart uploads |
| [Database & ORM](docs/database.md) | `LynDb`, SQLite3, JDBC (PostgreSQL/MySQL/H2), `Model`, `Migrator` |
| [Caching](docs/cache.md) | `MemoryStore`, `FileStore`, pure-Java TCP `RedisStore` |
| [Uploads & Storage](docs/uploads-and-storage.md) | `UploadedFile`, `LocalDisk`, pure-Java AWS SigV4 `S3Disk` |
| [Mail](docs/mail.md) | `ArrayDriver`, `LogDriver`, TCP `SmtpDriver`, `.lynj` HTML emails |
| [Auth & Middleware](docs/auth-and-middleware.md) | PBKDF2, HMAC sessions, CSRF, OAuth 2.0 PKCE, `app.use(...)` |
| [Realtime Live Hub](docs/live.md) | `live()`, `liveNotify()`, SSE + ETag 304, channel allowlists |
| [Queue & Schedule](docs/queue-and-schedule.md) | Durable `LynQueue`, live job progress UI, 5-field `LynSchedule` |
| [Microservices](docs/microservices.md) | `LynService` HMAC-SHA256 RPC mesh & `--split` |
| [Spring Boot & Servlet](docs/spring-and-servlet.md) | Zero-dep Thymeleaf/JSP `ViewHelper`, `jakarta.servlet` & `javax.servlet` |
| [Studio, LSP & Testing](docs/studio-lsp-testing.md) | `/_lyn/studio`, `lynj lsp`, and `LynAppTester` |
