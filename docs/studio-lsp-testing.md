# Hot Module Replacement (HMR), Lyn Studio, LSP 3.17 & Testing (`LynAppTester`)

Lyn Java ships with the same built-in developer experience shared across the LynJSX ecosystem: **state-preserving Hot Module Replacement (HMR)**, **Lyn Studio**, a zero-dependency **LSP 3.17 language server**, and **`LynAppTester`**.

## Hot Module Replacement (HMR, `/_lyn/hmr`)

Enabled automatically in development (`"dev": true` in `lyn.json` and not in production), Lyn Java's HMR shares the exact `hmr.js` protocol used across `phpeir` and `lyn-go`:

- **Document markers & runtime loading**: Dev pages emit `<meta name="lyn-hmr" content="/_lyn/hmr">` in `<head>`, tag every external runtime `<script>` with `data-lyn-runtime`, and tag the inline helper + component registration `<script>` with `data-lyn-components`. In dev mode, all runtime modules (`blocks`, `components`, `context`, `server`, `live`, `call`, `nav`, `hmr`) are loaded upfront so adding `state()`, `live()`, `call()`, or `context()` to a page hot-swaps without a full reload.
- **State-preserving hot-swap**: When `.lynj` files, helper `.java` files under `src/` or `ui/`, or `lyn.json` change, `LynProject` recompiles in-process, atomically swaps the `URLClassLoader`, and `hmr.js` replaces the page body in place while preserving each island's `state()` (matched by component & position), shared `context()`, scroll position, and dispatching a `lyn:hot` event.
- **CSS-only hot-swap**: Editing any `.css` file under `public/` updates only the `css` fingerprint; `hmr.js` cache-busts local `<link rel="stylesheet">` tags with `?lyn-hmr=<timestamp>` without touching the DOM or resetting state.
- **Compile error overlay & instant recovery**: `LynProject.hmrFingerprint()` computes `code` and `css` SHA-1 digests purely from file metadata/content (never compiling), and `LynApp` serves `/_lyn/hmr` *before* triggering `reloadIfChanged()`. If a `.lynj` file has a JSX syntax or `javac` type error, `/_lyn/hmr` still returns `200 OK` with the updated `code` hash, while `GET /` returns HTTP `500` (`<title>Lyn error</title>` + `<pre>`) without poisoning dirty tracking. `hmr.js` displays a top error overlay and automatically clears it and swaps the fixed page the moment you save.
- **SSE push + JSON poll fallback**: `DevServer` upgrades `GET /_lyn/hmr` requests with `Accept: text/event-stream` to a live SSE push stream (`data: {"code":...,"css":...,"version":...}\n\n` on a dedicated daemon pool so open tabs never starve HTTP workers). Plain requests (and Spring Boot / Servlet deployments via `ServletAdapter`) receive a `Cache-Control: no-store` JSON snapshot and `hmr.js` automatically falls back to polling.
- **Security & `--prod` disablement**: `/_lyn/hmr` enforces the same local-developer checks as Studio (dev mode + non-production env, loopback peer `127.0.0.1`/`::1`, local `Host` header, no `Forwarded`/`X-Forwarded-*`/`X-Real-IP` proxy headers, no cross-site `Sec-Fetch-Site` or off-origin `Origin`). In production (`--prod`, `dev: false`, or `LYN_ENV`/`APP_ENV=production`), `<meta name="lyn-hmr">` and `hmr.js` are never emitted, production pages remain 100% tree-shaken (0 bytes JS on static MPA pages), and `/_lyn/hmr` returns `404`.

## Lyn Studio (`/_lyn/studio`)

Enabled automatically in development (`"studio": true` in `lyn.json`), Lyn Studio gives you 6 live inspection tabs.

Studio is a development tool and exposes your routes, environment and RPC playground, so it is locked down:
- it is served only in dev mode. `LYN_ENV=production` and `lynj serve --prod` turn it off, whatever `lyn.json` says;
- only a local developer can open it: the connection must come from loopback (`127.0.0.1`, `::1`), the `Host` header must be `localhost`, `*.localhost`, `127.x.x.x` or `[::1]` (this blocks DNS-rebinding pages), and the request must not carry proxy headers (`Forwarded`, `X-Forwarded-For`, `X-Forwarded-Host`, `X-Real-IP`), because a reverse proxy on the same machine makes every visitor look local. Add other dev host names to `"studio_hosts"`, or set `"studio_remote": true` for a dev container you reach over the network (that lifts all three checks);
- its actions (`POST`) require the `X-Lyn-Studio: 1` header the Studio UI sends, and cross-site requests are refused (in tests, use `LynAppTester.studioPost(...)`).

The tabs:

1. **Overview**: Host Java version, `.lynj` counts, static vs interactive component breakdown, live cursor, and **redacted environment variables** (names containing `SECRET`, `TOKEN`, `PASS`, `PWD`, `KEY`, `AUTH`, `DSN`, `SALT`, `SESSION`, … are masked, and so are credentials inside any URL value, such as `postgres://user:••••@db`).
2. **Routes & RPC**: Inspect every file-based & `@Route` page, JSON endpoint, and test server functions live inside the **RPC Playground**.
3. **Live Hub**: Monitor channels/events and broadcast test notifications directly to open browser tabs.
4. **Jobs & Queue**: Inspect `LynQueue` counts (`queued`, `running`, `completed`, `failed`), live percentages, and recent job messages.
5. **Profiler**: View recent HTTP/RPC request durations (ms) and clear logs.
6. **Diagnostics**: View exact emitted JS byte size, tree-shaken runtime modules, and `__pe.jv` helpers per `.lynj` file.

The Studio topbar also includes an **Admin** link that jumps straight to `/_lyn/admin` (the Application Admin Console).

## Application Admin Console (`/_lyn/admin`)

While Lyn Studio (`/_lyn/studio`) is a loopback-only development diagnostics tool, **Lyn Admin (`/_lyn/admin`)** is a built-in application admin portal designed for **both development and production** (fail-closed in production: calling `app.admin()` without `ability`, `guard`, `authenticate`, or `LYN_ADMIN_PASSWORD` / `LYN_ADMIN_PASSWORD_HASH` throws `IllegalStateException`).

- **Discovery & 9 Typed Renderers**: Auto-discovers admin endpoints/RPCs by convention or explicit `@Admin` / `AdminRegistry.register(...)` declarations and renders `Admin.TABLE`, `Admin.STATS`, `Admin.CHART`, `Admin.LOG`, `Admin.DETAIL`, `Admin.FORM`, `Admin.ACTION`, `Admin.IMPORT`, and `Admin.CUSTOM` panels.
- **CSV Import & Export**: Paired table CSV exports with drag-and-drop CSV uploads, Paste CSV RFC-4180 previews, and downloadable CSV templates.
- **Auth & Localhost Dev Picker**: Built-in rate-limited login (`/_lyn/admin/login`), HMAC-SHA256 `HttpOnly` session cookies, and a development-only localhost quick admin sign-in picker for admin-role accounts.
- **Access Control & Built-in Docs**: Manage Granular RBAC Roles, User Groups, and discovered `.lynj` Permission Objects in the **Access Control** tab (`/_lyn/admin#rbac`), complete with SVG-only icons, a fixed bottom 9-guide `Documentation` dock on every tab, and contextual `Tab Docs` panels.

See [Admin Console (/_lyn/admin) & Granular RBAC](admin.md) for the full configuration and RBAC guide.

## Built-in LSP 3.17 Server (`lynj lsp`)

Point VS Code, Neovim, Helix, IntelliJ LSP4IJ, or Emacs `eglot` at `./bin/lynj lsp` for:
- Real-time `.lynj` JSX & Java compiler diagnostics (`textDocument/publishDiagnostics`)
- Document outline symbols for Components, `@Route` endpoints, and server functions (`textDocument/documentSymbol`)
- Autocompletion for `state`, `call`, `live`, `context`, `navigate`, `zIndexNext`, `Page.*`, `validate`, `@Route`, `@Auth`, `@Admin`, `isAllowed`, `is_allowed`, `@RateLimit`
- Markdown hover documentation (`textDocument/hover`)

## Debug in VS Code

`lynj new` writes `.vscode/launch.json`, `tasks.json` and `settings.json`. Open the project folder, press F5 and pick:

| Option | What it does | Port |
|---|---|---|
| **Lyn: browser only** | Starts `lynj serve --reuse` (or uses the one that already runs), then opens Chrome. Breakpoints in event handlers of `.lynj` files stop there | 8084 |

Set the breakpoint on a statement inside a handler, such as `count = count + 1;` in `onClick={() -> { ... }}`. `lynj` must be
on your `PATH`; otherwise write its full path in `tasks.json`.

- There is no option for server code: VS Code's Java debugger takes breakpoints in `.java` files only, not in `.lynj` files.
- A component's body, the expressions in its markup and `call(...)` callbacks have no breakpoints in the browser. Only event
  handlers do.
- If Chrome's DevTools are open too, both VS Code and DevTools stop. Close one of them.
- Only the dev server sends source maps, and only to a browser on the same computer (as with hot reload). They name the
  `.lynj` file on disk and contain the code of the event handlers, which the browser has anyway. `--prod` pages have none.

For a project that has no `.vscode` folder, write the files yourself. `.vscode/launch.json`:

```json
{
  "version": "0.2.0",
  "configurations": [
    {
      "name": "Lyn: browser only",
      "type": "chrome",
      "request": "launch",
      "url": "http://127.0.0.1:8084",
      "webRoot": "${workspaceFolder}",
      "preLaunchTask": "lynj serve",
      "skipFiles": ["**/_lyn/**"]
    }
  ]
}
```

`.vscode/tasks.json`:

```json
{
  "version": "2.0.0",
  "tasks": [
    {
      "label": "lynj serve",
      "type": "shell",
      "command": "lynj serve --reuse",
      "options": { "cwd": "${workspaceFolder}" },
      "isBackground": true,
      "problemMatcher": {
        "owner": "lyn",
        "pattern": { "regexp": "^(__lyn_none__)(\\d+)(.*)$", "file": 1, "line": 2, "message": 3 },
        "background": {
          "activeOnStart": true,
          "beginsPattern": "^__lyn_none__$",
          "endsPattern": "^Lyn Java (\\S+ serving|dev server already running at) "
        }
      }
    }
  ]
}
```

`.vscode/settings.json`:

```json
{
  "debug.allowBreakpointsEverywhere": true
}
```

## Errors Point at `.lynj` Lines

`.lynj` files are compiled to Java classes named like `dev.lyn.compiled.F_1_1_6ca81547`. Lyn records which `.lynj` line every generated line comes from, so you never have to read the generated code:

- **Runtime exceptions.** Stack frames of compiled `.lynj` code name the file (relative to the project root) and line, lambdas included. This applies to the stderr log line, the dev error page, and exceptions that reach Spring through `ViewHelper.render`:
  ```
  [lyn] error ref=d08d0a5584fe POST /_lyn/rpc at ui/api/fns.lynj:5 in boom()
  java.lang.ArithmeticException: / by zero
      at dev.lyn.compiled.F_1_1_966808a1.boom(ui/api/fns.lynj:5)
      at dev.lyn.runtime.ServerRegistry.invoke(ServerRegistry.java:86)
  ```
  In dev mode the error page and JSON error also show `at ui/api/fns.lynj:5 in boom()`. In production the location only goes to the log next to the `ref`, never to the client.
- **Java type errors.** javac reports problems in generated files. Lyn reports each one at its `.lynj` file and line instead (`ui/api/fns.lynj:5:1: incompatible types: int cannot be converted to java.lang.String`). `lynj check` lists every error, also with `--format json` and `--format github`.
- **How exact it is.**
  - Function bodies map line for line, as do statements in a component that are copied as written, multi-line ones included.
  - Generated statements (`state(...)`, `live(...)`, `context(...)`) map to the line they were declared on.
  - A Java error inside a component's JSX (`return (<div>{x.name()}</div>)`) maps to the `return` statement's first line, because all of the JSX becomes one generated expression. Lyn's own checks of the JSX (an `onclick={...}` or `srcdoc={...}` expression, an expression inside `<script>`) are reported at their own line and column, and code in event handlers the browser can't run at its own line.
  - Columns of javac errors are reported as `1`.
- Call `LynSourceMap.apply(throwable)` yourself to rewrite an exception you catch and log elsewhere.
- **Variable names.** Generated classes are compiled with `javac -g`, so local variables keep their `.lynj` names. On JDK 14+, a `NullPointerException` says `because "label" is null` instead of `"<local3>"`, and a debugger shows real names in its variables view. (A debugger steps through the generated `F_*.java` source, not the `.lynj` file; run `lynj cache` to write those sources to `.lyn-cache/`.)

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
