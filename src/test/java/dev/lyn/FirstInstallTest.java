package dev.lyn;

import dev.lyn.auth.LynAuth;
import dev.lyn.cli.LynCli;
import dev.lyn.db.LynDb;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;
import dev.lyn.schedule.LynSchedule;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static dev.lyn.TestKit.*;

/** The first minutes with Lyn: what the commands print can be typed as it is, every starter is usable, and a mistake is one line. */
public final class FirstInstallTest {
    public static void main(String[] args) throws Exception { System.out.println("FirstInstallTest PASSED (" + runAll() + " assertions)!"); }

    public static int runAll() throws Exception {
        return TestKit.run(FirstInstallTest::printedSteps, FirstInstallTest::launcher, FirstInstallTest::withoutLocale, FirstInstallTest::starters, FirstInstallTest::accounts, FirstInstallTest::ownProjectsOnly, FirstInstallTest::settings,
            FirstInstallTest::crudPages, FirstInstallTest::crudWithoutSignIn, FirstInstallTest::studiosCrud, FirstInstallTest::fields, FirstInstallTest::unknownWords, FirstInstallTest::noApp, FirstInstallTest::fullFolder,
            FirstInstallTest::migrationNames, FirstInstallTest::migrations, FirstInstallTest::lists, FirstInstallTest::withoutSqlite, FirstInstallTest::production, FirstInstallTest::compileErrors,
            FirstInstallTest::guide, FirstInstallTest::titles, FirstInstallTest::loginPath, FirstInstallTest::build);
    }

    private static final class Ran {
        final int code;
        final String out, err;
        Ran(int code, String out, String err) { this.code = code; this.out = out; this.err = err; }
        @Override public String toString() { return code + ": " + out + err; }
    }

    private static Ran cli(Object... args) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        String[] words = new String[args.length];
        for (int i = 0; i < args.length; i++) words[i] = String.valueOf(args[i]);
        int code = LynCli.run(words, new PrintStream(out, true, "UTF-8"), new PrintStream(err, true, "UTF-8"));
        return new Ran(code, out.toString("UTF-8"), err.toString("UTF-8"));
    }

    private static Ran done(Object... args) throws Exception { Ran r = cli(args); eq(0, r.code, Arrays.toString(args) + " succeeds: " + r); return r; }

    /** Fails with one line that says {@code part}. */
    private static void refused(String part, Object... args) throws Exception {
        Ran r = cli(args);
        eq(1, r.code, Arrays.toString(args) + " fails: " + r);
        has(r.err, part, Arrays.toString(args));
        eq(1, r.err.trim().split("\n").length, "one line: " + r.err);
    }

    private static List<String> filesOf(Path dir) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) { return s.filter(Files::isRegularFile).map(p -> dir.relativize(p).toString().replace('\\', '/')).sorted().collect(Collectors.toList()); }
    }

    private static Path made(String... options) throws Exception {
        Path dir = folder().resolve("my-shop");
        List<Object> args = new ArrayList<>(Arrays.asList((Object) "new", dir));
        args.addAll(Arrays.asList(options));
        done(args.toArray());
        return dir;
    }

    private static LynApp opened(Path dir) throws Exception {
        done("migrate", dir);
        reset();
        return open(dir);
    }

    private static final Path LAUNCHER = Paths.get("bin/lynj").toAbsolutePath().normalize();
    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    /** Runs a shell line and waits for its end. */
    private static Ran sh(Path in, String path, String line) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("sh", "-ec", line).directory(in.toFile());
        pb.environment().put("PATH", path);
        pb.environment().put("JAVA_HOME", System.getProperty("java.home").replaceFirst("/jre$", ""));
        File out = Files.createTempFile(folder(), "out", "").toFile(), err = Files.createTempFile(folder(), "err", "").toFile();
        Process p = pb.redirectOutput(out).redirectError(err).start();
        p.getOutputStream().close();
        if (!p.waitFor(180, TimeUnit.SECONDS)) { p.destroy(); throw new AssertionError(line + " doesn't end"); }
        return new Ran(p.exitValue(), Java8.readString(out.toPath()), Java8.readString(err.toPath()));
    }

    /** Starts a shell line that serves, waits for the address and returns what it said until then. */
    private static String serving(Path in, String path, String line, String url, Map<String, String> env) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("sh", "-c", "exec " + line).directory(in.toFile()).redirectErrorStream(true);
        pb.environment().put("PATH", path);
        pb.environment().put("JAVA_HOME", System.getProperty("java.home").replaceFirst("/jre$", ""));
        pb.environment().putAll(env);
        File said = Files.createTempFile(folder(), "serve", "").toFile();
        Process p = pb.redirectOutput(said).start();
        try {
            for (int i = 0; i < 600; i++) {
                if (!p.isAlive()) throw new AssertionError(line + " ended: " + Java8.readString(said.toPath()));
                try {
                    int status = Java8.httpRequest("GET", url, Collections.<String, String>emptyMap(), null, 2000, 1 << 20).status;
                    eq(200, status, url);
                    return Java8.readString(said.toPath());
                } catch (IOException | RuntimeException notYet) { Thread.sleep(100); }
            }
            throw new AssertionError(line + " doesn't answer: " + Java8.readString(said.toPath()));
        } finally {
            p.destroy();
            p.waitFor();
        }
    }

    private static List<String> steps(String printed) {
        List<String> out = new ArrayList<>();
        for (String l : printed.split("\n")) if (l.startsWith("  ") && !l.startsWith("   ")) out.add(l.trim());
        return out;
    }

    // ---------------------------------------------------------------------------------------------

    /** What new prints, typed as it is in a shell, ends in an app that answers: by a link on the PATH, and by its whole path. */
    private static void printedSteps() throws Exception {
        if (!POSIX) return;
        Path home = folder(), bin = home.resolve("a bin");
        Files.createDirectories(bin);
        Files.createSymbolicLink(bin.resolve("lynj"), LAUNCHER);
        String plain = System.getenv("PATH"), withLink = bin + File.pathSeparator + plain;
        for (String[] c : new String[][] { { withLink, "lynj new 'my shop'", "lynj" }, { plain, "'" + bin + "/lynj' new it --saas", null }, { withLink, "lynj new small --minimal", "lynj" } }) {
            Ran made = sh(home, c[0], c[1]);
            eq(0, made.code, c[1] + ": " + made);
            List<String> steps = steps(made.out);
            String serve = steps.remove(steps.size() - 1);
            ok(steps.get(0).startsWith("cd ") && serve.endsWith(" serve"), "cd first, serve last: " + made.out);
            eq(c[1].contains("--minimal") ? 1 : 2, steps.size(), "migrate only where there are tables: " + made.out);
            if (c[2] != null) eq("lynj serve", serve, "the plain name when it is on the PATH");
            else ok(serve.startsWith("/") || serve.startsWith("'/"), "its whole path when it isn't: " + serve);
            Ran ran = sh(home, c[0], String.join("\n", steps));
            eq(0, ran.code, steps + ": " + ran);
            int port = freePort();
            serving(home, c[0], "sh -c '" + steps.get(0).replace("'", "'\\''") + " && exec " + serve.replace("'", "'\\''") + " --port=" + port + "'", "http://127.0.0.1:" + port + "/", new HashMap<>());
        }
        try (Stream<Path> s = Files.list(home)) {
            eq("[a bin, it, my shop, small]", s.map(p -> p.getFileName().toString()).sorted().collect(Collectors.toList()).toString(), "nothing else is left in the folder");
        }
    }

    /** A service has no locale: files with letters of other languages in their names are served all the same. */
    private static void withoutLocale() throws Exception {
        if (!POSIX) return;
        Path dir = project("lyn.json", "{}", "ui/pages/index.lynj", "public LynNode Index() { return (<h1>Grüße</h1>); }");
        Files.createDirectories(dir.resolve("public"));
        try {
            Files.write(dir.resolve("public").resolve("grüße.txt"), "ok".getBytes(StandardCharsets.UTF_8));
        } catch (java.nio.file.InvalidPathException e) { return; } // these tests themselves run without one
        for (String name : new String[] { "LC_ALL", "LANG" }) {
            Map<String, String> env = new HashMap<>();
            for (String n : new String[] { "LC_ALL", "LC_CTYPE", "LANG" }) env.put(n, "");
            env.put(name, "C");
            int port = freePort();
            serving(dir, System.getenv("PATH"), "'" + LAUNCHER + "' serve --port=" + port, "http://127.0.0.1:" + port + "/gr%C3%BC%C3%9Fe.txt", env);
        }
    }

    private static void launcher() throws Exception {
        if (!POSIX) return;
        Path dir = folder();
        Files.createSymbolicLink(dir.resolve("one"), LAUNCHER);
        Files.createSymbolicLink(dir.resolve("lynj"), Paths.get("one")); // a link to a link, from its own folder
        Ran r = sh(folder(), System.getenv("PATH"), "'" + dir + "/lynj' version");
        ok(r.code == 0 && r.out.startsWith("lyn-java " + LynConfig.VERSION), "by a link: " + r);
        eq("", r.err.replaceAll("Building lynj .*\n", ""), "no warnings of the compiler");
        // Without a JDK: one sentence with the line to copy
        Path tools = folder();
        for (String t : new String[] { "dirname", "readlink", "find", "grep" }) {
            for (String d : new String[] { "/usr/bin", "/bin" }) if (Files.exists(Paths.get(d, t)) && !Files.exists(tools.resolve(t))) Files.createSymbolicLink(tools.resolve(t), Paths.get(d, t));
        }
        if (Files.exists(Paths.get("/opt/homebrew/opt/openjdk@17/bin/java"))) return; // the launcher finds that one
        ProcessBuilder pb = new ProcessBuilder("/bin/sh", LAUNCHER.toString(), "version").redirectErrorStream(true);
        pb.environment().remove("JAVA_HOME");
        pb.environment().put("PATH", tools.toString());
        Process p = pb.start();
        String said = new String(Java8.readAllBytes(p.getInputStream()), StandardCharsets.UTF_8);
        eq(1, p.waitFor(), said);
        has(said, "sudo apt install default-jdk-headless", "names what is missing");
    }

    private static void starters() throws Exception {
        String[][] presets = { { "", "10" }, { "--minimal", "4" }, { "--api", "1" }, { "--saas", "12" } };
        for (String[] c : presets) {
            Path dir = c[0].isEmpty() ? made() : made(c[0]);
            if (POSIX) eq("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve(".env"))), c[0] + ": only its owner reads .env");
            List<String> ignored = Arrays.asList(Java8.readString(dir.resolve(".gitignore")).split("\n"));
            for (String line : new String[] { ".env", ".lyn-cache/", ".lyn-queue/", "build/", "dist/", "database/*.sqlite", "database/*.sqlite-*" }) ok(ignored.contains(line), c[0] + ": .gitignore has " + line);
            Ran check = done("check", dir);
            reset();
            LynApp app = opened(dir);
            boolean api = c[0].equals("--api");
            eq(200, get(app, api ? "/api/ping" : "/").status, c[0]);
            if (!api) has(get(app, "/").body(), "My Shop", c[0] + ": the app's name");
            boolean accounts = c[0].isEmpty() || c[0].equals("--saas");
            for (String page : new String[] { "/login", "/register" }) eq(accounts ? 200 : 404, get(app, page).status, c[0] + " " + page);
            for (String page : new String[] { "/dashboard", "/projects", "/settings" }) {
                boolean there = page.equals("/dashboard") ? accounts : c[0].equals("--saas");
                LynResponse res = get(app, page);
                eq(there ? 302 : 404, res.status, c[0] + " " + page + " without a sign-in");
                if (there) eq("/login?next=" + page.replace("/", "%2F"), res.headers.get("Location"), page);
            }
            has(check.out, "compiled cleanly", c[0]);
            if (api) {
                eq(422, send(app, "10.0.0.1", "/api/hello", map("name", "")).status, "checked input");
                has(send(app, "10.0.0.1", "/api/hello", map("name", "Ada")).body(), "\"hello\":\"Ada\"", "/api/hello");
            }
            reset();
        }
        refused("one kind of app", "new", folder().resolve("x"), "--api", "--saas");
    }

    private static final String VISITOR = "10.1.1.";
    private static int visitors = 0;

    /** The session cookie of a new account. */
    private static String signedUp(LynApp app, String name) {
        LynResponse res = send(app, VISITOR + ++visitors, "/register", map("name", name, "email", name + "@Example.com ", "password", "password-" + name));
        eq("303 /dashboard", res.status + " " + res.headers.get("Location"), "sign up " + name);
        return cookie(res);
    }

    private static String cookie(LynResponse res) { return res.headers.get("Set-Cookie").split(";")[0]; }

    private static String to(LynResponse res) { return res.status + " " + res.headers.get("Location"); }

    private static void accounts() throws Exception {
        LynApp app = opened(made());
        for (Object[] c : new Object[][] { { "", "a@b.co", "password1", "name" }, { "Ann", "ann", "password1", "email" }, { "Ann", "a@b.co", "short", "password" }, { "Ann", "a@b.co", null, "password" } }) {
            eq("303 /register?problem=" + c[3], to(send(app, VISITOR + ++visitors, "/register", map("name", c[0], "email", c[1], "password", c[2]))), Arrays.toString(c));
        }
        eq(0, LynDb.table("users").count(), "none of them made an account");
        String ann = signedUp(app, "ann");
        Map<String, Object> row = LynDb.table("users").first();
        eq("ann@example.com", row.get("email"), "the address is kept in lower case");
        eq("user", row.get("role"), "nobody becomes an admin by signing up");
        ok(String.valueOf(row.get("password")).startsWith("pbkdf2") && LynAuth.verifyPassword("password-ann", String.valueOf(row.get("password"))), "a hash, not the password: " + row.get("password"));
        has(get(app, "/dashboard", "Cookie", ann).body(), "Hello, ann", "the dashboard");
        has(get(app, "/", "Cookie", ann).body(), "Sign out", "the menu");
        eq(302, get(app, "/login", "Cookie", ann).status, "who is signed in has no need of the form");
        eq("303 /register?problem=taken", to(send(app, VISITOR + ++visitors, "/register", map("name", "x", "email", "ANN@example.com", "password", "password1"))), "one account for an address");
        has(get(app, "/register?problem=taken").body(), "can&#39;t be used", "the page says it");
        // Extra values of a form don't reach the table
        send(app, VISITOR + ++visitors, "/register", map("name", "eve", "email", "eve@example.com", "password", "password1", "role", "admin", "id", 1));
        eq("user", LynDb.table("users").where("email", "eve@example.com").first().get("role"), "a role in the form means nothing");

        eq("303 /login?problem=wrong&next=%2Fdashboard", to(send(app, VISITOR + ++visitors, "/login", map("email", "ann@example.com", "password", "wrong", "next", "/dashboard"))), "a wrong password");
        eq("303 /login?problem=wrong", to(send(app, VISITOR + ++visitors, "/login", map("email", "nobody@example.com", "password", "wrong"))), "an unknown address looks the same");
        eq("303 /projects?x=1", to(send(app, VISITOR + ++visitors, "/login", map("email", " Ann@example.com", "password", "password-ann", "next", "/projects?x=1"))), "goes on where the visitor wanted to");
        for (String away : new String[] { "https://evil.example", "//evil.example", "/\\evil.example", "javascript:alert(1)" }) {
            eq("303 /dashboard", to(send(app, VISITOR + ++visitors, "/login", map("email", "ann@example.com", "password", "password-ann", "next", away))), "never to " + away);
        }
        String page = get(app, "/login?next=%22%3E%3Cscript%3E&problem=%3Cb%3E").body();
        ok(!page.contains("\"><script>") && !page.contains("<b>"), "what the address says is only text");

        int refused = 0;
        for (int i = 0; i < 12; i++) if (send(app, "10.9.9.9", "/login", map("email", "ann@example.com", "password", "wrong")).status == 429) refused++;
        eq(2, refused, "ten tries a minute");
        eq(403, send(app, VISITOR + ++visitors, "/login", map("email", "ann@example.com", "password", "password-ann"), "Sec-Fetch-Site", "cross-site").status, "another site can't sign a visitor in");

        LynResponse out = send(app, VISITOR + ++visitors, "/logout", map(), "Cookie", ann);
        eq("303 /", to(out), "sign out");
        eq(302, get(app, "/dashboard", "Cookie", ann).status, "a copy of the old cookie is worth nothing");
    }

    private static LynResponse rpc(LynApp app, String cookie, String fn, Object... args) {
        List<String> h = new ArrayList<>(Arrays.asList("X-Lyn-Rpc", "1"));
        if (cookie != null) Collections.addAll(h, "Cookie", cookie);
        return send(app, VISITOR + "1", "/_lyn/rpc", map("fn", fn, "args", Arrays.asList(args)), h.toArray(new String[0]));
    }

    private static void ownProjectsOnly() throws Exception {
        LynApp app = opened(made("--saas"));
        String ann = signedUp(app, "ann"), bob = signedUp(app, "bob");
        has(rpc(app, ann, "addProject", "Ann's plan").body(), "Ann's plan", "a project");
        eq(422, rpc(app, ann, "addProject", " ").status, "it needs a name");
        for (Object[] call : new Object[][] { { "addProject", "x" }, { "deleteProject", 1 } }) {
            eq(401, rpc(app, null, (String) call[0], call[1]).status, call[0] + " without a sign-in");
        }
        eq(404, rpc(app, bob, "deleteProject", 1).status, "nobody deletes another's");
        hasNot(get(app, "/projects", "Cookie", bob).body(), "Ann", "or sees it");
        has(get(app, "/projects", "Cookie", ann).body(), "Ann", "one's own");
        has(get(app, "/dashboard", "Cookie", ann).body(), "project", "the dashboard counts them");
        eq(200, rpc(app, ann, "deleteProject", 1).status, "and deletes it");
        eq(0, LynDb.table("projects").count(), "it is gone");
    }

    private static void settings() throws Exception {
        LynApp app = opened(made("--saas"));
        String ann = signedUp(app, "ann"), bob = signedUp(app, "bob");
        for (String form : new String[] { "/settings/name", "/settings/password" }) eq(401, send(app, VISITOR + ++visitors, form, map("name", "x")).status, form + " without a sign-in");
        eq("303 /settings?problem=name", to(send(app, VISITOR + ++visitors, "/settings/name", map("name", " "), "Cookie", ann)), "a name");
        LynResponse named = send(app, VISITOR + ++visitors, "/settings/name", map("name", "Annie", "id", 2), "Cookie", ann);
        eq("303 /settings?saved=1", to(named), "another name");
        has(get(app, "/settings?saved=1", "Cookie", cookie(named)).body(), "Annie", "the page has it at once");
        eq("bob", LynDb.table("users").where("id", 2).first().get("name"), "only one's own");
        eq("303 /settings?problem=current", to(send(app, VISITOR + ++visitors, "/settings/password", map("current", "wrong", "password", "password2"), "Cookie", ann)), "the current password");
        eq("303 /settings?problem=password", to(send(app, VISITOR + ++visitors, "/settings/password", map("current", "password-ann", "password", "short"), "Cookie", ann)), "a short one");
        LynResponse changed = send(app, VISITOR + ++visitors, "/settings/password", map("current", "password-ann", "password", "password2"), "Cookie", ann);
        eq(302, get(app, "/dashboard", "Cookie", ann).status, "other sessions of the account end");
        eq(200, get(app, "/dashboard", "Cookie", cookie(changed)).status, "this one goes on");
        eq(200, get(app, "/dashboard", "Cookie", bob).status, "and everybody else's");
        LynDb.table("users").where("id", 1).delete();
        eq("303 /settings?saved=1", to(send(app, VISITOR + ++visitors, "/settings/name", map("name", "Ghost"), "Cookie", cookie(changed))), "an account that is gone");
    }

    // ---------------------------------------------------------------------------------------------

    /** make:crud ends in a page that works, for the people it names, by the way it names. */
    private static void crudPages() throws Exception {
        Path dir = made();
        done("migrate", dir);
        Ran product = done("make:crud", "Product", dir, "--fields=name:string,price:float");
        has(product.out, "People who are signed in can open it", "says who");
        has(product.out, "http://127.0.0.1:8080/register", "and how to be one");
        eq(2, steps(product.out.substring(product.out.indexOf("Next:"))).size(), "migrate and serve: " + product.out);
        reset();
        Ran users = done("make:crud", "User", "--dir=" + dir);
        hasNot(users.out, " migrate", "the table is there");
        has(users.out, "Admins can open it", "the accounts are for admins");
        reset();
        Ran open = done("ui:crud", "Note", "body:text", "stars:int:nullable", dir, "--public");
        has(open.out, "Everybody can open it. Careful", "--public says what it means");
        reset();
        LynApp app = opened(dir);
        String ann = signedUp(app, "ann");
        for (String page : new String[] { "/products", "/users" }) eq("302 /login?next=%2F" + page.substring(1), to(get(app, page)), page + " sends a guest to the sign-in");
        eq(200, get(app, "/notes").status, "/notes is for everybody");
        eq(200, get(app, "/products", "Cookie", ann).status, "who signed in opens it");
        eq(401, rpc(app, null, "saveProduct", map("name", "Tea", "price", 2)).status, "its functions ask too");
        eq(200, rpc(app, ann, "saveProduct", map("name", "Tea", "price", "2.5")).status, "a row");
        has(get(app, "/products", "Cookie", ann).body(), "Tea", "is on the page");
        for (String fn : new String[] { "saveUser", "deleteUser" }) eq(403, rpc(app, ann, fn, fn.equals("saveUser") ? map("name", "x") : (Object) 1).status, fn + " isn't for everybody who signed in");
        eq(403, get(app, "/users", "Cookie", ann).status, "nor is the page");
        // The way in, as it is printed
        Matcher sql = Pattern.compile("UPDATE users SET role = 'admin' WHERE email = 'you@example.com'").matcher(users.out);
        ok(sql.find(), "the statement: " + users.out);
        studioOk(app, "db/query", map("sql", sql.group().replace("you@example.com", "ann@example.com"), "allowWrite", true));
        String page = get(app, "/users", "Cookie", ann).body();
        has(page, "ann@example.com", "an admin sees the accounts, without a new sign-in");
        hasNot(page, "pbkdf2", "but no hash");
        LynDb.table("users").where("id", 1).update(Collections.<String, Object>singletonMap("role", "user"));
        eq(403, get(app, "/users", "Cookie", ann).status, "a role that was taken away is gone");
        refused("choose one", "make:crud", "Pen", dir, "--public", "--auth", "--fields=name");
    }

    private static void crudWithoutSignIn() throws Exception {
        Path dir = made("--minimal");
        Ran r = done("make:crud", "Book", dir, "--auth");
        has(r.out, "this app has no page /login", "says that nobody can open it yet");
        has(r.out, "--public --force", "and what to do");
        LynApp app = opened(dir);
        eq(401, get(app, "/books").status, "closed until then");
        done("make:crud", "Book", dir, "--public", "--force");
        reset();
        eq(200, get(open(dir), "/books").status, "and this opens it");
        // An app of its own kind: a page /login, no gate "admin" and no register page
        Path own = project("lyn.json", "{\"name\":\"Own\",\"database\":\"app.sqlite\",\"port\":9000}", "ui/pages/login.lynj", "public LynNode Login() { return (<p>in</p>); }");
        r = done("make:crud", "User", own, "--fields=name:string");
        has(r.out, "People with the permission admin can open it: sign in at http://127.0.0.1:9000/login", "another way in");
        has(r.out, "/_lyn/admin#rbac", "where to give it");
        reset();
        has(done("make:crud", "Pen", own, "--fields=name:string").out, "People who are signed in can open it: sign in at http://127.0.0.1:9000/login.", "a page for who is signed in");
    }

    private static void studiosCrud() throws Exception {
        Path dir = made();
        LynApp app = opened(dir);
        studioOk(app, "ui/crud", map("model", "User", "auth", false));
        has(Java8.readString(dir.resolve("ui/pages/users.lynj")), "@Auth(\"admin\")", "Studio leaves the accounts to admins, whatever its box says");
        studioOk(app, "ui/crud", map("model", "Book", "auth", true));
        String page = Java8.readString(dir.resolve("ui/pages/books.lynj"));
        ok(page.contains("@Auth\n") && !page.contains("@Auth(\"admin\")"), "a page for who is signed in");
    }

    private static void fields() throws Exception {
        Path dir = made("--minimal");
        List<String> before = filesOf(dir);
        for (String[] c : new String[][] { { "price:money", "unknown type \"money\": there are bool, boolean, email, float" }, { "a b:string", "needs a name of letters" }, { "1st", "needs a name of letters" },
            { "name:string:maybe", "can only end in :nullable" }, { "name:string:nullable:x", "can only end in :nullable" } }) refused(c[1], "make:crud", "Thing", dir, "--fields=" + c[0]);
        refused("Usage: lynj make:crud", "make:crud", "--fields=name");
        eq(before, filesOf(dir), "nothing is written");
        reset();
        done("make:crud", "Thing", dir, "--fields", "name:string,name:text, id:int ,note:text:nullable,", "--public");
        String migration = filesOf(dir).stream().filter(f -> f.endsWith("_create_things.java")).findFirst().get();
        String sql = Java8.readString(dir.resolve(migration));
        ok(sql.contains("t.string(\"name\");") && sql.contains("t.text(\"note\").nullable();") && !sql.contains("t.text(\"name\")"), sql);
    }

    // ---------------------------------------------------------------------------------------------

    private static void unknownWords() throws Exception {
        Path in = folder(), dir = in.resolve("x");
        refused("Unknown command sevre: there are new, serve, check", "sevre", dir);
        refused("Unknown command make:blog", "make:blog", "x");
        refused("Unknown option --blog for lynj new: there are --minimal, --api, --saas, --ext (see \"lynj help\")", "new", dir, "--blog");
        refused("Unknown option --blog=1", "new", dir, "--blog=1");
        refused("Unknown option --api=no", "new", dir, "--api=no");
        refused("--ext needs a value", "new", dir, "--ext");
        refused("new doesn't take \"shop\"", "new", dir, "shop");
        refused("Unknown option -x for lynj ui:list: it takes none", "ui:list", "-x");
        ok(!Files.exists(dir), "nothing is written");
        Path app = made("--minimal");
        for (String cmd : new String[] { "serve", "check", "build", "clear", "migrate", "migrate:rollback", "migrate:status", "list", "cache", "queue:work", "queue:failed", "schedule:list", "schedule:run", "schedule:work", "split:plan" }) {
            refused("Unknown option --nope for lynj " + cmd, cmd, app, "--nope");
        }
        refused("Unknown option --nope", "make:page", "about", "--dir=" + app, "--nope");
        refused("--format takes text, json or github, not xml", "check", app, "--format=xml");
        refused("--step takes a number", "migrate:rollback", app, "--step=many");
        refused("--connection needs a value", "migrate", app, "--connection");
        String help = done("help").out;
        for (String cmd : "new serve check build clear migrate migrate:rollback migrate:status make:page make:component make:migration make:crud ui:list ui:add schedule:list schedule:run queue:work queue:failed version".split(" ")) has(help, cmd, "help");
        eq(help, done("--help").out, "--help");
        has(done("serve", "--help").out, "Usage: lynj serve [dir]", "the help of one command");
        eq(done("version").out, done("--version").out, "version");
        done("routes", app);
    }

    private static void noApp() throws Exception {
        Path empty = folder();
        String said = "There is no lyn.json in " + empty + ": ";
        for (String cmd : new String[] { "serve", "dev", "check", "build", "migrate", "migrate:status", "migrate:rollback", "list", "cache", "queue:failed", "schedule:list", "split:plan" }) refused(said, cmd, empty);
        for (String kind : new String[] { "page", "component", "endpoint", "job", "middleware", "migration" }) refused(said, "make:" + kind, "about", "--dir", empty);
        refused(said, "make:crud", "Book", empty);
        refused(said, "ui:add", "DataTable", empty);
        refused("There is no lyn.json in " + empty.resolve("nowhere"), "check", empty.resolve("nowhere"));
        eq(0, filesOf(empty).size(), "nothing is made");
        ok(!Files.exists(empty.resolve("nowhere")), "no folder either");
        has(cli("check", empty).err, " new my-app makes an app", "says how to make one");
        // An app of the time before lyn.json is one
        done("check", project("ui/pages/index.lynj", "public LynNode Home() { return (<p>home</p>); }"));
        if (!POSIX) return;
        // Inside an app, its folders lead to it
        Path app = made("--minimal");
        Ran r = sh(app.resolve("ui/pages"), System.getenv("PATH"), "sh '" + LAUNCHER + "' make:page about && sh '" + LAUNCHER + "' check");
        ok(r.code == 0 && Files.exists(app.resolve("ui/pages/about.lynj")), "from a folder of the app: " + r);
        r = sh(empty, System.getenv("PATH"), "sh '" + LAUNCHER + "' check");
        ok(r.code == 1 && r.err.contains("There is no lyn.json in " + empty + " or above: "), "without a name, it looks above: " + r);
    }

    private static void fullFolder() throws Exception {
        Path dir = project("notes.txt", "mine");
        refused("There are files in " + dir + " already (notes.txt)", "new", dir);
        eq("[notes.txt]", filesOf(dir).toString(), "and stays as it is");
        refused("is a file, not a folder", "new", dir.resolve("notes.txt"));
        Path git = folder();
        Files.createDirectories(git.resolve(".git"));
        done("new", git, "--minimal");
        ok(Files.exists(git.resolve("lyn.json")), "an empty repository is fine");
    }

    private static void migrationNames() throws Exception {
        Path dir = made("--minimal"), folder = dir.resolve("database/migrations");
        for (String name : new String[] { "zebra", "apple" }) done("make:migration", "create_" + name, "--dir", dir);
        done("make:crud", "Mango", dir, "--fields=name");
        reset();
        LynApp app = open(dir);
        studioOk(app, "ui/crud", map("model", "Banana", "fields", "name:string"));
        List<String> names = filesOf(folder);
        names.remove(".gitkeep");
        eq("[zebra, apple, mangos, bananas]", names.stream().map(n -> n.replaceAll(".*_create_|\\.java", "")).collect(Collectors.toList()).toString(), "they run in the order they were made: " + names);
        for (String n : names) ok(n.matches("M\\d{4}_\\d\\d_\\d\\d_\\d{6}_create_\\w+\\.java"), n);
        // After one with a time to come, and after a name of an older lyn-java
        for (String[] c : new String[][] { { "M2099_12_31_235959_z.java", "M2100_01_01_000000_later" }, { "M20991231235958_z.java", "M2099_12_31_235959_later" }, { "M2099_99_99_999999_z.java", null } }) {
            Path other = folder();
            write(other, c[0], "");
            String next = dev.lyn.db.MigrationName.next(other, "later");
            ok(c[1] == null ? next.startsWith("M20") && !next.startsWith("M2099") : next.equals(c[1]), "after " + c[0] + ": " + next);
        }
    }

    private static void migrations() throws Exception {
        Path dir = made("--saas");
        String[] both = { "M2026_01_01_000001_create_users", "M2026_01_01_000002_create_projects" };
        has(done("migrate:status", dir).out, "pending  " + both[0], "before");
        eq("Migrated " + both[0] + "\nMigrated " + both[1] + "\n", done("migrate", dir).out, "migrate");
        eq("Rolled back " + both[1] + "\n", done("migrate:rollback", dir).out, "rollback");
        Ran status = done("migrate:status", dir);
        ok(status.out.contains("applied  " + both[0]) && status.out.contains("pending  " + both[1]), "it stays rolled back: " + status);
        done("migrate", dir);
        eq("Nothing to migrate\n", done("migrate", dir).out, "again");
    }

    private static void lists() throws Exception {
        Path dir = made("--minimal");
        eq("No scheduled tasks\n", done("schedule:list", dir).out, "none");
        eq("No failed jobs\n", done("queue:failed", dir).out, "none");
        reset();
        Path busy = project("lyn.json", "{\"name\":\"Busy\"}", "app/AppSetup.java", "package dev.lyn.compiled;\npublic final class AppSetup { public static void configure(dev.lyn.http.LynApp app) {\n"
            + "dev.lyn.schedule.LynSchedule.cron(\"report\", \"0 3 * * *\", () -> { });\ndev.lyn.schedule.LynSchedule.dailyAt(\"backup\", \"noon\", () -> { });\n"
            + "dev.lyn.queue.LynQueue.define(\"send\", 1, (p, j) -> { throw new IllegalStateException(\"no mail\"); }); } }");
        Ran[] tasks = { null };
        stderr(() -> tasks[0] = done("schedule:list", busy));
        ok(tasks[0].out.matches("(?s)0 3 \\* \\* \\*\\s+report  next \\d{4}-.*backup  never runs: .*"), "the tasks: " + tasks[0]);
        LynSchedule.reset();
        reset();
        Path queue = busy.resolve(".lyn-queue");
        stderr(() -> {
            open(busy);
            dev.lyn.queue.LynQueue.useDirectory(queue);
            dev.lyn.queue.LynQueue.dispatch("send", map());
            dev.lyn.queue.LynQueue.workOnce();
            reset();
            has(done("queue:failed", busy).out, "send  attempts 1  ", "the failed job");
            reset();
            has(done("queue:failed", busy, "--dir", queue).out, "no mail", "from the folder that is named");
        });
    }

    // ---------------------------------------------------------------------------------------------

    /** Lyn without the tests' own classes: they have something like a SQLite driver. */
    private static String classpath() {
        return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator)).filter(p -> !Files.exists(Paths.get(p, "org", "sqlite"))).collect(Collectors.joining(File.pathSeparator));
    }

    private static Ran java(Map<String, String> env, Object... args) throws Exception {
        List<String> cmd = new ArrayList<>(Arrays.asList(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"),
            "-cp", classpath(), LynCli.class.getName()));
        for (Object a : args) cmd.add(String.valueOf(a));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().putAll(env);
        File out = Files.createTempFile(folder(), "out", "").toFile(), err = Files.createTempFile(folder(), "err", "").toFile();
        Process p = pb.redirectOutput(out).redirectError(err).start();
        p.getOutputStream().close();
        if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroy(); throw new AssertionError(cmd + " doesn't end"); }
        return new Ran(p.exitValue(), Java8.readString(out.toPath()), Java8.readString(err.toPath()));
    }

    private static void withoutSqlite() throws Exception {
        Map<String, String> none = Collections.singletonMap("PATH", folder().toString());
        Path dir = folder().resolve("app");
        has(java(none, "new", dir).out, "sudo apt install sqlite3", "new says what the app needs");
        Ran r = java(none, "migrate", dir);
        eq(1, r.code, "migrate without sqlite3");
        eq(LynDb.SQLITE_MISSING, r.err.trim(), "names the program, not lyn.json");
        int port = freePort();
        List<String> cmd = new ArrayList<>(Arrays.asList(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-cp", classpath(), LynCli.class.getName(),
            "serve", dir.toString(), "--port=" + port));
        String line = cmd.stream().map(w -> "'" + w + "'").collect(Collectors.joining(" "));
        has(serving(dir, "/bin:" + none.get("PATH"), line, "http://127.0.0.1:" + port + "/", new HashMap<>()), Files.exists(Paths.get("/bin/sqlite3")) ? "" : "WARNING: SQLite needs the sqlite3 program", "serve warns");
    }

    private static void production() throws Exception {
        Path dir = made("--minimal");
        Java8.writeString(dir.resolve(".env"), "APP_NAME=Shop\n");
        int port = freePort();
        String line = "'" + Paths.get(System.getProperty("java.home"), "bin", "java") + "' -cp '" + classpath() + "' " + LynCli.class.getName() + " serve . --port=" + port;
        String said = serving(dir, System.getenv("PATH"), line, "http://127.0.0.1:" + port + "/", Collections.singletonMap("APP_ENV", "production"));
        has(said, "WARNING: neither APP_KEY nor LYN_APP_SECRET is set", "also by APP_ENV, not only by --prod");
        hasNot(said, "Studio:", "no Studio");
        port = freePort();
        hasNot(serving(dir, System.getenv("PATH"), line.replaceAll("--port=\\d+", "--port=" + port), "http://127.0.0.1:" + port + "/", new HashMap<>()), "APP_KEY nor", "development doesn't need it");
    }

    /** A typo while the app is served: the file, the line and what is wrong, without Java's stack trace or the class Lyn made. */
    private static void compileErrors() throws Exception {
        LynApp app = app("lyn.json", "{\"name\":\"Typo\"}", "ui/pages/index.lynj", "public LynNode Home() { return (<p>ok</p>); }");
        eq(200, get(app, "/").status, "before");
        write(app.config().root, "ui/pages/index.lynj", "public LynNode Home() {\n    int n = missing;\n    return (<p>{n}</p>);\n}\n");
        LynResponse[] res = { null };
        String said = stderr(() -> res[0] = get(app, "/"));
        eq(500, res[0].status, "the page");
        for (String text : new String[] { said, res[0].body() }) {
            has(text, "index.lynj:2", "where");
            has(text, "cannot find symbol", "what");
            hasNot(text, "dev.lyn.compiled", "no made-up class");
            hasNot(text, "\tat ", "no stack trace");
        }
        ok(said.split("\n").length <= 5, "a few lines: " + said);
    }

    /** The guide's first page, word by word, in the app new makes; and README and guide say the steps that new prints. */
    private static void guide() throws Exception {
        String guide = Java8.readString(Paths.get("docs/getting-started.md")), readme = Java8.readString(Paths.get("README.md"));
        for (String doc : new String[] { guide, readme }) {
            has(doc, "lynj new my-app\ncd my-app\nlynj migrate\nlynj serve\n", "the steps");
            has(doc, "sudo apt install git default-jdk-headless sqlite3", "what the machine needs");
        }
        Matcher code = Pattern.compile("Put this in `(ui/pages/hello\\.lynj)`.*?```java\n(.*?)```", Pattern.DOTALL).matcher(guide);
        ok(code.find(), "the first page is in the guide");
        Path dir = made();
        write(dir, code.group(1), code.group(2));
        done("check", dir);
        LynApp app = opened(dir);
        has(get(app, "/hello").body(), "<title>Hello</title>", "the page");
        has(rpc(app, null, "shout", " hi ").body(), "\"HI!\"", "its function");
        reset();
        done("make:crud", "Book", dir, "--fields=title:string,price:float"); // the guide's next step
        app = opened(dir);
        eq(200, get(app, "/books", "Cookie", signedUp(app, "ann")).status, "/books");
    }

    private static void titles() throws Exception {
        String page = "public LynNode Home() { return (<p>home</p>); }";
        has(get(app("lyn.json", "{\"name\":\"By lyn.json\"}", ".env", "APP_NAME=Env\n", "ui/pages/index.lynj", page), "/").body(), "<title>By lyn.json</title>", "the name");
        reset();
        has(get(app("lyn.json", "{}", ".env", "APP_NAME=\"By env\"\n", "ui/pages/index.lynj", page), "/").body(), "<title>By env</title>", "APP_NAME");
        reset();
        Path dir = folder().resolve("my-shop");
        write(dir, "ui/pages/index.lynj", page);
        has(get(open(dir), "/").body(), "<title>My Shop</title>", "the folder");
    }

    private static void loginPath() throws Exception {
        String secret = "@Auth\npublic LynNode Secret() { return (<p>secret</p>); }", login = "public LynNode Login() { return (<p>in</p>); }", any = "public LynNode Any(String slug) { return (<p>any</p>); }";
        eq(401, get(app("ui/pages/secret.lynj", secret), "/secret").status, "no sign-in page");
        eq(401, get(app("ui/pages/secret.lynj", secret, "ui/pages/[slug].lynj", any), "/secret").status, "a page for any address isn't one");
        eq("302 /login?next=%2Fsecret", to(get(app("ui/pages/secret.lynj", secret, "ui/pages/login.lynj", login), "/secret")), "the page /login");
        eq("302 /in?next=%2Fsecret", to(get(app("lyn.json", "{\"login_path\":\"/in\"}", "ui/pages/secret.lynj", secret, "ui/pages/login.lynj", login), "/secret")), "lyn.json's");
        eq(401, get(app("lyn.json", "{\"login_path\":\"\"}", "ui/pages/secret.lynj", secret, "ui/pages/login.lynj", login), "/secret").status, "switched off");
    }

    private static void build() throws Exception {
        Path dir = made("--minimal");
        Ran r = done("build", dir);
        ok(r.out.startsWith("Built 4 source files") && r.out.contains("serve --prod"), r.out);
        ok(Files.isDirectory(dir.resolve(".lyn-cache")), "the Java of the app");
        write(dir, "ui/pages/bad.lynj", "public LynNode Bad() { return (<p>{missing}</p>); }");
        r = cli("build", dir);
        ok(r.code == 1 && r.err.contains("bad.lynj:1") && r.out.isEmpty(), "errors end it: " + r);
        // The whole folder moved, its cache with it
        Files.delete(dir.resolve("ui/pages/bad.lynj"));
        Path moved = dir.resolveSibling("moved");
        Files.move(dir, moved);
        done("check", moved);
        eq(200, get(open(moved), "/").status, "works in its new place");
    }
}
