# Getting Started

Lyn Java compiles `.lynj` files directly inside the JVM using the built-in `javax.tools.ToolProvider.getSystemJavaCompiler()` — no annotation processors, no Maven plugins, and no Node.js runtime required.

## Requirements

- **Any JDK 8 through latest** (OpenJDK / Oracle / Temurin / Corretto / GraalVM **8, 11, 17, 21, 25, 27+**).
  - *Note*: A full **JDK** (not JRE-only) is required at compile time so `ToolProvider.getSystemJavaCompiler()` is available.
- **Zero Maven/Gradle runtime dependencies**.
- Optional: `sqlite3` CLI on `PATH` for zero-driver SQLite3, or any standard JDBC driver JAR (PostgreSQL, MySQL, MariaDB, H2, Oracle, SQL Server) via `LynDb.connectJdbc(...)`.

## Installation

### Option 1: Maven Dependency

```xml
<dependency>
    <groupId>io.lynjsx</groupId>
    <artifactId>lyn-java</artifactId>
    <version>0.1.0</version>
</dependency>
```

Build the JAR locally from source:

```bash
mvn package -DskipTests
# Produces target/lyn-java-0.1.0.jar (Java 8 bytecode, includes runtime/dist/*)
```

### Option 2: Direct CLI Launcher (`bin/lynj`)

```bash
./bin/lynj version
./bin/lynj new my-app
./bin/lynj serve my-app --port 8084
```

## Project Layout

```text
my-app/
├── lyn.json                  # Project config (title, navigation, dev, studio)
├── public/
│   └── style.css             # Static files served directly at /style.css
├── src/                      # Optional helper .java classes compiled with .lynj
│   └── AppStore.java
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

## Configuration (`lyn.json`)

```json
{
  "title": "My Lyn Java App",
  "ui": "ui",
  "public": "public",
  "cache": ".lyn-cache",
  "navigation": "spa",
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

Set `LYN_ENV=production` (`APP_ENV=production` and the value `prod` work too), or pass `--prod` to `lynj serve`, to disable hot-reload polling and ship **0 bytes JS** on static pages when `navigation` is `"mpa"`. Production mode also turns Lyn Studio off, hides versions in `/_lyn/health`, masks internal error messages, and requires `LYN_APP_SECRET`.

| Key | Default | Meaning |
|-----|---------|---------|
| `max_body_bytes` | `10485760` | Largest accepted request body; bigger requests get `413` |
| `login_path` | none | Where guests are redirected (with `?next=`) from `@Auth` pages; without it they get `401` |
| `csrf` | `true` | Require `X-Lyn-Rpc` on RPC and refuse `Sec-Fetch-Site: cross-site` RPC/unsafe endpoint calls |
| `studio_remote` | `false` | Serve Lyn Studio (dev only) to any client, Host and proxy, e.g. inside a dev container |
| `studio_hosts` | `[]` | Extra `Host` names Studio answers to besides `localhost`, `*.localhost`, `127.x.x.x` and `[::1]` |
| `max_json_bytes` | `1048576` | Largest RPC call or `application/json` body; bigger ones get `413` |
| `trusted_proxies` | `[]` | Proxies (IPs or CIDR ranges) whose `X-Forwarded-For`/`X-Forwarded-Proto` are believed; also `LYN_TRUSTED_PROXIES` |
| `hsts` | `false` | `true` (one year) or a max-age in seconds: `Strict-Transport-Security` on HTTPS requests |
| `redirect_hosts` | `[]` | Other hosts `Page.redirect` may send users to (see [Pages](pages.md)) |

Every response also gets `X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Referrer-Policy: strict-origin-when-cross-origin` and `Cross-Origin-Opener-Policy: same-origin` unless the app set its own (a page that relies on `window.opener` across origins, such as an OAuth popup, sets `Cross-Origin-Opener-Policy: same-origin-allow-popups`).
| `service_only` | `false` | Service-mesh node: every RPC must carry a valid signature (same as `lynj serve --service`) |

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
        new DevServer(app, "0.0.0.0", 8084, false).start();
    }
}
```

## Java 8 Through Latest Compatibility

All `.lynj` base helpers (`mapOf(...)`, `stringMap(...)`, `listOf(...)`, `map(...)`, `filter(...)`, `get(...)`) work identically on **Java 8** and on **Java 11/17/21/27+**:

- On **Java 8**, write explicit types (`int count = state(0);`, `mapOf("a", 1)`) — or even use `var count = state(0);`, which `JavaEmitter` automatically resolves to concrete Java 8 types!
- On **Java 11–27+**, you can freely mix modern Java features (`var`, `Map.of`, `List.of`, records) in your server functions alongside Java 8-compatible components.
