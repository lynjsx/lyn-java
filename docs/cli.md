# CLI Reference (`lynj`)

Lyn Java ships with a zero-dependency command-line interface via `bin/lynj` (or `java -cp lyn-java-0.9.0.jar dev.lyn.cli.LynCli`). [Install it](getting-started.md#installation) with a link on your `PATH`.

Commands that work on an app take its folder as `[dir]`. Without it they use the folder you are in, or the nearest above it with a `lyn.json`; where there is none, they say so and make nothing. An option that a command doesn't know is refused, and `lynj <command> --help` shows those it has.

## Commands

| Command | Description |
|---|---|
| `lynj new <name>` | Write a new project in the [standard layout](project-structure.md): `lyn.json`, `.env` with a random `APP_KEY`, `app/AppSetup.java`, `ui/pages/`, `ui/components/`, `public/`, `database/migrations/`. The default app has a sign-up, a sign-in and a dashboard; `--saas` adds projects and settings, `--minimal` has pages only and `--api` endpoints only. The folder must be new or empty (`.git` may be in it). `--ext=ljava` starts it with [the other extension](project-structure.md#file-extensions) |
| `lynj serve [dir]` | (also `lynj dev`) Start standalone JDK `HttpServer` + HMR + Lyn Studio (`/_lyn/studio`) |
| `lynj check [dir]` | Compile and validate all `.lynj` and `.ljava` files: Java errors, `<Component>` tags no file defines, Java in event handlers the browser cannot run, and keys of `lyn.json` with a wrong value (`text`, `json`, or `github` format) |
| `lynj build [dir]` | Compile everything as `check` does, write the Java to the `cache` folder, and say how to start the app in [production](getting-started.md#deploying) |
| `lynj list [dir]` | List discovered pages, HTTP endpoints, RPCs (functions browser code calls) and mesh-only functions |
| `lynj compile <file.lynj>` | Inspect emitted Java SSR class (add `--js` for browser JS bundle) |
| `lynj cache [dir]` | Pre-emit compiled Java sources into the `cache` folder (`.lyn-cache`) |
| `lynj clear [dir]` | Delete the cache folder. When it isn't named `.lyn-cache`, only Lyn's own files in it go; a folder that holds something of the app is refused |
| `lynj queue:work [dir]` | Load the app (its `app/AppSetup`) and run its `LynQueue` jobs (`--dir`, `--once`) |
| `lynj queue:failed [dir]` | List the jobs that failed: id, name, attempts, error |
| `lynj schedule:list [dir]` | List the app's scheduled tasks and when each runs next |
| `lynj schedule:run [dir]` | Load the app and run its due `LynSchedule` tasks once |
| `lynj schedule:work [dir]` | Load the app and run its due tasks every minute |
| `lynj make:page <path>` | Write a starter file; also `make:component`, `make:endpoint`, `make:job`, `make:middleware`, `make:migration` (`--dir app`) |
| `lynj migrate [dir]` | Run the `LynDb.Migration` classes of `database/migrations/` that haven't run; also `migrate:rollback [--step=N]` and `migrate:status` (`--connection=name`). A database that can't be read ends them with an error and exit code 1 |
| `lynj split:plan [dir]` | Show which `@Service` functions `--split` moves to which process (`--json`) |
| `lynj ui:list` | List the pre-built UI components ([UI Components](ui-components.md)) |
| `lynj ui:add <Component>` | Copy a component into `ui/components/` (`--all` for every one, `--force` to overwrite) |
| `lynj ui:add <owner/repo>:<path>` | Install a component from a GitHub repository, pinned to its commit in `lyn-ui.lock.json` (`--branch`, `--force`) |
| `lynj make:crud <Model>` | (also `lynj ui:crud`) Write a page that lists, edits and deletes a table's rows, and the migration of a table that isn't there yet (`--fields=title:string,price:float`, `--virtual`, `--force`). For people who are signed in; `--public` opens it to everybody. It prints who may open the page and how |
| `lynj ui:export <file.lynj>` | Package a component as a shareable `.lyn-ui.json` bundle (`--out`, `--version`, `--author`, `--tags`) |
| `lynj ui:install <bundle>` | Install a `.lyn-ui.json` bundle into `ui/components/` |
| `lynj lsp` | Launch built-in stdio LSP 3.17 language server |
| `lynj version` | Print `lyn-java` and host JDK version |

## `lynj serve` Flags

```bash
lynj serve examples/taskboard \
  --host 0.0.0.0 \
  --port 8080 \
  --prod \
  --split=billing=http://127.0.0.1:9001,search=http://127.0.0.1:9002
```

- `--host`: Bind interface (default lyn.json's `"host"`, else `127.0.0.1`). With `0.0.0.0` others can open the app; Studio, hot reload and the quick admin sign-in stay [on this computer](studio-lsp-testing.md#who-counts-as-this-computer).
- `--port`: TCP port (default lyn.json's `"port"`, else `8080`; versions without the [standard layout](project-structure.md) had `8084`).
- `--prod`: Production mode: disables hot reload, `<meta name="lyn-hmr">`, `hmr.js`, `/_lyn/hmr` (returns `404`), and Studio; runtime assets are strictly tree-shaken (0 bytes JS on static MPA pages), and the process counts as production everywhere (sessions need `APP_KEY` or `LYN_APP_SECRET`; a warning is printed at start-up when both are missing).
- `--service`: Service-mesh node: every `/_lyn/rpc` call must carry a valid, unreplayed `X-Lyn-Service-Sig-V3`. Needs `LYN_SERVICE_SECRET` (the command exits otherwise). See [Microservices](microservices.md).
- `--split`: Start a process for every `@Service` of the app; `--split=billing` starts only that one, `--split=billing=http://host:9001` uses one that runs elsewhere. `--split-port=9001` numbers their ports from there (free ones otherwise). See [Microservices](microservices.md).

## Generators

```bash
lynj make:page 'users/[id]'     # ui/pages/users/[id].lynj: UsersId(String id)
lynj make:component UserCard    # ui/components/UserCard.lynj
lynj make:endpoint reports      # ui/api/reports.lynj: GET and POST /api/reports
lynj make:job SendReport        # app/SendReportJob.java: add SendReportJob.register() to AppSetup
lynj make:middleware Audit      # app/Audit.java: @Middleware(Audit.class)
lynj make:migration create_notes  # database/migrations/M2026_12_24_153000_create_notes.java
```

Every file compiles as written, and is named with lyn.json's [`extension`](project-structure.md#file-extensions). An existing file is never overwritten. The folders are the ones lyn.json's `pages`, `components` and `migrations` name. A migration's time is UTC, and always later than the newest one's: they run in the order they were made. `lynj make:crud` writes a whole page for a table: see [UI Components](ui-components.md#generating-a-crud-page).

## Hot Module Replacement (HMR)

When running `lynj serve` in development mode (without `--prod` and when `LYN_ENV`/`APP_ENV` is not `production`), Lyn Java enables zero-config **Hot Module Replacement** on `/_lyn/hmr`:

- **State-preserving `.lynj` & helper `.java` hot-swap**: Saving a `.lynj` or `.ljava` file, a helper `.java` file under `app/` or `ui/`, or `lyn.json` recompiles in-process and swaps the page body in place while preserving interactive island `state()`, shared `context()`, and scroll position.
- **CSS hot-swap**: Saving any `.css` file under `public/` updates matching `<link rel="stylesheet">` tags in place without reloading the page or resetting island state.
- **Compile error overlay**: Syntax or `javac` type errors return HTTP `500` with `<title>Lyn error</title>` and the `.lynj` `file:line` diagnostic in `<pre>`, shown as an in-page overlay by `hmr.js`. Only a browser [on the developer's computer](studio-lsp-testing.md#who-sees-what-an-error-tells) gets the diagnostic; the terminal always has it. Because `/_lyn/hmr` computes a stat-based fingerprint without compiling, saving the fix immediately recompiles, dismisses the overlay, and restores state.
- **SSE push + JSON poll fallback**: Standalone `DevServer` streams `text/event-stream` pushes on `GET /_lyn/hmr` (`Accept: text/event-stream`, ~150 ms change detection); when embedded in Spring Boot / Servlet adapters, `/_lyn/hmr` serves a JSON snapshot (`{"code":...,"css":...,"version":...}` with `Cache-Control: no-store`) and `hmr.js` automatically falls back to polling.
- **Loopback-only & disabled in production**: `/_lyn/hmr` only answers visitors [at this computer](studio-lsp-testing.md#who-counts-as-this-computer), with a local `Host` header and no cross-site headers. With `--prod`, `dev: false`, or `LYN_ENV=production`, `<meta name="lyn-hmr">` and `hmr.js` are omitted and `/_lyn/hmr` returns `404`.

## CI / GitHub Actions Diagnostics

```bash
# Machine-readable JSON output
lynj check . --format json

# GitHub Actions inline PR annotations (`::error file=...,line=...,col=...::msg`)
lynj check . --format github
```

## Inspecting Compiled Output

```bash
# View the generated Java 8+ SSR class
lynj compile ui/pages/index.lynj

# View the tree-shaken ES2020 island bundle (and verify with node --check)
lynj compile ui/pages/index.lynj --js
```

## Choosing a Specific JDK

`bin/lynj` respects `JAVA_HOME` so you can switch between Java 8, 11, 17, 21, and 27+:

```bash
JAVA_HOME=/path/to/jdk8  lynj check examples/taskboard
JAVA_HOME=/path/to/jdk17 lynj serve examples/taskboard
JAVA_HOME=/path/to/jdk27 lynj version
```
