package dev.lyn.cli;

import dev.lyn.LynProject;
import dev.lyn.json.LynJson;

import java.util.*;

/**
 * The apps {@code lynj new} writes, in the standard layout every Lyn port shares (docs/project-structure.md): the
 * default one with accounts, {@code --minimal}, {@code --api} and {@code --saas}.
 */
final class Starters {
    static final List<String> PRESETS = Collections.unmodifiableList(Arrays.asList("default", "minimal", "api", "saas"));

    private Starters() {}

    /** Whether the app has accounts, and so a table to make with {@code lynj migrate}. */
    static boolean hasAccounts(String preset) { return preset.equals("default") || preset.equals("saas"); }

    /** The files by their path. {@code ext} is what the source files are named with. */
    static Map<String, String> files(String preset, String name, String ext) {
        Map<String, String> files = new LinkedHashMap<>();
        settings(files, preset, name, ext);
        if (preset.equals("api")) {
            api(files, ext);
        } else {
            pages(files, preset, name, ext);
            if (hasAccounts(preset)) accounts(files, preset, name, ext);
        }
        files.put("database/migrations/.gitkeep", "");
        return files;
    }

    private static String lines(String... lines) { return String.join("\n", lines) + "\n"; }

    /** 32 random bytes as hex: APP_KEY, which signs sessions and tokens. */
    private static String newAppKey() {
        byte[] b = new byte[32];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** The app's name as the text of a page. */
    private static String shown(String name) { return LynProject.escHtml(name).replace("{", "&#123;").replace("}", "&#125;"); }

    private static String title(String page, String name) { return "    Page.title(" + LynJson.quote(page + " — " + name) + ");"; }

    private static void settings(Map<String, String> files, String preset, String name, String ext) {
        files.put("lyn.json", lines(
            "{",
            "  \"name\": " + LynJson.quote(name) + ",",
            "  \"sources\": {",
            "    \"ui\": \"\"",
            "  },",
            "  \"pages\": \"ui/pages\",",
            "  \"components\": \"ui/components\",",
            "  \"extension\": \"" + ext + "\",",
            "  \"public\": \"public\",",
            "  \"cache\": \".lyn-cache\",",
            "  \"navigation\": \"spa\",",
            "  \"bootstrap\": \"app/AppSetup.java\",",
            "  \"database\": \"database/app.sqlite\",",
            "  \"migrations\": \"database/migrations\",",
            "  \"port\": 8080",
            "}"));
        files.put(".env", lines(
            "APP_NAME=" + LynJson.quote(name),
            "APP_ENV=local",
            "APP_KEY=" + newAppKey(),
            "# The database is lyn.json's \"database\" (database/app.sqlite), unless app/AppSetup.java connects another one:",
            "# DB_URL=jdbc:postgresql://127.0.0.1:5432/app",
            "# DB_USER=app",
            "# DB_PASSWORD="));
        files.put(".gitignore", lines(
            ".env",
            ".lyn-cache/",
            ".lyn-queue/",
            "build/",
            "dist/",
            "database/*.sqlite",
            "database/*.sqlite-*"));
        files.put("app/AppSetup.java", lines(
            "package dev.lyn.compiled;",
            "",
            "import dev.lyn.auth.LynAuth;",
            "import dev.lyn.http.LynApp;",
            "",
            "/** Runs once when the app starts (lyn.json's \"bootstrap\"): sessions, middleware, the database, auth. */",
            "public final class AppSetup {",
            "    public static void configure(LynApp app) {",
            "        // The user of the cookie LynAuth.startSession(...) sets; APP_KEY from .env signs it",
            "        app.use(LynApp.sessionMiddleware(LynAuth.SESSION_COOKIE));",
            hasAccounts(preset) ? "        // @Auth(\"admin\"): the accounts whose role in the table users is admin\n        LynAuth.defineGate(\"admin\", Accounts::isAdmin);\n" : "",
            "        // Another database than lyn.json's \"database\", with its JDBC driver on the classpath:",
            "        // LynDb.connectJdbc(DriverManager.getConnection(LynEnv.get(\"DB_URL\"), LynEnv.get(\"DB_USER\"), LynEnv.get(\"DB_PASSWORD\")), \"default\");",
            "",
            "        // In production the Admin Console opens for the people you choose:",
            "        // app.admin(AdminPanel.config().ability(\"admin\"));",
            "    }",
            "}"));
    }

    private static void api(Map<String, String> files, String ext) {
        files.put("ui/api/ping." + ext, lines(
            "/** GET /api/ping: the app is up. */",
            "@Route(\"/api/ping\")",
            "public Map<String, Object> ping() {",
            "    return mapOf(\"ok\", true);",
            "}",
            "",
            "/** POST /api/hello with {\"name\": \"Ada\"}: input that is checked, 422 with the problems when it is wrong. */",
            "@RateLimit(max = 60, per = 60)",
            "@Route(value = \"/api/hello\", methods = {\"POST\"})",
            "public Map<String, Object> hello(LynRequest req) {",
            "    Map<String, Object> data = validate(req.jsonMap(), stringMap(\"name\", \"required|max:80\"));",
            "    return mapOf(\"hello\", data.get(\"name\"));",
            "}"));
    }

    private static void pages(Map<String, String> files, String preset, String name, String ext) {
        List<String> layout = new ArrayList<>(Arrays.asList(
            "public LynNode Layout(LynNode children) {",
            "    Page.head(\"<link rel=\\\"stylesheet\\\" href=\\\"/style.css\\\">\");",
            "",
            "    return (",
            "        <div class=\"site\">",
            "            <nav>",
            "                <a href=\"/\">Home</a>"));
        if (hasAccounts(preset)) {
            layout.add("                {LynAuth.check() ? <a href=\"/dashboard\">Dashboard</a> : null}");
            if (preset.equals("saas")) {
                layout.add("                {LynAuth.check() ? <a href=\"/projects\">Projects</a> : null}");
                layout.add("                {LynAuth.check() ? <a href=\"/settings\">Settings</a> : null}");
            }
            Collections.addAll(layout,
                "                {LynAuth.check() ? null : <a href=\"/login\">Sign in</a>}",
                "                {LynAuth.check() ? null : <a href=\"/register\">Create an account</a>}",
                "                {LynAuth.check() ? <form method=\"post\" action=\"/logout\"><button>Sign out</button></form> : null}");
        } else {
            layout.add("                <a href=\"/_lyn/studio\" data-reload>Studio</a>");
            layout.add("                <a href=\"/_lyn/admin\" data-reload>Admin</a>");
        }
        Collections.addAll(layout,
            "            </nav>",
            "            <main>{children}</main>",
            "        </div>",
            "    );",
            "}");
        files.put("ui/pages/layout." + ext, String.join("\n", layout) + "\n");
        files.put("ui/pages/index." + ext, lines(
            "/** A server function: the button below calls it over /_lyn/rpc. */",
            "public String greet(String name) {",
            "    return \"Hello from Java, \" + trim(name) + \"!\";",
            "}",
            "",
            "public LynNode Home() {",
            "    String name = state(\"\");",
            "    String answer = state(\"\");",
            title("Home", name),
            "",
            "    return (",
            "        <section>",
            "            <h1>Welcome to " + shown(name) + "</h1>",
            "            <p>Edit <code>ui/pages/index." + ext + "</code> and save to see hot reloading.</p>",
            "            <p>",
            "                <input value={name} placeholder=\"Your name\" aria-label=\"Your name\" onInput={e -> { name = e.target.value; }} />",
            "                {\" \"}<button onClick={() -> { answer = greet(name); }}>Greet</button>",
            "            </p>",
            "            {answer.isEmpty() ? null : <p>{answer}</p>}",
            "            <Counter label=\"Clicks\" />",
            "        </section>",
            "    );",
            "}"));
        files.put("ui/pages/not_found." + ext, lines(
            "public LynNode NotFound(String path) {",
            "    Page.status(404);",
            title("Not found", name),
            "",
            "    return (",
            "        <section>",
            "            <h1>Nothing here</h1>",
            "            <p>There is no page at <code>{path}</code>. <a href=\"/\">Go home</a></p>",
            "        </section>",
            "    );",
            "}"));
        files.put("ui/components/Counter." + ext, lines(
            "/** Runs in the browser: clicking changes its state without a request to the server. */",
            "public LynNode Counter(String label) {",
            "    int count = state(0);",
            "",
            "    return (",
            "        <p>",
            "            {label}: <strong>{count}</strong>",
            "            {\" \"}<button onClick={() -> { count = count + 1; }}>+1</button>",
            "        </p>",
            "    );",
            "}"));
        files.put("public/style.css", lines(
            "body { margin: 0; font: 16px/1.6 system-ui, -apple-system, sans-serif; color: #1f2937; background: #fff; }",
            ".site { max-width: 780px; margin: 0 auto; padding: 24px; }",
            "nav { display: flex; gap: 16px; align-items: center; padding-bottom: 16px; border-bottom: 1px solid #e5e7eb; margin-bottom: 28px; }",
            "nav a { color: #2563eb; text-decoration: none; font-weight: 500; }",
            "nav form { margin-left: auto; }",
            "button { font: inherit; padding: 6px 12px; border: 1px solid #d1d5db; border-radius: 6px; background: #f9fafb; cursor: pointer; }",
            "input { font: inherit; padding: 6px 10px; border: 1px solid #d1d5db; border-radius: 6px; }",
            ".form { display: grid; gap: 14px; max-width: 360px; }",
            ".form label { display: grid; gap: 4px; }",
            ".error { color: #b91c1c; }",
            ".saved { color: #15803d; }",
            ".rows { list-style: none; padding: 0; }",
            ".rows li { display: flex; gap: 12px; align-items: center; justify-content: space-between; padding: 8px 0; border-bottom: 1px solid #e5e7eb; }"));
    }

    private static void accounts(Map<String, String> files, String preset, String name, String ext) {
        boolean saas = preset.equals("saas");
        files.put("app/Accounts.java", lines(
            "package dev.lyn.compiled;",
            "",
            "import dev.lyn.auth.LynAuth;",
            "import dev.lyn.db.LynDb;",
            "import dev.lyn.http.LynRequest;",
            "import dev.lyn.http.LynResponse;",
            "",
            "import java.util.*;",
            "",
            "/** The accounts of the table \"users\": what the pages and ui/api/account." + ext + " use. */",
            "public final class Accounts {",
            "    public static final int LEAST_PASSWORD = 8;",
            "",
            "    /** What the forms say about a problem, by the word in the address (/login?problem=wrong). */",
            "    public static String problem(String code) {",
            "        if (code == null) return \"\";",
            "        switch (code) {",
            "            case \"wrong\": return \"The email address or the password is wrong.\";",
            "            case \"name\": return \"Write your name, at most 120 letters.\";",
            "            case \"email\": return \"Write an email address, such as ada@example.com.\";",
            "            case \"password\": return \"The password needs at least \" + LEAST_PASSWORD + \" letters.\";",
            "            case \"taken\": return \"This email address can't be used. If it is yours, sign in with it.\";",
            "            case \"current\": return \"The current password is wrong.\";",
            "            default: return \"\";",
            "        }",
            "    }",
            "",
            "    /** The id of who is signed in. */",
            "    public static Object id() { return ((Map<?, ?>) LynAuth.user()).get(\"id\"); }",
            "",
            "    /** Asked of the table each time: a role that is taken away is gone at once. */",
            "    public static boolean isAdmin(Object user) {",
            "        Object id = user instanceof Map ? ((Map<?, ?>) user).get(\"id\") : null;",
            "        return id != null && LynDb.table(\"users\").where(\"id\", id).where(\"role\", \"admin\").exists();",
            "    }",
            "",
            "    /** A new account, or the word for what is wrong with it. Its password is kept as a hash only. */",
            "    public static String create(String name, String email, String password) {",
            "        String who = clean(name), address = clean(email).toLowerCase(Locale.ROOT);",
            "        if (who.isEmpty() || who.length() > 120) return \"name\";",
            "        if (address.length() > 254 || !address.matches(\"[^@\\\\s]+@[^@\\\\s]+\\\\.[^@\\\\s]+\")) return \"email\";",
            "        if (password == null || password.length() < LEAST_PASSWORD || password.length() > 1000) return \"password\";",
            "        // Before the look for the address: the answer takes as long for one that has an account as for one that has none",
            "        String hash = LynAuth.hashPassword(password);",
            "        if (LynDb.table(\"users\").where(\"email\", address).exists()) return \"taken\";",
            "        Map<String, Object> row = new LinkedHashMap<>();",
            "        row.put(\"name\", who);",
            "        row.put(\"email\", address);",
            "        row.put(\"password\", hash);",
            "        try {",
            "            LynDb.table(\"users\").insert(row);",
            "        } catch (RuntimeException e) {",
            "            if (LynDb.table(\"users\").where(\"email\", address).exists()) return \"taken\"; // two at the same time",
            "            throw e;",
            "        }",
            "        return \"\";",
            "    }",
            "",
            "    /** Signs the account in and goes on to {@code next}, a path of this site, or to /dashboard. Null: a wrong password. */",
            "    public static LynResponse signIn(String email, String password, String next, LynRequest req) {",
            "        Map<String, Object> user = LynAuth.attempt(clean(email).toLowerCase(Locale.ROOT), password);",
            "        return user == null ? null : session(LynResponse.redirectLocal(clean(next).isEmpty() ? \"/dashboard\" : next, \"/dashboard\", 303), user, req);",
            "    }",
            "",
            "    /** The cookie holds only what pages show. */",
            "    static LynResponse session(LynResponse res, Map<String, Object> user, LynRequest req) {",
            "        Map<String, Object> kept = new LinkedHashMap<>();",
            "        for (String key : new String[] { \"id\", \"name\", \"email\", \"role\" }) kept.put(key, user.get(key));",
            "        return LynAuth.startSession(res, kept, req);",
            "    }",
            saas ? "\n" + String.join("\n",
            "    /** Another name for who is signed in: the word for what is wrong with it, or \"\". */",
            "    public static String rename(String name) {",
            "        String who = clean(name);",
            "        if (who.isEmpty() || who.length() > 120) return \"name\";",
            "        LynDb.table(\"users\").where(\"id\", id()).update(Collections.<String, Object>singletonMap(\"name\", who));",
            "        return \"\";",
            "    }",
            "",
            "    /** Another password: every session of the account ends. */",
            "    public static String changePassword(String current, String password) {",
            "        Map<String, Object> row = LynAuth.accountRow(id());",
            "        if (row == null || current == null || !LynAuth.verifyPassword(current, String.valueOf(row.get(\"password\")))) return \"current\";",
            "        if (password == null || password.length() < LEAST_PASSWORD || password.length() > 1000) return \"password\";",
            "        LynDb.table(\"users\").where(\"id\", id()).update(Collections.<String, Object>singletonMap(\"password\", LynAuth.hashPassword(password)));",
            "        LynAuth.revokeUserTokens(id(), 7 * 86400L);",
            "        return \"\";",
            "    }",
            "",
            "    /** The session with the account as it is now. */",
            "    public static LynResponse renew(LynResponse res, LynRequest req) {",
            "        Map<String, Object> user = LynAuth.account(id(), null);",
            "        return user == null ? LynAuth.endSession(res, req) : session(res, user, req);",
            "    }") + "\n" : "",
            "    private static String clean(String s) { return s == null ? \"\" : s.trim(); }",
            "",
            "    /** An address with one more value: with(\"/login\", \"next\", \"/a b\"). */",
            "    public static String with(String address, String key, String value) {",
            "        if (value == null || value.isEmpty()) return address;",
            "        try {",
            "            return address + (address.contains(\"?\") ? \"&\" : \"?\") + key + \"=\" + java.net.URLEncoder.encode(value, \"UTF-8\");",
            "        } catch (java.io.UnsupportedEncodingException e) {",
            "            throw new IllegalStateException(e);",
            "        }",
            "    }",
            "}"));

        List<String> endpoints = new ArrayList<>(Arrays.asList(
            "/** The forms of the pages login and register are sent here. A visitor has ten tries a minute. */",
            "@RateLimit(max = 10, per = 60)",
            "@Route(value = \"/login\", methods = {\"POST\"})",
            "public LynResponse signIn(LynRequest req, String email = \"\", String password = \"\", String next = \"\") {",
            "    LynResponse in = Accounts.signIn(email, password, next, req);",
            "    return in != null ? in : LynResponse.redirect(Accounts.with(\"/login?problem=wrong\", \"next\", next), 303);",
            "}",
            "",
            "@RateLimit(max = 10, per = 60)",
            "@Route(value = \"/register\", methods = {\"POST\"})",
            "public LynResponse signUp(LynRequest req, String name = \"\", String email = \"\", String password = \"\") {",
            "    String problem = Accounts.create(name, email, password);",
            "    return problem.isEmpty() ? Accounts.signIn(email, password, \"\", req) : LynResponse.redirect(\"/register?problem=\" + problem, 303);",
            "}",
            "",
            "@Route(value = \"/logout\", methods = {\"POST\"})",
            "public LynResponse signOut(LynRequest req) { return LynAuth.endSession(LynResponse.redirect(\"/\", 303), req); }"));
        if (saas) Collections.addAll(endpoints,
            "",
            "@Auth",
            "@RateLimit(max = 20, per = 60)",
            "@Route(value = \"/settings/name\", methods = {\"POST\"})",
            "public LynResponse saveName(LynRequest req, String name = \"\") {",
            "    String problem = Accounts.rename(name);",
            "    return problem.isEmpty() ? Accounts.renew(LynResponse.redirect(\"/settings?saved=1\", 303), req) : LynResponse.redirect(\"/settings?problem=\" + problem, 303);",
            "}",
            "",
            "@Auth",
            "@RateLimit(max = 10, per = 60)",
            "@Route(value = \"/settings/password\", methods = {\"POST\"})",
            "public LynResponse savePassword(LynRequest req, String current = \"\", String password = \"\") {",
            "    String problem = Accounts.changePassword(current, password);",
            "    return problem.isEmpty() ? Accounts.renew(LynResponse.redirect(\"/settings?saved=1\", 303), req) : LynResponse.redirect(\"/settings?problem=\" + problem, 303);",
            "}");
        files.put("ui/api/account." + ext, String.join("\n", endpoints) + "\n");

        files.put("ui/pages/login." + ext, lines(
            "public LynNode Login() {",
            title("Sign in", name),
            "    if (LynAuth.check()) Page.redirect(\"/dashboard\");",
            "    String problem = Accounts.problem(Page.query(\"problem\"));",
            "",
            "    return (",
            "        <section>",
            "            <h1>Sign in</h1>",
            "            {problem.isEmpty() ? null : <p class=\"error\" role=\"alert\">{problem}</p>}",
            "            <form class=\"form\" method=\"post\" action=\"/login\">",
            "                <input type=\"hidden\" name=\"next\" value={Page.query(\"next\", \"\")} />",
            "                <label>Email<input type=\"email\" name=\"email\" autocomplete=\"email\" required /></label>",
            "                <label>Password<input type=\"password\" name=\"password\" autocomplete=\"current-password\" required /></label>",
            "                <button>Sign in</button>",
            "            </form>",
            "            <p>No account yet? <a href=\"/register\">Create one</a></p>",
            "        </section>",
            "    );",
            "}"));
        files.put("ui/pages/register." + ext, lines(
            "public LynNode Register() {",
            title("Create an account", name),
            "    if (LynAuth.check()) Page.redirect(\"/dashboard\");",
            "    String problem = Accounts.problem(Page.query(\"problem\"));",
            "",
            "    return (",
            "        <section>",
            "            <h1>Create an account</h1>",
            "            {problem.isEmpty() ? null : <p class=\"error\" role=\"alert\">{problem}</p>}",
            "            <form class=\"form\" method=\"post\" action=\"/register\">",
            "                <label>Name<input name=\"name\" autocomplete=\"name\" maxlength=\"120\" required /></label>",
            "                <label>Email<input type=\"email\" name=\"email\" autocomplete=\"email\" required /></label>",
            "                <label>Password<input type=\"password\" name=\"password\" autocomplete=\"new-password\" minlength=\"8\" required /></label>",
            "                <button>Create account</button>",
            "            </form>",
            "            <p>Have an account? <a href=\"/login\">Sign in</a></p>",
            "        </section>",
            "    );",
            "}"));
        files.put("ui/pages/dashboard." + ext, lines(
            "/** For people who are signed in: @Auth sends everybody else to /login. */",
            "@Auth",
            "public LynNode Dashboard() {",
            title("Dashboard", name),
            "    String who = str(get(LynAuth.user(), \"name\"));",
            saas ? "    int projects = LynDb.table(\"projects\").where(\"user_id\", Accounts.id()).count();\n" : "",
            "    return (",
            "        <section>",
            "            <h1>Hello, {who}</h1>",
            "            <p>You are signed in as {get(LynAuth.user(), \"email\")}.</p>",
            saas ? "            <p>You have {projects} {projects == 1 ? \"project\" : \"projects\"}. <a href=\"/projects\">See them</a></p>"
                 : "            <p>This page is <code>ui/pages/dashboard." + ext + "</code>.</p>",
            "        </section>",
            "    );",
            "}"));
        files.put("database/migrations/M2026_01_01_000001_create_users.java", migration("M2026_01_01_000001_create_users", "users",
            "            t.id();",
            "            t.string(\"name\", 120);",
            "            t.string(\"email\", 254).unique();",
            "            t.string(\"password\");",
            "            t.string(\"role\", 40).defaultTo(\"user\"); // \"admin\" opens the pages with @Auth(\"admin\")",
            "            t.timestamps();"));
        if (!saas) return;
        files.put("database/migrations/M2026_01_01_000002_create_projects.java", migration("M2026_01_01_000002_create_projects", "projects",
            "            t.id();",
            "            t.foreignId(\"user_id\").references(\"users\").onDelete(\"cascade\");",
            "            t.string(\"name\", 120);",
            "            t.timestamps();",
            "            t.index(\"user_id\");"));
        files.put("ui/pages/projects." + ext, lines(
            "/** Only one's own: every question to the table names the owner, who is the one signed in and never a value from the browser. */",
            "@Auth",
            "public List<Map<String, Object>> myProjects() {",
            "    return LynDb.table(\"projects\").where(\"user_id\", Accounts.id()).select(\"id\", \"name\").orderBy(\"id\", \"DESC\").get();",
            "}",
            "",
            "@Auth",
            "@RateLimit(max = 60, per = 60)",
            "public List<Map<String, Object>> addProject(String name) {",
            "    Map<String, Object> clean = validate(mapOf(\"name\", trim(name)), stringMap(\"name\", \"required|max:120\"));",
            "    LynDb.table(\"projects\").insert(mapOf(\"user_id\", Accounts.id(), \"name\", clean.get(\"name\")));",
            "    return myProjects();",
            "}",
            "",
            "@Auth",
            "@RateLimit(max = 60, per = 60)",
            "public List<Map<String, Object>> deleteProject(long id) {",
            "    int gone = LynDb.table(\"projects\").where(\"id\", id).where(\"user_id\", Accounts.id()).deleteCount();",
            "    if (gone == 0) throw new LynErrors.HttpError(\"This project is gone\", 404);",
            "    return myProjects();",
            "}",
            "",
            "@Auth",
            "public LynNode Projects() {",
            title("Projects", name),
            "    List<Map<String, Object>> projects = state(myProjects());",
            "    String name = state(\"\");",
            "    String error = state(\"\");",
            "",
            "    return (",
            "        <section>",
            "            <h1>Projects</h1>",
            "            {error.isEmpty() ? null : <p class=\"error\" role=\"alert\">{error}</p>}",
            "            <p>",
            "                <input value={name} placeholder=\"A new project\" aria-label=\"A new project\" onInput={e -> { name = e.target.value; }} />",
            "                {\" \"}<button onClick={() -> { try { projects = addProject(name); name = \"\"; error = \"\"; } catch (Exception e) { error = e.getMessage(); } }}>Add</button>",
            "            </p>",
            "            {size(projects) == 0 ? <p>No projects yet.</p> : null}",
            "            <ul class=\"rows\">",
            "                {map(projects, p -> (",
            "                    <li key={get(p, \"id\")}>",
            "                        <span>{get(p, \"name\")}</span>",
            "                        <button onClick={() -> { try { projects = deleteProject(get(p, \"id\")); error = \"\"; } catch (Exception e) { error = e.getMessage(); } }}>Delete</button>",
            "                    </li>",
            "                ))}",
            "            </ul>",
            "        </section>",
            "    );",
            "}"));
        files.put("ui/pages/settings." + ext, lines(
            "@Auth",
            "public LynNode Settings() {",
            title("Settings", name),
            "    String problem = Accounts.problem(Page.query(\"problem\"));",
            "",
            "    return (",
            "        <section>",
            "            <h1>Settings</h1>",
            "            {problem.isEmpty() ? null : <p class=\"error\" role=\"alert\">{problem}</p>}",
            "            {Page.query(\"saved\") == null ? null : <p class=\"saved\" role=\"status\">Saved.</p>}",
            "            <form class=\"form\" method=\"post\" action=\"/settings/name\">",
            "                <label>Name<input name=\"name\" value={str(get(LynAuth.user(), \"name\"))} maxlength=\"120\" required /></label>",
            "                <button>Save</button>",
            "            </form>",
            "            <h2>Password</h2>",
            "            <form class=\"form\" method=\"post\" action=\"/settings/password\">",
            "                <label>Current password<input type=\"password\" name=\"current\" autocomplete=\"current-password\" required /></label>",
            "                <label>New password<input type=\"password\" name=\"password\" autocomplete=\"new-password\" minlength=\"8\" required /></label>",
            "                <button>Change password</button>",
            "            </form>",
            "        </section>",
            "    );",
            "}"));
    }

    private static String migration(String cls, String table, String... columns) {
        return lines(
            "package dev.lyn.compiled;",
            "",
            "import dev.lyn.db.LynDb;",
            "",
            "public final class " + cls + " implements LynDb.Migration {",
            "    @Override",
            "    public void up(LynDb.Conn db) {",
            "        LynDb.Schema.create(db, \"" + table + "\", t -> {",
            String.join("\n", columns),
            "        });",
            "    }",
            "",
            "    @Override",
            "    public void down(LynDb.Conn db) {",
            "        LynDb.Schema.drop(db, \"" + table + "\");",
            "    }",
            "}");
    }
}
