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
├── .gitignore            .env, the cache, the queue's files, build/, dist/, database/*.sqlite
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
`.lynj` or `.ljava` file under a source folder belongs to the project.

## File extensions

A source file ends in `.lynj` or in `.ljava`: `Card.lynj` and `Card.ljava` are the same kind of file. Use the one you
like, or both in one project; components, pages, layouts and hot reloading work across them. To switch, rename the
files: nothing in them changes, and addresses stay the same (`ui/pages/about.ljava` is still `/about`).

`"extension"` in lyn.json says which one the generators write (`lynj make:page`, `lynj ui:add`, `lynj make:crud`, Studio's
UI kit). `lynj new my-app --ext=ljava` starts an app with it. A component can't be in two files, so having both
`Card.lynj` and `Card.ljava` declare `Card` is an error that names both files, and so are two layouts or two
`not_found` pages in one folder. The generators replace or refuse the file that is there, whichever extension it has.

Every Lyn port has two extensions: its own `.lyn…` one, and `l` with the language's (`.lpy`, `.lrs`, `.lgo`).

## lyn.json

```json
{
  "name": "My app",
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
  "port": 8080
}
```

Every key may be left out; the default is used then. `lynj new` writes them all so they are easy to find and
change. Paths are relative to the folder lyn.json is in (absolute paths work too).

A key with a value of the wrong type is named once on the command line and its default is used; the other keys
still count, and `lynj check` fails until it is right. Only a wrong `sources` or `bootstrap`, or a file that is
not a JSON object, stops the app: without its bootstrap it would run without its sign-in and access rules. The
message has the line and column; JSON has no comments and no trailing commas. Keys Lyn doesn't know are ignored.

| Key | Meaning | Default |
| --- | --- | --- |
| `name` | The app's name: the Admin Console's title (`<name> Admin`) and the title of a page that sets none | `APP_NAME` of `.env`, else the folder's name, for pages; `Lyn Admin` |
| `sources` | The source folders. lyn-java reads the `.lynj` and `.ljava` files under each one; the value of a folder is unused, so `{"ui": ""}` and the list `["ui"]` mean the same. The `pages` and `components` folders are read too, wherever they are | `{"ui": ""}` |
| `pages` | The pages folder; `false` for none (`@Route` endpoints still work) | `pages` in the first source folder |
| `components` | The components folder: where `lynj make:component`, `lynj ui:add`, Studio's UI kit and the generators put components | `components` in the first source folder |
| `extension` | What the generators name source files: `"lynj"` or `"ljava"`. Files of both are always read | `"lynj"` |
| `public` | Static files, served as they are (never dotfiles) | `public` |
| `cache` | The generated Java sources `lynj cache` writes, and what Studio keeps. Give it a folder of its own: `lynj clear` deletes nothing in one that holds something of the app (`.`, `ui`, `public`), and only Lyn's files in one that isn't named `.lyn-cache` | `.lyn-cache` |
| `navigation` | `"spa"`: links load the next page in the background and keep shared layouts alive; `"mpa"`: every link loads a whole page | `"spa"` |
| `bootstrap` | The code every entry point runs first: sessions, middleware, the database, auth. A `.java` file of `app/`, or a class name (`"app.Setup"`) | `app/AppSetup.java` when it exists |
| `database` | The default SQLite database: used when the bootstrap connects no database. Opened on the first query | none |
| `migrations` | The migrations folder: `lynj migrate`, `lynj make:migration`, Studio's Migrations tab | `database/migrations` |
| `port` | The port `lynj serve` listens on unless `--port` is given | `8080` |

lyn-java also has settings of its own (`dev`, `studio`, `csrf`, `login_path`, `max_body_bytes` and more): see
[Getting Started](getting-started.md#configuration-lynjson).

### .env

The project's `.env` is read before `lyn.json`, wherever the app starts. A value the process environment
already has wins over the file's. These values are the weakest: when the app loads a file itself, that file's values
replace them, so `LynEnv.load(Paths.get(".env.local"))` followed by `LynEnv.load(Paths.get(".env"))` keeps those of `.env.local`. `APP_KEY` signs sessions and tokens (`LYN_APP_SECRET`, when set, is used
instead); `APP_ENV=production` turns development mode and Studio off, and so does every name other than `local`, `development`, `dev`,
`test` and `testing`. A comment may follow a value, after a space
(`APP_ENV="production" # live`). A `.env` that is there and can't be read stops the app.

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
when both exist. An `app/` with a `pom.xml` or `build.gradle` in it is a module of its own, and isn't.

`lynj new` only writes the standard layout.

## What `lynj new` writes

`lyn.json` with every key above, `.env` with a random `APP_KEY` (readable by you alone), `.gitignore`,
`app/AppSetup.java`, `database/migrations/`, and what the kind of app needs:

| Command | Has |
| --- | --- |
| `lynj new my-app` | Home, `/register`, `/login`, sign-out and `/dashboard` for people who are signed in; the table `users` |
| `lynj new my-app --saas` | The same with `/projects` and `/settings` (name, password); the tables `users` and `projects`. A person sees and changes only their own |
| `lynj new my-app --minimal` | Home and a component, no accounts and no table |
| `lynj new my-app --api` | `GET /api/ping` and `POST /api/hello`, no pages |

The accounts are in `app/Accounts.java` and `ui/api/account.lynj`: passwords are kept as PBKDF2 hashes, a visitor has ten tries a
minute, and nobody is an admin until you set `role` to `admin` in the table `users`. Add to an app with the
[generators](cli.md#generators).

The app's name comes from its folder: `lynj new my-shop` names it "My Shop" in `lyn.json` and `.env`. The folder must be
new or empty; a `.git` in it is fine.

## Upgrading an existing project

### From 0.8.0

- `lynj` refuses an option or a command it doesn't know, where it ignored the option. `lynj new` refuses a folder with files, where
  it added the missing ones. Commands that work on an app end with exit code 1 in a folder without one; `lynj check` said OK.
- `lynj ui:crud`, now `lynj make:crud`, makes a page for people who are signed in; it was open to everybody unless `--auth` was
  given. `--public` makes an open one. A page over the table `users` needs the ability `admin`. Pages that are there stay as they are.
- A type of `--fields` that isn't known is refused; it became a string.
- New migrations are called `M2026_12_24_153000_create_notes`. Those with the older names still run, and before the new ones.
- A page with `@Auth` sends a guest to `/login` when the app has a page there and `login_path` isn't set; it was a 401. Set
  `"login_path": ""` to keep that. Endpoints and server functions still answer 401.
- A page without a title of its own is called as the app is: `name`, else `APP_NAME`, else the folder. It was "Lyn Java App".

### From 0.7.4 and older

A project keeps its folders and its lyn.json. These things are different from the versions without this layout
(0.7.4 and older); each line says what to do if it concerns you.

**Starting the app**

- `lynj serve` listens on port 8080, not 8084, when neither `--port` nor `"port"` says another. Add `"port": 8084` to
  keep the old one.
- `lynj serve` listens at `"host"` of lyn.json, which it ignored before. Remove the key, or set `127.0.0.1`, if the app
  should stay on this computer. `--host` wins over it.
- `.env` is read by itself before the app's code, `APP_ENV` included: a file with `APP_ENV=production` turns
  development mode off. Files that your code loads still win (see [.env](#env)).
- `LYN_ENV` or `APP_ENV` with a name Lyn doesn't know (`staging`, or a typo such as `producton`) counts as production; it
  opened the development tools before. Development is `local`, `development`, `dev`, `test` or `testing`. One line in the
  terminal names anything else.
- In a double-quoted value of `.env`, `\\` is one backslash. A comment behind a value in quotes isn't part of it.
- A `.env` that the app's user may not read stops the app, where it was passed over. Give that user the right to read it.
- A lyn.json that isn't JSON stops the app, where it used to start with the defaults. Comments and trailing commas are
  the usual reason; the message has the line and column.
- A folder `app/` beside `ui/` is compiled with the project. If yours holds something else, give it another name; one
  with a `pom.xml` or `build.gradle` in it is left out.
- A key of lyn.json that nothing reads and that is almost one Lyn knows (`"naviagtion"`) is named on stderr:
  `did you mean "navigation"?`. `lynj serve` also warns when another program answers at its port already.

**What is stricter**

- What an unexpected error tells (message, file and line) goes only to a browser on the developer's own computer.
  Others get a plain 500 page, or JSON without details, as in production; passwords in it are hidden for everybody. See
  [Who sees what an error tells](studio-lsp-testing.md#who-sees-what-an-error-tells). Errors you raise for your visitors
  (`HttpError`, `ValidationError`) are as before.
- `LynDb.hasTable()` throws when the database can't be read, where it said that there is no such table. The Admin
  Console stays closed then, and `lynj migrate:status` and `migrate:rollback` end with exit code 1.
- Pages read only "The job failed" of a failed job, on your own computer too, unless it threw an `HttpError` or
  `ValidationError`. The terminal, Studio and `LynQueue.failedJobs()` have the reason.
- A worker that can't write to the queue's folder (disk full) leaves the jobs waiting; it ran the same job again and
  again. A job whose end couldn't be written is written when that works again, and doesn't run a second time.
- `LynQueue.dispatch()` throws when the job can't be written to the queue's folder.
- `LynOAuth`'s `callback()` refuses (502) a profile whose id is missing, blank, or neither text nor a number.
- `Permissions.setUserRoles()` refuses a role that doesn't exist (`Role #77 not found.`).
- The Admin Console's lists of ids and permissions take only texts and numbers (422 otherwise).
- The message of a failed migration begins with its name, and says which ones ran before it.

**What works differently**

- `lynj clear` (since 0.9.0) deletes nothing when the `cache` folder holds something of the app, and says so with exit code 1.
  With `"cache": "."` it deleted the app. In a folder that isn't named `.lyn-cache`, files that aren't Lyn's stay.
- A page has `<meta name="lyn-permissions">` only when its code in the browser asks for a permission (`is_allowed()`,
  `permission=""` in an interactive component). Other pages no longer ask the database for the tables of roles.
- `LynDb.table(...).insert()` returns null when a trigger left the row out; it returned another row's id.
- `LynCache.flush()` leaves what Lyn itself keeps in the store: locks of scheduled tasks, rate limits, sign-outs, live
  events. With `RedisStore` it did nothing before; now it deletes your entries, those with the store's prefix. Without a
  prefix it still deletes nothing.
- Live events have the time in milliseconds as their numbers, so that open pages go on updating after a restart. Update
  all processes that share a store together: the older version doesn't see the events of this one.
- A task of `LynSchedule` with a time or an expression that can't be read (`dailyAt("backup", "noon", ...)`) no longer
  keeps the app from starting: that task is shown as failed, and the others run. `task.problem()` has the reason.
- `<select value={x}>` marks its option in the served page, and a `<textarea>` in a condition or a list keeps its text
  when the page starts.
- `LiveHub.stats()` is deprecated, and `LynStudio.RequestProfiler` is gone: Studio's own profiler took its place.

**Studio**

- It keeps the mails the app sends and the last run of each scheduled task in `.lyn-cache/studio/` for a day, in
  development only: see [Activity](studio-lsp-testing.md#activity-live-events-scheduled-tasks-and-mail). Keep
  `.lyn-cache/` out of git.
- Demos of online components run only in the system's sandbox. On Linux, install `bubblewrap`; on Windows they don't run.
- Its `live/notify` action is now `live/send` (`{"channel": "tasks", "payload": "{}"}`), as in every port.

To use the standard layout:

1. `git mv src app`, and move the migrations: `mkdir -p database && git mv app/migrations database/migrations`.
   The classes keep their names and their package, so migrations that ran stay recorded as run.
2. In lyn.json, rename `"title"` to `"name"`, replace `"ui": "ui"` with `"sources": {"ui": ""}`, and add the
   keys you want: `pages`, `components`, `extension`, `bootstrap`, `database`, `migrations`, `port`.
3. `"navigation": "ssr"` may become `"mpa"`; both work.
4. Put `APP_KEY=<64 random hex characters>` in `.env` if sessions should survive a restart in development.
   Production needs it, or `LYN_APP_SECRET`, as before.
