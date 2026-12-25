# Lyn Java (`.lynj`)

**Zero-dependency full-stack JSX-in-Java reactive web framework — supporting Java 8 through the latest JDK (Java 8, 11, 17, 21, 27+).**

**[Lyn Java on lynjsx.com](https://lynjsx.com/java)** · [Guides](https://lynjsx.com/java/docs) · [Live demos](https://lynjsx.com/java/demo)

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
- **Zero Runtime Dependencies**: Uses only the JDK standard library (`javax.tools.JavaCompiler`, `com.sun.net.httpserver.HttpServer`, `java.sql`, `javax.crypto`, `java.net.HttpURLConnection`). Prebuilt minified browser runtime ships inside `lyn-java-0.9.1.jar`.
- **0 Bytes JS on Static Pages**: Pure display `.lynj` components render directly to HTML strings on the JVM with zero browser JavaScript emitted.
- **Zero `async`/`await` Boilerplate**: Calling a server method like `createTask(title)` inside an event handler automatically compiles to an awaited RPC over `POST /_lyn/rpc`.
- **Battery-Included Full Stack**:
  - `LynEnv` (`.env` loader + typed getters)
  - `LynDb` (lazy `register`, opt-in WAL SQLite3 + any JDBC `java.sql.Connection`, Query Builder with joins and upserts, `Model` with `liveChannel` and relations, `Schema` and `lynj migrate`)
  - `LynCache` (`MemoryStore`, `FileStore`, pure-Java TCP RESP2 `RedisStore`)
  - `LynQueue` (durable disk queue, exponential retries, live `job.progress(pct, msg)` → `jobProgress(id)`)
  - `LynSchedule` (5-field cron runner)
  - `LynStorage` (`LocalDisk` + pure-Java AWS SigV4 `S3Disk` for S3 / R2 / MinIO)
  - `LynMail` (`ArrayDriver`, `LogDriver`, pure-Java TCP `SmtpDriver`)
  - `LynAuth` (JCA `PBKDF2WithHmacSHA256`, HMAC-SHA256 signed sessions, constant-time CSRF, OAuth 2.0 PKCE `S256`, `LynAuth.can(...)` delegation to `Permissions`)
  - `AdminPanel`, `Admin`, `Permissions` (built-in `/_lyn/admin` Application Admin Console with 9 typed renderers, CSV Import/Export, Login + Localhost Admin Picker, SVG-only icons, a Docs tab, Access Control tab, and granular RBAC Permission Objects)
  - `LynEvents` (synchronous domain event bus)
  - `LynService` (HMAC-SHA256 signed microservices RPC mesh, `@Service("name")` functions + `lynj serve --split`)
- **Built-in Tooling & State-Preserving HMR**: `lynj` CLI, zero-config **Hot Module Replacement** (`/_lyn/hmr` with SSE push + JSON poll fallback, state/scroll-preserving `.lynj`/`.java` hot-swap, CSS-only hot-swap, live compile error overlay, strictly loopback-only and disabled under `--prod`), unified **Lyn Studio (`/_lyn/studio`)** with topbar `Admin` link, **Lyn Admin (`/_lyn/admin`)**, built-in **LSP 3.17** (`lynj lsp`), and fluent **`LynAppTester`**.

## Quick Start

### What it needs

A **JDK 8 or newer** (any vendor, up to the latest; not only a JRE: Lyn compiles your pages with its `javac`), and the
`sqlite3` program for the SQLite database of a new app. With another database you need its JDBC driver instead.

```bash
sudo apt install git default-jdk-headless sqlite3     # Ubuntu, Debian
brew install openjdk                                  # macOS, which has git and sqlite3; follow what brew says about PATH
```

### Install

```bash
git clone --branch v0.9.1 https://github.com/lynjsx/lyn-java.git ~/lyn-java
mkdir -p ~/.local/bin && ln -s ~/lyn-java/bin/lynj ~/.local/bin/lynj
export PATH="$HOME/.local/bin:$PATH"          # and the same line in ~/.profile or ~/.zshrc
lynj version
```

The first `lynj` compiles Lyn itself, which takes some seconds.

### A new app

```bash
lynj new my-app
cd my-app
lynj migrate
lynj serve
```

`lynj new` prints these steps too, written for your machine. Open http://127.0.0.1:8080/ for the app and
http://127.0.0.1:8080/_lyn/studio for **Lyn Studio**. The app has a sign-up, a sign-in and a page for people who are signed in;
`lynj new my-app --minimal` has pages only, `--api` endpoints only, and `--saas` has projects and settings too.

**Lyn Admin** is at http://127.0.0.1:8080/_lyn/admin. To look at an example first: `lynj serve ~/lyn-java/examples/taskboard`.
The [Getting Started](docs/getting-started.md) guide goes on from here.

## Application Admin Console (`/_lyn/admin`) & Granular RBAC

Lyn Java ships a zero-dependency **Application Admin Console** at `/_lyn/admin` designed for both development and production, paired with a **Granular RBAC & Permission Objects** engine (`dev.lyn.Permission`, `dev.lyn.Permissions`):

- **9 typed renderers**: `Admin.TABLE`, `Admin.STATS`, `Admin.CHART`, `Admin.LOG`, `Admin.DETAIL`, `Admin.FORM`, `Admin.ACTION`, `Admin.IMPORT`, and `Admin.CUSTOM` — auto-discovered by convention or configured with `@Admin` and `AdminRegistry.register(...)`.
- **CSV Import & Export**: drag-and-drop CSV upload, Paste CSV live RFC-4180 preview, Download Template CSV, and paired Export/Import CSV toolbars.
- **Built-in Login & Localhost Admin Picker**: rate-limited login (`/_lyn/admin/login`), HMAC-SHA256 `HttpOnly` sessions, fail-closed production enforcement, and one-click localhost dev quick sign-in for admin-role accounts.
- **SVG-only UI & Built-in Docs**: crisp SVG-only icons (zero emojis), and a Docs tab with 9 guides in Java.
- **Access Control tab & Permission Objects**: declare permissions directly in `.lynj` JSX (`<div permission="tasks.delete">`, `<BillingPanel permission="billing.view" />`), via repeatable `@Permission(...)`, or with `isAllowed("key")` / `is_allowed("key")`, then manage **Roles** and **User Groups** in `/_lyn/admin#rbac`.

See the full [Admin Console (`/_lyn/admin`) & Granular RBAC](docs/admin.md) guide.

## Documentation

For AI coding assistants and LLMs, see [llms.txt](llms.txt).

| Guide | Topic |
|---|---|
| [Getting Started](docs/getting-started.md) | Requirements (JDK 8–latest), install, the first app, project layout, deploying, Maven |
| [Project Structure & lyn.json](docs/project-structure.md) | The folders and settings every Lyn port shares, `lynj new`, upgrading older projects |
| [Common Snippets](docs/snippets.md) | Copy-pasteable `.lynj` & Java patterns |
| [CLI Reference](docs/cli.md) | `lynj new`, `serve`, `check`, `build`, `migrate`, `make:*`, `make:crud`, `queue:work`, `lsp` |
| [Components & State](docs/components.md) | `state()`, derived expressions, `call()`, HTML5 DnD, `zIndexNext()` |
| [Pages, Layouts & SPA](docs/pages.md) | File routing, `[id].lynj`, `layout.lynj`, reactive `Page.*`, `navigate()` |
| [UI Components](docs/ui-components.md) | Pre-built `DataTable`, `VirtualList`, `CrudPanel`, `Pagination`: beginner-friendly guide with use cases, saving to a database, customizing and troubleshooting; `lynj ui:add`, shareable bundles |
| [Shared Context](docs/context.md) | Cross-island `context()` sharing |
| [Browser Stdlib](docs/browser-stdlib.md) | Tree-shaken `__pe.jv.*` Java helpers |
| [Endpoints & Uploads](docs/endpoints.md) | `@Route`, `@Auth`, `@RateLimit`, `validate()`, multipart uploads |
| [Database & ORM](docs/database.md) | `LynDb`, SQLite3, JDBC (PostgreSQL/MySQL/H2), `Model`, `Schema`, `lynj migrate` |
| [Caching](docs/cache.md) | `MemoryStore`, `FileStore`, pure-Java TCP `RedisStore` |
| [Uploads & Storage](docs/uploads-and-storage.md) | `UploadedFile`, `LocalDisk`, pure-Java AWS SigV4 `S3Disk` |
| [Mail](docs/mail.md) | `ArrayDriver`, `LogDriver`, TCP `SmtpDriver`, `.lynj` HTML emails |
| [Auth & Middleware](docs/auth-and-middleware.md) | PBKDF2, HMAC sessions, CSRF, OAuth 2.0 PKCE, `app.use(...)`, `LynAuth.can(...)` & RBAC |
| [Admin Console (/_lyn/admin) & Granular RBAC](docs/admin.md) | `/_lyn/admin` console, 9 typed renderers, CSV import/export, Permission Objects, Roles & User Groups |
| [Realtime Live Hub](docs/live.md) | `live()`, `liveNotify()`, ETag 304 polling (SSE for other clients), channel allowlists |
| [Queue & Schedule](docs/queue-and-schedule.md) | Durable `LynQueue`, live job progress UI, 5-field `LynSchedule` |
| [Microservices](docs/microservices.md) | `LynService` HMAC-SHA256 RPC mesh & `--split` |
| [Spring Boot & Servlet](docs/spring-and-servlet.md) | Zero-dep Thymeleaf/JSP `ViewHelper`, `jakarta.servlet` & `javax.servlet` |
| [Studio, HMR, LSP & Testing](docs/studio-lsp-testing.md) | State-preserving HMR (`/_lyn/hmr`), `/_lyn/studio`, `lynj lsp`, and `LynAppTester` |

## Running Lyn Java's own tests

```bash
bin/test
```

It compiles `src/main/java` to Java 8 bytecode, compiles the tests, and runs `dev.lyn.LynJavaTestSuite`, which also runs the browser runtime's tests in Node. It needs a JDK 8 or newer (`$JAVA_HOME`, else `javac` on `PATH`), `node` and `sqlite3`. CI runs it on JDK 8, 17, 25 and 27 (`.github/workflows/tests.yml`).

`bin/coverage` runs the same tests with [JaCoCo](https://www.jacoco.org/jacoco/) (downloaded to `build/tools/`, only for this) and fails when fewer lines are tested than the minimums in `test/coverage.mjs`; CI runs it on JDK 17.
