# Getting Started

Lyn Java compiles `.lynj` files directly inside the JVM using the built-in `javax.tools.ToolProvider.getSystemJavaCompiler()` — no annotation processors, no Maven plugins, and no Node.js runtime required.

## Requirements

- **Any JDK 8 through latest** (OpenJDK / Oracle / Temurin / Corretto / GraalVM **8, 11, 17, 21, 25, 27+**).
  - *Note*: A full **JDK** (not JRE-only) is required at compile time so `ToolProvider.getSystemJavaCompiler()` is available.
- **Zero Maven/Gradle runtime dependencies**.
- Optional: `sqlite3` CLI on `PATH` for zero-driver SQLite3, or any standard JDBC driver JAR (PostgreSQL, MySQL, MariaDB, H2, Oracle, SQL Server) via `LynDb.connectJdbc(...)`.

## Installation

Lyn Java is released on GitHub, not on Maven Central. Get the [latest release](https://github.com/lynjsx/lyn-java/releases) first:

```bash
git clone --branch v0.7.4 https://github.com/lynjsx/lyn-java.git
cd lyn-java
```

### Option 1: Maven Dependency

Put it in your local Maven repository:

```bash
mvn install -DskipTests
# Also produces target/lyn-java-0.7.4.jar (Java 8 bytecode, includes runtime/dist/*)
```

Then add it to your app's `pom.xml`:

```xml
<dependency>
    <groupId>io.lynjsx</groupId>
    <artifactId>lyn-java</artifactId>
    <version>0.7.4</version>
</dependency>
```

To update, do the same with the number of the new release, and restart your servers.

### Option 2: Direct CLI Launcher (`bin/lynj`)

```bash
./bin/lynj version
./bin/lynj new my-app
./bin/lynj serve my-app          # http://127.0.0.1:8080/
```

## Project Layout

```text
my-app/
├── lyn.json                  # The project's settings
├── .env                      # APP_KEY and other secrets, never committed
├── app/                      # Server code in Java, compiled with .lynj
│   ├── AppSetup.java         # Runs at start: sessions, middleware, database (see "App Setup")
│   └── AppStore.java
├── database/
│   ├── app.sqlite            # The default database, created on first use
│   └── migrations/           # lynj make:migration, lynj migrate
├── public/
│   └── style.css             # Static files served directly at /style.css
└── ui/
    ├── api/
    │   └── endpoints.lynj    # @Route JSON & multipart endpoints
    ├── components/
    │   └── Badge.lynj        # Reusable components
    └── pages/
        ├── layout.lynj       # Root HTML shell
        ├── index.lynj        # Mapped to GET /
        ├── about.lynj        # Mapped to GET /about (0 B JS if static)
        ├── not_found.lynj    # Custom 404 page
        └── users/
            └── [id].lynj     # Mapped to GET /users/:id
```

Every Lyn port has this layout: see [Project structure and lyn.json](project-structure.md), also for projects made before
it (`src/`, `"title"`), which keep working.

## Configuration (`lyn.json`)

```json
{
  "name": "My Lyn Java App",
  "sources": { "ui": "" },
  "pages": "ui/pages",
  "components": "ui/components",
  "extension": "lynj",
  "public": "public",
  "cache": ".lyn-cache",
  "navigation": "spa",
  "bootstrap": "app/AppSetup.java",
  "database": "database/app.sqlite",
  "migrations": "database/migrations",
  "port": 8080,
  "dev": true,
  "studio": true,
  "rpc_path": "/_lyn/rpc",
  "live_path": "/_lyn/live",
  "max_body_bytes": 10485760,
  "login_path": "/login",
  "csrf": true,
  "studio_remote": false,
  "studio_hosts": ["devbox.internal"],
  "service_only": false,
  "max_json_bytes": 1048576,
  "trusted_proxies": ["10.0.0.0/8"],
  "hsts": false,
  "redirect_hosts": []
}
```

Set `LYN_ENV=production` (`APP_ENV=production` and the value `prod` work too, and every name other than `local`, `development`, `dev`, `test` and `testing` counts as production), or pass `--prod` to `lynj serve`, to disable hot-reload polling and ship **0 bytes JS** on static pages when `navigation` is `"mpa"`. Production mode also turns Lyn Studio off, hides versions in `/_lyn/health`, masks internal error messages, and requires `APP_KEY` or `LYN_APP_SECRET`.

The keys up to `port` are the same in every Lyn port ([what each means](project-structure.md#lynjson)). The others are lyn-java's:

| Key | Default | Meaning |
|-----|---------|---------|
| `max_body_bytes` | `10485760` | Largest accepted request body; bigger requests get `413` |
| `login_path` | none | Where guests are redirected (with `?next=`) from `@Auth` pages; without it they get `401` |
| `csrf` | `true` | Require `X-Lyn-Rpc` on RPC and refuse `Sec-Fetch-Site: cross-site` RPC/unsafe endpoint calls |
| `studio_remote` | `false` | Serve Lyn Studio (dev only) to any client, Host and proxy, e.g. inside a dev container |
| `studio_hosts` | `[]` | Extra `Host` names Studio answers to besides `localhost`, `*.localhost` and IP addresses |
| `max_json_bytes` | `1048576` | Largest RPC call or `application/json` body; bigger ones get `413` |
| `trusted_proxies` | `[]` | Proxies (IPs or CIDR ranges) whose `X-Forwarded-For`/`X-Forwarded-Proto` are believed (for rate limits and HTTPS, not for [who may open Studio](studio-lsp-testing.md#who-counts-as-this-computer)); also `LYN_TRUSTED_PROXIES` |
| `hsts` | `false` | `true` (one year) or a max-age in seconds: `Strict-Transport-Security` on HTTPS requests |
| `redirect_hosts` | `[]` | Other hosts `Page.redirect` may send users to (see [Pages](pages.md)) |
| `service_only` | `false` | Service-mesh node: every RPC must carry a valid signature (same as `lynj serve --service`) |
| `queue_worker` | `true` | `lynj serve` also works queued jobs (same as `--no-worker` when `false`) |
| `dev`, `studio` | `true` | Development mode (hot reload, error details [on your own computer](studio-lsp-testing.md#who-sees-what-an-error-tells)) and Lyn Studio; production turns both off |
| `host` | `127.0.0.1` | The address `lynj serve` listens at unless `--host` is given; `0.0.0.0` lets other computers open the app |

Every response also gets `X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Referrer-Policy: strict-origin-when-cross-origin` and `Cross-Origin-Opener-Policy: same-origin` unless the app set its own (a page that relies on `window.opener` across origins, such as an OAuth popup, sets `Cross-Origin-Opener-Policy: same-origin-allow-popups`).

## Helper Classes in `app/`

`.lynj` code compiles into the package `dev.lyn.compiled`. Give a helper class that package and `.lynj` files use it
with no import:

```java
// app/AppStore.java
package dev.lyn.compiled;

public final class AppStore {
    public static String hello() { return "hi"; }
}
```

```java
// ui/pages/index.lynj
public LynNode Index() {
    return (<p>{AppStore.hello()}</p>);
}
```

A helper in a package of your own (`package app;`) needs `import app.*;` at the top of each `.lynj` file that uses it.
A helper without a `package` line can't be used from `.lynj` code at all (Java's unnamed package is invisible to named
packages), so `lynj check` reports it at the helper file. Helpers run on the server; browser code calls them through
a server function.

## App Setup (`app/AppSetup.java`)

`lynj serve` builds the `LynApp` itself. To add sessions, middleware, an auth checker or the live allowlist, put a
class with `public static void configure(LynApp app)` in `app/`. Every `LynApp` for the project runs it once, when it
starts (`lynj serve`, `LynApp.fromDir(...)`, `LynAppTester`):

```java
// app/AppSetup.java
package dev.lyn.compiled;

import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;

public final class AppSetup {
    public static void configure(LynApp app) {
        app.use(LynApp.sessionMiddleware("lyn_session"));
        app.use((req, next) -> {
            LynResponse res = next.apply(req);
            res.headers.put("X-App", "taskboard");
            return res;
        });
        app.project().liveHub().allow("tasks");
    }
}
```

lyn.json's `"bootstrap"` names the file (`"app/AppSetup.java"`) or the class (`"app.Setup"`). Without it
`dev.lyn.compiled.AppSetup` is found by its name (a named class that is missing or has no static `configure(LynApp)` stops startup). The
setup runs once per start: after editing it, restart `lynj serve` (hot reload recompiles `.lynj` files and helpers, but
doesn't run the setup again).

## Booting Programmatically from Java

```java
import dev.lyn.LynConfig;
import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import java.nio.file.Paths;

public class Main {
    public static void main(String[] args) throws Exception {
        LynApp app = LynApp.fromDir(Paths.get("."));
        app.use(LynApp.sessionMiddleware("lyn_session"));
        new DevServer(app, "0.0.0.0", 8080, false).start();
    }
}
```

`DevServer(app, host, port, quiet)`: with `quiet` false the server prints its address (and Studio's, and a warning
when dev mode listens beyond loopback) at start; `true` (what tests use) keeps it silent. A `main()` like this is only needed when you embed Lyn in your own program: `lynj serve` with
`app/AppSetup.java` covers sessions and middleware.

## Java 8 Through Latest Compatibility

All `.lynj` base helpers (`mapOf(...)`, `stringMap(...)`, `listOf(...)`, `map(...)`, `filter(...)`, `get(...)`) work identically on **Java 8** and on **Java 11/17/21/27+**:

- On **Java 8**, write explicit types (`int count = state(0);`, `mapOf("a", 1)`) — or even use `var count = state(0);`, which `JavaEmitter` automatically resolves to concrete Java 8 types!
- On **Java 11–27+**, you can freely mix modern Java features (`var`, `Map.of`, `List.of`, records) in your server functions alongside Java 8-compatible components.
