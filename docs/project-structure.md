# Project structure and lyn.json

Every Lyn port (PHP, Go, Python, Ruby, and the rest) uses the same project layout and the same `lyn.json`
keys, so a Lyn app looks the same whatever language runs it. This page is the same in every port; only the
code-entry file and the package syntax change. In lyn-java the code entry is `app/AppSetup.java`, and the
source folders have no namespace (every `.lynj` file compiles into the package `dev.lyn.compiled`).

## The layout

`lynj new my-app` creates:

```
my-app/
├── lyn.json              the project's settings (below)
├── .env                  APP_NAME, APP_ENV, APP_KEY (random), DB settings; never committed
├── .gitignore            .env, the cache, the queue's files, database/*.sqlite
├── ui/
│   ├── pages/            pages: ui/pages/index.lynj is /, ui/pages/layout.lynj wraps them
│   └── components/       components the pages use
├── public/               static files (images, CSS, favicon), served as they are
├── database/
│   ├── app.sqlite        the default SQLite database (created on first use, gitignored)
│   └── migrations/       migrations, run in file-name order
├── app/                  server code in Java, with the bootstrap (lyn-java: app/AppSetup.java)
└── tests/                optional
```

lyn-java needs no build file for this: `lynj serve` compiles `ui/`, `app/` and `database/migrations/` in the
JVM. A project that is also a Maven or Gradle module keeps its own `pom.xml` or `build.gradle` and its
`src/main/java`, which Lyn doesn't compile as app code.

Other folders under `ui/` are yours: `ui/api/` for JSON endpoints, `ui/billing/` for a team's feature. Every
`.lynj` file under a source folder belongs to the project.

## lyn.json

```json
{
  "name": "My app",
  "sources": { "ui": "" },
  "pages": "ui/pages",
  "components": "ui/components",
  "public": "public",
  "cache": ".lyn-cache",
  "navigation": "spa",
  "bootstrap": "app/AppSetup.java",
  "database": "database/app.sqlite",
  "migrations": "database/migrations",
  "port": 8080
}
```

Every key may be left out; the default is used then. `lynj new` writes them all so they are easy to find and
change. Paths are relative to the folder lyn.json is in (absolute paths work too).

A key with a value of the wrong type is named once on the command line and its default is used; the other keys
still count, and `lynj check` fails until it is right. Only a wrong `sources` or `bootstrap`, or a file that is
not a JSON object, stops the app: without its bootstrap it would run without its sign-in and access rules. Keys
Lyn doesn't know are ignored.

| Key | Meaning | Default |
| --- | --- | --- |
| `name` | The app's name: the Admin Console's title (`<name> Admin`) and the title of a page that sets none | none (`Lyn Admin`) |
| `sources` | The source folders. lyn-java reads the `.lynj` files under each one; the value of a folder is unused, so `{"ui": ""}` and the list `["ui"]` mean the same. The `pages` and `components` folders are read too, wherever they are | `{"ui": ""}` |
| `pages` | The pages folder; `false` for none (`@Route` endpoints still work) | `pages` in the first source folder |
| `components` | The components folder: where `lynj make:component`, `lynj ui:add`, Studio's UI kit and the generators put components | `components` in the first source folder |
| `public` | Static files, served as they are (never dotfiles) | `public` |
| `cache` | The generated Java sources `lynj cache` writes | `.lyn-cache` |
| `navigation` | `"spa"`: links load the next page in the background and keep shared layouts alive; `"mpa"`: every link loads a whole page | `"spa"` |
| `bootstrap` | The code every entry point runs first: sessions, middleware, the database, auth. A `.java` file of `app/`, or a class name (`"app.Setup"`) | `app/AppSetup.java` when it exists |
| `database` | The default SQLite database: used when the bootstrap connects no database. Opened on the first query | none |
| `migrations` | The migrations folder: `lynj migrate`, `lynj make:migration`, Studio's Migrations tab | `database/migrations` |
| `port` | The port `lynj serve` listens on unless `--port` is given | `8080` |

lyn-java also has settings of its own (`dev`, `studio`, `csrf`, `login_path`, `max_body_bytes` and more): see
[Getting Started](getting-started.md#configuration-lynjson).

### .env

The project's `.env` is read before `lyn.json`, wherever the app starts. A value the process environment
already has wins over the file's. `APP_KEY` signs sessions and tokens (`LYN_APP_SECRET`, when set, is used
instead); `APP_ENV=production` turns development mode and Studio off.

### The database in lyn-java

`database` needs the `sqlite3` command-line tool on the `PATH`, and no driver. To use PostgreSQL, MySQL or
another JDBC database, connect it in `app/AppSetup.java` (the lines are there, commented out, with `.env`'s
`DB_URL`, `DB_USER` and `DB_PASSWORD`); `database` is then ignored. See [Database](database.md).

## The code entry: app/AppSetup.java

```java
// app/AppSetup.java
package dev.lyn.compiled;

import dev.lyn.auth.LynAuth;
import dev.lyn.http.LynApp;

public final class AppSetup {
    public static void configure(LynApp app) {
        app.use(LynApp.sessionMiddleware(LynAuth.SESSION_COOKIE));
    }
}
```

Every `LynApp` of the project runs `configure` once, when it starts: `lynj serve`, `lynj queue:work`,
`lynj schedule:run`, `lynj migrate`, `LynApp.fromDir(...)` in your own program, and `LynAppTester` in tests.
Other `.java` files in `app/` with the line `package dev.lyn.compiled;` are used from `.lynj` files without an
import; files in a package of their own need one.

## Folder names and case

The standard folders are lowercase: `ui/pages`, `ui/components`. A port may keep another case only where its
language has a hard rule that requires it.

**lyn-java has no such rule.** Lyn compiles `.lynj` files itself, so Java's "file name equals class name"
rule doesn't reach them: a page's URL comes from its path (`ui/pages/about.lynj` is `/about`,
`ui/pages/users/[id].lynj` is `/users/5`), so page files are lowercase, and component files keep their
component's name (`ui/components/Counter.lynj` has `Counter`). Java's rule does apply to `app/`:
`app/AppStore.java` holds `public final class AppStore`.

## Compatibility

Projects made before this layout keep working unchanged. lyn-java still reads these names and prints one
line on stderr that says the new ones, such as
`[lyn] lyn.json: "title" is now "name"; src/ is now app/ (migrations: database/migrations/) (the old names still work)`:

| Before | Now |
| --- | --- |
| `"title"` | `"name"` |
| `"ui": "ui"` or `"uiDir"` | `"sources": {"ui": ""}` |
| `"publicDir"` | `"public"` |
| `"cacheDir"` | `"cache"` |
| `"navigation": "ssr"` | `"navigation": "mpa"` |
| `src/` | `app/` |
| `src/migrations/` | `database/migrations/` |

When lyn.json has both an old key and the new one, the new one counts. Both `app/` and `src/` are compiled
when both exist.

`lynj new` only writes the standard layout.

## What `lynj new` writes

`lyn.json` with every key above, `.env` with a random `APP_KEY`, `.gitignore`, `app/AppSetup.java`,
`public/style.css`, `ui/pages/` (layout, index, not_found), `ui/components/Counter.lynj` and
`database/migrations/` (empty, with a `.gitkeep`). lyn-java has one starter app and no presets; add to it with
the [generators](cli.md#generators).

The app's name comes from its folder: `lynj new my-shop` names it "My Shop" in `lyn.json` and `.env`. In a
folder that already has files, `lynj new` adds the missing ones and says which it kept.

## Upgrading an existing project

Nothing has to change. To use the standard layout:

1. `git mv src app`, and move the migrations: `mkdir -p database && git mv app/migrations database/migrations`.
   The classes keep their names and their package, so migrations that ran stay recorded as run.
2. In lyn.json, rename `"title"` to `"name"`, replace `"ui": "ui"` with `"sources": {"ui": ""}`, and add the
   keys you want: `pages`, `components`, `bootstrap`, `database`, `migrations`, `port`.
3. `"navigation": "ssr"` may become `"mpa"`; both work.
4. `lynj serve` now listens on port 8080 instead of 8084 when neither `--port` nor `"port"` says another.
   Add `"port": 8084` to keep the old one.
5. A key of `lyn.json` that nothing reads and that is almost one Lyn knows (`"naviagtion"`) is named on stderr: `did you mean "navigation"?`.
   `lynj serve` also warns when another program answers at its port already.
6. Studio keeps the mails the app sends and the last run of each scheduled task in `.lyn-cache/studio/` for a day, in
   development only: see [Activity](studio-lsp-testing.md#activity-live-events-scheduled-tasks-and-mail). Keep `.lyn-cache/` out of git.
7. Demos of online components run only in the system's sandbox. On Linux, install `bubblewrap`; on Windows they don't run.
8. Studio's `live/notify` action is now `live/send` (`{"channel": "tasks", "payload": "{}"}`), as in every port.
9. Put `APP_KEY=<64 random hex characters>` in `.env` if sessions should survive a restart in development.
   Production needs it, or `LYN_APP_SECRET`, as before.
