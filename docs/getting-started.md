# Getting Started

Lyn Java compiles `.lynj` files directly inside the JVM using the built-in `javax.tools.ToolProvider.getSystemJavaCompiler()` — no annotation processors, no Maven plugins, and no Node.js runtime required.

## Requirements

A **JDK 8 or newer** (any vendor, up to the latest; not only a JRE: Lyn compiles your pages with its `javac`), and the
`sqlite3` program for the SQLite database of a new app. With another database you need its JDBC driver instead.

```bash
sudo apt install git default-jdk-headless sqlite3     # Ubuntu, Debian
brew install openjdk                                  # macOS, which has git and sqlite3; follow what brew says about PATH
```

Nothing else: no Maven, no Gradle, no Node.js.

## Installation

```bash
git clone --branch v0.9.0 https://github.com/lynjsx/lyn-java.git ~/lyn-java
mkdir -p ~/.local/bin && ln -s ~/lyn-java/bin/lynj ~/.local/bin/lynj
export PATH="$HOME/.local/bin:$PATH"          # and the same line in ~/.profile or ~/.zshrc
lynj version
```

The first `lynj` compiles Lyn itself, which takes some seconds.

To update, run `git fetch --tags && git checkout v<new version>` in `~/lyn-java` and restart your servers. The
[releases](https://github.com/lynjsx/lyn-java/releases) say what changed.

## A new app

```bash
lynj new my-app
cd my-app
lynj migrate
lynj serve
```

`lynj new` prints these steps too, written for your machine. Open http://127.0.0.1:8080/ for the app and
http://127.0.0.1:8080/_lyn/studio for **Lyn Studio**. The app has a sign-up, a sign-in and a page for people who are signed in;
`lynj new my-app --minimal` has pages only, `--api` endpoints only, and `--saas` has projects and settings too.

Pages are files in `ui/pages/`. Put this in `ui/pages/hello.lynj` and open http://127.0.0.1:8080/hello:

```java
public String shout(String text) {          // runs on the server
    return upper(trim(text)) + "!";
}

public LynNode Hello() {
    String text = state("hello");
    Page.title("Hello");

    return (
        <section>
            <h1>{text}</h1>
            <input value={text} onInput={e -> { text = e.target.value; }} />
            <button onClick={() -> { text = shout(text); }}>Shout</button>
        </section>
    );
}
```

Save a change while `lynj serve` runs: the page follows. Then a page with a table behind it:

```bash
lynj make:crud Book --fields=title:string,price:float
lynj migrate
```

`/books` lists, adds, changes and deletes the rows, for people who are signed in; the command says so, and how to open it to
everybody. See [Generating a CRUD page](ui-components.md#generating-a-crud-page).

## Project Layout

```text
my-app/
├── lyn.json                  # The project's settings
├── .env                      # APP_KEY and other secrets, never committed; only you can read it
├── app/                      # Server code in Java, compiled with .lynj
│   ├── AppSetup.java         # Runs at start: sessions, middleware, database (see "App Setup")
│   └── Accounts.java         # Sign-up and sign-in (not with --minimal and --api)
├── database/
│   ├── app.sqlite            # The default database, created on first use
│   └── migrations/           # lynj make:migration, lynj migrate
├── public/
│   └── style.css             # Static files served directly at /style.css
└── ui/
    ├── api/
    │   └── account.lynj      # @Route endpoints: here, where the forms are sent
    ├── components/
    │   └── Counter.lynj      # Reusable components
    └── pages/
        ├── layout.lynj       # The menu and frame of every page
        ├── index.lynj        # Mapped to GET /
        ├── login.lynj        # /login, and register.lynj is /register
        ├── dashboard.lynj    # /dashboard, only for people who are signed in
        └── not_found.lynj    # Custom 404 page
```

A page `ui/pages/users/[id].lynj` would be at `/users/5`.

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

Set `LYN_ENV=production` (`APP_ENV=production` and the value `prod` work too, and every name other than `local`, `development`, `dev`, `test` and `testing` counts as production), or pass `--prod` to `lynj serve`, to disable hot-reload polling and ship **0 bytes JS** on static pages when `navigation` is `"mpa"`. Production mode also turns Lyn Studio off, hides versions in `/_lyn/health`, masks internal error messages, and needs `APP_KEY` or `LYN_APP_SECRET`: without one `lynj serve` warns, and signing or reading a session is an error.

The keys up to `port` are the same in every Lyn port ([what each means](project-structure.md#lynjson)). The others are lyn-java's:

| Key | Default | Meaning |
|-----|---------|---------|
| `max_body_bytes` | `10485760` | Largest accepted request body; bigger requests get `413` |
| `login_path` | `/login` when the app has that page | Where guests are redirected (with `?next=`) from `@Auth` pages; without one they get `401`, and `""` asks for that |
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

## Deploying

`lynj build` compiles everything and ends with the errors, if there are any. Then copy the app's folder and Lyn's
(`~/lyn-java`) to the server, install the JDK and `sqlite3` there as above, and give the app an `.env` of its own:

```bash
umask 077
printf 'APP_ENV=production\nAPP_KEY=%s\n' "$(openssl rand -hex 32)" > .env
lynj migrate
lynj serve --prod          # 127.0.0.1:8080: put nginx or Caddy, with HTTPS, in front of it
```

`lynj serve` alone is for development. With `APP_ENV=production` in `.env` it runs in production too, as `--prod` says it does.
Tell Lyn about the proxy with [`trusted_proxies`](#configuration-lynjson). As a service of systemd:

```ini
[Unit]
After=network.target

[Service]
User=app
WorkingDirectory=/srv/my-app
ExecStart=/srv/lyn-java/bin/lynj serve --prod
Restart=always

[Install]
WantedBy=multi-user.target
```

The user `app` needs to write to `database/`, `.lyn-queue/` and `.lyn-cache/`. Run `lynj version` once as somebody who may write
to `/srv/lyn-java`, which compiles Lyn there.

## Lyn in a Maven project

To call Lyn from a program of your own (see above), or from [Spring Boot or a servlet container](spring-and-servlet.md), use it
as a library. It is released on GitHub, not on Maven Central: put it in your local repository first.

```bash
cd ~/lyn-java && mvn install -DskipTests      # also makes target/lyn-java-0.9.0.jar
```

```xml
<dependency>
    <groupId>io.lynjsx</groupId>
    <artifactId>lyn-java</artifactId>
    <version>0.9.0</version>
</dependency>
```

To update, do the same with the number of the new release.

## Java 8 Through Latest Compatibility

All `.lynj` base helpers (`mapOf(...)`, `stringMap(...)`, `listOf(...)`, `map(...)`, `filter(...)`, `get(...)`) work identically on **Java 8** and on **Java 11/17/21/27+**:

- On **Java 8**, write explicit types (`int count = state(0);`, `mapOf("a", 1)`) — or even use `var count = state(0);`, which `JavaEmitter` automatically resolves to concrete Java 8 types!
- On **Java 11–27+**, you can freely mix modern Java features (`var`, `Map.of`, `List.of`, records) in your server functions alongside Java 8-compatible components.
