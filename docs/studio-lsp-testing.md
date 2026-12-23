# Hot Module Replacement (HMR), Lyn Studio, LSP 3.17 & Testing (`LynAppTester`)

Lyn Java ships with the same built-in developer experience shared across the LynJSX ecosystem: **state-preserving Hot Module Replacement (HMR)**, **Lyn Studio**, a zero-dependency **LSP 3.17 language server**, and **`LynAppTester`**.

## Hot Module Replacement (HMR, `/_lyn/hmr`)

Enabled automatically in development (`"dev": true` in `lyn.json` and not in production), Lyn Java's HMR shares the exact `hmr.js` protocol used across `phpeir` and `lyn-go`:

- **Document markers & runtime loading**: Dev pages emit `<meta name="lyn-hmr" content="/_lyn/hmr">` in `<head>`, tag every external runtime `<script>` with `data-lyn-runtime`, and tag the inline helper + component registration `<script>` with `data-lyn-components`. In dev mode, all runtime modules (`blocks`, `components`, `context`, `server`, `live`, `call`, `nav`, `hmr`) are loaded upfront so adding `state()`, `live()`, `call()`, or `context()` to a page hot-swaps without a full reload.
- **State-preserving hot-swap**: When `.lynj` files, helper `.java` files under `app/` or `ui/`, or `lyn.json` change, `LynProject` recompiles in-process, atomically swaps the `URLClassLoader`, and `hmr.js` replaces the page body in place while preserving each island's `state()` (matched by component & position), shared `context()`, scroll position, and dispatching a `lyn:hot` event.
- **CSS-only hot-swap**: Editing any `.css` file under `public/` updates only the `css` fingerprint; `hmr.js` cache-busts local `<link rel="stylesheet">` tags with `?lyn-hmr=<timestamp>` without touching the DOM or resetting state.
- **Compile error overlay & instant recovery**: `LynProject.hmrFingerprint()` computes `code` and `css` SHA-1 digests purely from file metadata/content (never compiling), and `LynApp` serves `/_lyn/hmr` *before* triggering `reloadIfChanged()`. If a `.lynj` file has a JSX syntax or `javac` type error, `/_lyn/hmr` still returns `200 OK` with the updated `code` hash, while `GET /` returns HTTP `500` (`<title>Lyn error</title>` + `<pre>`) without poisoning dirty tracking. `hmr.js` displays a top error overlay and automatically clears it and swaps the fixed page the moment you save.
- **SSE push + JSON poll fallback**: `DevServer` upgrades `GET /_lyn/hmr` requests with `Accept: text/event-stream` to a live SSE push stream (`data: {"code":...,"css":...,"version":...}\n\n` on a dedicated daemon pool so open tabs never starve HTTP workers). Plain requests (and Spring Boot / Servlet deployments via `ServletAdapter`) receive a `Cache-Control: no-store` JSON snapshot and `hmr.js` automatically falls back to polling.
- **Security & `--prod` disablement**: `/_lyn/hmr` enforces the same local-developer checks as Studio (dev mode + non-production env, a visitor [at this computer](#who-counts-as-this-computer), local `Host` header, no cross-site `Sec-Fetch-Site` or off-origin `Origin`). In production (`--prod`, `dev: false`, or `LYN_ENV`/`APP_ENV=production`), `<meta name="lyn-hmr">` and `hmr.js` are never emitted, production pages remain 100% tree-shaken (0 bytes JS on static MPA pages), and `/_lyn/hmr` returns `404`.

## Lyn Studio (`/_lyn/studio`)

Lyn Studio is on in development (`"studio": true` in `lyn.json`, not in production). It shows what the project has and what the app does, and it can run SQL, work queued jobs, sign you in as another user and write component files. The page is the same in every Lyn port.

| Tab | What is in it |
| --- | --- |
| **Overview** | Health & Summary: Java version, counts of pages, endpoints, server functions and components, build time. Environment: `.env` with the middle of secrets hidden (below). Cache: the entries of the `LynCache` store, delete one or all |
| **Routes & RPC** | Pages, JSON endpoints and server functions with their guards, `@Service` functions and where they run, and the RPC Playground that calls a function |
| **Components** | The component graph ([below](#components-the-component-graph)) |
| **Auth & Middleware** | Sign in as another user, which guard and `@Middleware` each route has, the `app.use(...)` stack |
| **Database** | Tables with their columns and rows, the SQL Runner, migrations (run, roll back the last batch), Queue & Jobs (work, retry, forget). With a second connection you choose one above the tables, the SQL and the migrations ([below](#environment-sql-and-the-profiler)) |
| **Activity** | Live events, scheduled tasks with **Run now**, and the mail the app sent ([below](#activity-live-events-scheduled-tasks-and-mail)) |
| **UI & Generator** | The built-in components, components from GitHub, the CRUD Generator, export and install bundles |
| **Profiler** | The last requests: status, time, SQL queries with their times, session and `live()` details; page loads, RPC calls and errors apart |
| **Diagnostics** | What `lynj check` says: every error with its file and line, and each file that was checked |

### Who can open it

Studio exposes routes, the environment and data, so it answers only a local developer:

- only in development. `APP_ENV=production` and `lynj serve --prod` turn it off, whatever `lyn.json` says;
- the visitor must be [at this computer](#who-counts-as-this-computer), and the `Host` header must be `localhost`, `*.localhost` or an IP address (this blocks DNS-rebinding pages, which need a name). Add other dev host names to `"studio_hosts"` or to `LYN_STUDIO_HOSTS` in `.env` (separated by commas), or set `"studio_remote": true` for a dev container you reach over the network (that lifts both checks);
- requests that another site's page sent are refused, and everything that changes something takes only `POST` with the `X-Lyn-Studio: 1` header (in tests, use `LynAppTester.studioPost(...)`).

To open it to other computers, or in production, give it a guard. Studio runs SQL and writes code into the project, so ask for more than a signed-in user:

```java
app.studio(req -> LynAuth.can("studio"), "admin.example.com");   // guard, then the host names it answers at
```

### Who counts as this computer

Studio, hot reload, the Admin Console without a sign-in and its quick sign-in answer only a visitor at this computer:

- the connection comes from `127.x.x.x` or `::1`, **and**
- every address in the headers that tunnels and proxies send is this computer's too: `X-Forwarded-For`, `X-Real-IP`, `CF-Connecting-IP`, `True-Client-IP`, `X-Client-IP`, `X-Cluster-Client-IP`, `Fly-Client-IP`, `Forwarded`, and other names that end like these. A value that isn't an address counts as someone else. `X-Forwarded-Host` and the `host=` of `Forwarded`, if sent, must be a local name or the same as `Host`, and `Forwarded` must be well-formed from end to end.

A tunnel such as ngrok or cloudflared connects from `127.0.0.1` for visitors anywhere, and these headers tell. A header never makes a visitor local, and `trusted_proxies` plays no part in this.

**What Lyn can't detect:** something that passes on no address looks just like your own browser, and opens these tools to its visitors. Don't put one of these in front of a development server that others can reach:

- raw TCP forwards: `ssh -R`, `ngrok tcp`, or a router's port forward that ends at such a relay on this computer;
- a proxy that isn't set to pass the address on, such as nginx with only `proxy_pass`.

**A proxy of your own on this computer** has to send the visitor's address and keep the `Host`. In nginx:

```nginx
proxy_set_header Host $host;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
```

Apache sends the address by itself, and needs `ProxyPreserveHost On`. Add a name other than `localhost` to `studio_hosts` (Studio and hot reload) and `LYN_ADMIN_HOSTS` (Admin Console).

**In Spring Boot or a servlet container**, leave `server.forward-headers-strategy` and Tomcat's `RemoteIpValve` off in development: they replace the connection's address with one from a header, and remove the header, before Lyn sees the request.

A tunnel that says who it connects for shows the app, but not Studio. On your own computer, open the port `lynj serve` shows, not a proxy's. To use Studio on a remote machine, bring its port to yours (`ssh -L 8080:127.0.0.1:8080 you@machine`) and open `http://localhost:8080/_lyn/studio`.

### Environment, SQL and the profiler

- **Environment** lists the variables read from `.env`. The value of a sensitive name (containing `SECRET`, `TOKEN`, `PASS`, `PWD`, `KEY`, `AUTH`, `DSN`, `SALT`, `SESSION`, ...) arrives with its middle hidden (`sk_l••••••••3f9a`; values under 8 characters are hidden whole), and credentials inside any URL value are hidden too (`postgres://••••••••@db`). **Copy** copies a value and **Unmask** shows it in full; both fetch it then from `POST /_lyn/studio/api/env/reveal`, which gives only values of `.env` files. A value that comes from the process environment is never sent to the page.
- **SQL Runner** runs one read-only statement (`SELECT`, `WITH`, `VALUES`, `EXPLAIN` and read-only `PRAGMA`s) and shows at most 200 rows. A statement that could change something isn't run, unless you tick **Allow write queries**.
- **Several connections** (`LynDb.connect(path, "reports", false)`, `LynDb.connectJdbc(connection, "reports")`): choose one above the tables, the SQL and the migrations. One that isn't the default shows no row counts, because it may be a very large database. A name that isn't connected is an error; the default never stands in for it.
- **Profiler** keeps the last 80 requests in memory, newest first, each with up to 50 queries. A bound value that goes to a sensitive column (`password`, `token`, ...) or is compared with one is hidden, and so is text whose column the statement doesn't name (`INSERT INTO users VALUES (?, ?)`); so are such fields in bodies and answers. A statement of more than 100,000 characters is cut.
- **Error messages** in Studio and the Admin Console, and what the profiler keeps of a request, don't show the password of an address (`redis://••••••••@cache:6379`, also without the `redis://`), a `password=...` or the value of a secret in `.env`.

### Activity: live events, scheduled tasks and mail

- **Live Hub** lists the channels named in `allow(...)` and those that had an event, with the latest 50 events (each payload up to 8 KB). The form sends one as `liveNotify` does, so open pages react. With the hub in memory you see this server process only, and the page says so; with [`LiveHub.global().shareThrough(LynCache.store())`](microservices.md) you see every process.
- **Schedules** lists the tasks of `LynSchedule` with their next and last run. An expression or a time that can't be read is shown as an error: that task never runs, and the others do. The dev server doesn't start tasks when they are due; `lynj schedule:work` does. **Run now** runs one, once, in a process of its own that loads the app: a task that crashes, calls `System.exit` or takes long doesn't take the server with it, and nobody is signed in there. Studio waits up to 30 seconds and then says that it is still running. What the task prints goes to the server's log. The task must be registered in `app/AppSetup.java`.
- **Sent Mail** shows each message given to the mail driver, what became of it, its text and headers, and its HTML in a frame that runs no scripts and loads nothing.

**Mails and last runs are kept in files**, so that you also see what `lynj queue:work`, `lynj schedule:work` and `lynj schedule:run` did. They are in the cache folder's `studio/` (`.lyn-cache/studio/`), which only you can open: the last 50 mails (at most 8 MB; of each, up to 256 KB of text and of HTML) for 24 hours. A mail can hold a link that signs somebody in: **Clear** deletes them. Nothing is kept in production, in a test run (JUnit, TestNG, Spock, Kotest), with `"studio": false`, on another computer than the one where Studio was opened, or when Studio hasn't been used for a day. On Windows the folder has the rights of the project's folder.

Lyn Java has no durable workflows and no traces, so Studio has no pages for them.

### Components from GitHub

- **UI & Generator** lists the components of [lynjsx/java-components](https://github.com/lynjsx/java-components) or of any other public repository: from its `registry.json`, else from its files (`components/<Category>/<Name>/component/<Name>.lynj`, with `demo/`, `docs/` and `faq/` beside it).
- **Install** writes the version you looked at, not what the branch has become since, and records its commit and SHA-256 in `lyn-ui.lock.json`. A file that no longer matches that record is refused.
- **A demo is somebody else's code, and showing it runs it.** So it runs in a Java process of its own, in the operating system's sandbox:

  | | macOS | Linux | Windows and others |
  | --- | --- | --- | --- |
  | How | `/usr/bin/sandbox-exec`, always there | bubblewrap: `apt-get install bubblewrap` or `dnf install bubblewrap` (`/usr/bin/bwrap`) | the demo isn't run, and Studio says so (WSL is Linux) |
  | Files it can read | Java's, Lyn's, the demo's and the system's own | the same: `/usr`, the libraries, Java, Lyn and the demo | |
  | Files it can write | none | none | |
  | Connections, also to this computer | none | none | |
  | Other programs | none | those in `/usr/bin`, inside the same sandbox | |

  Where Linux doesn't let bubblewrap start (Ubuntu 24.04 restricts it by default, and so do many containers), the demo isn't run either, and Studio shows what bubblewrap said.

  Before any of it runs, Lyn also checks everything the compiled classes name against a list of what computes: files, connections, processes, threads, reflection, `System.getenv`, `LynEnv`, `LynDb` and the request aren't on it, and Studio names the first one it finds. The process gets none of your environment variables and nothing of `.env`; it has 10 seconds for the demo's code (60 with Java's start and the compiler), 512 MB for its objects and 4 MB of output, read from a pipe. Studio shows the page in a sandboxed frame that can't reach Studio or your cookies.

  A sandbox can have holes nobody knows of yet. Look at the source (the preview shows it) of a repository you don't know, above all before you **install** a component: then it is code of your app, with no sandbox.

### Components: the component graph

- Every component of the project as a box: pages (with their route), layouts (`layout.lynj`) and components, in columns from the pages to what they render.
- **Renders**: an arrow from a component to each component it uses, labelled with the props it passes (`title, count, children`). Tags inside `{...}` count too (`{map(items, i -> (<Card title={i} />))}`). A layout's dashed arrow points to the pages it wraps.
- **Contexts**: shared browser state (`int cart = context("cart", 0);`) and request values on the server (`LynContext.get("plan", "free")`) as round boxes. An orange arrow goes from each component that writes a context (a handler assigns to its variable: `cart = cart + 1`, `cart++`; or `LynContext.set`/`define`, also in `app/AppSetup.java` and other helper classes, which appear by their file name), a dotted one to each component that only reads it.
- Click a box for its details: the props with their types and defaults (`String tone = "info"`), what it renders and with which props, who renders it, the layouts around it, and its contexts. Clicking a context lists who writes and who reads it.
- The list on the left filters by name, route or file; scroll to zoom and drag to move. Components that nothing renders, and files that couldn't be read, are listed when nothing is selected.
- It is built from the compiler's own analysis of each `.lynj` file, without compiling, so it still draws while the project doesn't build: a file that doesn't parse is listed with the compiler's message, and a tag no file defines shows as unresolved.
- `GET /_lyn/studio/api/graph` answers the same data as JSON: `{components: [{id, name, file, line, kind, route, layouts, props: [{name, type, required, default}], renders: [{component, tag, props, line}], contexts: [{id, key, kind, access, variable}]}], contexts: [{id, key, kind, default, readers, writers}], problems: [{file, line, message}]}`. In Lyn Java a component's id is its name (components are found by name), and a prop is required when it has no default. Every Lyn port answers it in this shape and draws it with the same view.

The topbar's **Admin** link opens `/_lyn/admin` (the Application Admin Console).

Studio's page and its JSON API (`/_lyn/studio/api/*`) are the same in every Lyn port; lyn-php's [docs/studio-api.md](https://github.com/lynjsx/lyn-php/blob/main/docs/studio-api.md) describes every action.

## Application Admin Console (`/_lyn/admin`)

While Lyn Studio (`/_lyn/studio`) is a development tool for this computer, **Lyn Admin (`/_lyn/admin`)** is a built-in application admin portal designed for **both development and production** (fail-closed in production: calling `app.admin()` without `ability`, `guard`, `authenticate`, or `LYN_ADMIN_PASSWORD` / `LYN_ADMIN_PASSWORD_HASH` throws `IllegalStateException`).

- **Discovery & 9 Typed Renderers**: Auto-discovers admin endpoints/RPCs by convention or explicit `@Admin` / `AdminRegistry.register(...)` declarations and renders `Admin.TABLE`, `Admin.STATS`, `Admin.CHART`, `Admin.LOG`, `Admin.DETAIL`, `Admin.FORM`, `Admin.ACTION`, `Admin.IMPORT`, and `Admin.CUSTOM` panels.
- **CSV Import & Export**: Paired table CSV exports with drag-and-drop CSV uploads, Paste CSV RFC-4180 previews, and downloadable CSV templates.
- **Auth & Localhost Dev Picker**: Built-in rate-limited login (`/_lyn/admin/login`), HMAC-SHA256 `HttpOnly` session cookies, and a development-only localhost quick admin sign-in picker for admin-role accounts.
- **Access Control & Built-in Docs**: Manage Granular RBAC Roles, User Groups, and discovered `.lynj` Permission Objects in the **Access Control** tab (`/_lyn/admin#rbac`), with the **Docs** tab's 9 guides in Java next to every tab.

See [Admin Console (/_lyn/admin) & Granular RBAC](admin.md) for the full configuration and RBAC guide.

## Built-in LSP 3.17 Server (`lynj lsp`)

Point VS Code, Neovim, Helix, IntelliJ LSP4IJ, or Emacs `eglot` at `./bin/lynj lsp` for:
- Real-time `.lynj` JSX & Java compiler diagnostics (`textDocument/publishDiagnostics`)
- Document outline symbols for Components, `@Route` endpoints, and server functions (`textDocument/documentSymbol`)
- Autocompletion for `state`, `call`, `live`, `context`, `navigate`, `zIndexNext`, `Page.*`, `validate`, `@Route`, `@Auth`, `@Admin`, `isAllowed`, `is_allowed`, `@RateLimit`
- Markdown hover documentation (`textDocument/hover`)

## Errors Point at `.lynj` Lines

`.lynj` files are compiled to Java classes named like `dev.lyn.compiled.F_1_1_6ca81547`. Lyn records which `.lynj` line every generated line comes from, so you never have to read the generated code:

- **Runtime exceptions.** Stack frames of compiled `.lynj` code name the file (relative to the project root) and line, lambdas included. This applies to the stderr log line, the dev error page, and exceptions that reach Spring through `ViewHelper.render`:
  ```
  [lyn] error ref=d08d0a5584fe POST /_lyn/rpc at ui/api/fns.lynj:5 in boom()
  java.lang.ArithmeticException: / by zero
      at dev.lyn.compiled.F_1_1_966808a1.boom(ui/api/fns.lynj:5)
      at dev.lyn.runtime.ServerRegistry.invoke(ServerRegistry.java:86)
  ```
  In development the error page and the JSON error also show `at ui/api/fns.lynj:5 in boom()`, to [the developer only](#who-sees-what-an-error-tells). In production the location only goes to the log next to the `ref`, never to the client.
- **Java type errors.** javac reports problems in generated files. Lyn reports each one at its `.lynj` file and line instead (`ui/api/fns.lynj:5:1: incompatible types: int cannot be converted to java.lang.String`). `lynj check` lists every error, also with `--format json` and `--format github`.
- **How exact it is.**
  - Function bodies map line for line, as do statements in a component that are copied as written, multi-line ones included.
  - Generated statements (`state(...)`, `live(...)`, `context(...)`) map to the line they were declared on.
  - An expression inside a component's JSX (`<td>{x.name()}</td>`) maps to its own line, also in markup of many lines. Lyn's own checks of the JSX (an `onclick={...}` or `srcdoc={...}` expression, an expression inside `<script>`) also have the column, and code in event handlers the browser can't run has its own line.
  - Columns of javac errors are reported as `1`.
- Call `LynSourceMap.apply(throwable)` yourself to rewrite an exception you catch and log elsewhere.
- **Variable names.** Generated classes are compiled with `javac -g`, so local variables keep their `.lynj` names. On JDK 14+, a `NullPointerException` says `because "label" is null` instead of `"<local3>"`, and a debugger shows real names in its variables view. (A debugger steps through the generated `F_*.java` source, not the `.lynj` file; run `lynj cache` to write those sources to `.lyn-cache/`.)

### Who sees what an error tells

An unexpected error's message can name tables, files and hosts. In development it goes to the terminal, and to a browser [at this computer](#who-counts-as-this-computer): the error page, the JSON of a server function or an endpoint, a compile error, and the overlay of hot reload. Anybody else (a colleague in your network, a visitor of a tunnel) gets what production gives: status 500 and a plain page that says where the details are, or JSON with `"Internal server error"`. A guard that opens Studio to others changes nothing here, and `trusted_proxies` neither.

Passwords in addresses (`postgres://app:...@db`), `password=...` and the values of `.env`'s secrets are hidden in what a browser gets, on your computer too. The terminal has the message as it is.

Errors that the app raises for its visitors stay as they are, for everybody: `HttpError`, `ValidationError` and what middleware answers.

### Build Directories

Each build writes its generated sources and classes to a temp directory named `lynj-build-*` under `java.io.tmpdir`. A directory lives only as long as its build:

- A rebuild (dev hot reload) deletes the directory of the build it replaces. A build that fails deletes its own at once.
- When the JVM exits, the directories still in use are deleted. `LynProject.close()` deletes a project's directory earlier, e.g. in a test that creates many projects.
- A process killed outright (`kill -9`, a crash, an IDE's hard stop) can't clean up. Each directory holds an OS file lock while its process runs, so the next lyn-java process to build deletes the `lynj-build-*` directories whose lock is free and that are over a minute old. A running process's directory is never touched.
- Directories left by lyn-java versions before this change have no lock file, so the sweep leaves them alone. Delete them by hand once no older lyn-java process is running: `rm -rf "${TMPDIR:-/tmp}"/lynj-build-*`.

## Testing with `LynAppTester`

Test full-stack pages, RPCs, validation errors, auth guards, `live()` ETag/SSE responses, and multipart file uploads in-process in milliseconds (works with JUnit 4, JUnit 5, TestNG, or plain Java `main`):

```java
import dev.lyn.testing.LynAppTester;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.*;

LynAppTester app = LynAppTester.fromDir(Paths.get("examples/taskboard"));

// 1. SSR HTML check
app.get("/")
   .assertOk()
   .assertSee("TaskBoard")
   .assertSee("data-pe-comp=\"TaskBoard\"");

// 2. Server RPC + Validation (422)
app.rpc("createTask", "X", "high")
   .assertStatus(422)
   .assertJsonPath("ok", false);

app.rpc("createTask", "Ship Java 8 support", "high")
   .assertOk()
   .assertJsonPath("ok", true)
   .assertJsonPath("result.title", "Ship Java 8 support");

// 3. Authenticated request
app.actingAs(Collections.singletonMap("role", "admin"))
   .get("/_lyn/health")
   .assertOk()
   .assertJsonPath("framework", "lyn-java");

// 4. Multipart upload
app.postMultipart("/api/upload", null, "file", "spec.txt", "text/plain",
        "hello world".getBytes(StandardCharsets.UTF_8))
   .assertOk()
   .assertJsonPath("ok", true)
   .assertJsonPath("filename", "spec.txt")
   .assertJsonPath("size", 11);
```
