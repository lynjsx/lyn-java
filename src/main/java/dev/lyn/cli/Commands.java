package dev.lyn.cli;

import java.util.*;

/** The commands of {@code lynj} with the options each takes. Anything else is refused before a command does something. */
final class Commands {
    /** One command: how it is written, its options ("--port=" takes a value) and how many other words it takes at most. */
    static final class Command {
        final String name, usage;
        final List<String> options;
        final int words;
        Command(String name, String usage, int words, String... options) {
            this.name = name;
            this.usage = usage;
            this.words = words;
            this.options = Arrays.asList(options);
        }

        private String plain() {
            List<String> out = new ArrayList<>();
            for (String o : options) out.add(o.endsWith("=") ? o.substring(0, o.length() - 1) : o);
            return String.join(", ", out);
        }
    }

    private static final Map<String, Command> ALL = new LinkedHashMap<>();
    /** Other names that go on working. */
    private static final Map<String, String> ALSO = new HashMap<>();

    private static void add(String name, String usage, int words, String... options) { ALL.put(name, new Command(name, usage, words, options)); }

    static {
        add("new", "lynj new <app-name> [--minimal | --api | --saas] [--ext=ljava]", 1, "--minimal", "--api", "--saas", "--ext=");
        add("serve", "lynj serve [dir] [--port=8080] [--host=127.0.0.1] [--prod] [--service] [--no-worker] [--split[=svc=url,...]] [--split-port=9001]", 1,
            "--port=", "--host=", "--prod", "--service", "--no-worker", "--split", "--split-port=");
        add("check", "lynj check [dir] [--format=text|json|github]", 1, "--format=");
        add("build", "lynj build [dir]", 1);
        add("clear", "lynj clear [dir]", 1);
        add("migrate", "lynj migrate [dir] [--connection=default]", 1, "--connection=");
        add("migrate:rollback", "lynj migrate:rollback [dir] [--step=1] [--connection=default]", 1, "--connection=", "--step=");
        add("migrate:status", "lynj migrate:status [dir] [--connection=default]", 1, "--connection=");
        for (String[] kind : new String[][] { { "page", "users/[id]" }, { "component", "UserCard" }, { "endpoint", "reports" }, { "job", "SendReport" }, { "middleware", "Audit" }, { "migration", "create_notes" } }) {
            add("make:" + kind[0], "lynj make:" + kind[0] + " <name> [--dir=app-folder]   (as in " + kind[1] + ")", 1, "--dir=");
        }
        add("make:crud", "lynj make:crud <Model> [dir] [--fields=title:string,price:float,notes:text:nullable] [--virtual] [--auth | --public] [--force]", 99,
            "--fields=", "--virtual", "--auth", "--public", "--force", "--dir=");
        add("ui:list", "lynj ui:list", 0);
        add("ui:add", "lynj ui:add <Component>|--all [dir] [--force]   |   lynj ui:add owner/repo:path [dir] [--branch=main] [--force]", 2, "--all", "--force", "--branch=");
        add("ui:export", "lynj ui:export <file.lynj> [--out=path.lyn-ui.json] [--name=..] [--version=1.0.0] [--author=..] [--description=..] [--license=..] [--tags=a,b]", 1,
            "--out=", "--name=", "--version=", "--author=", "--description=", "--license=", "--tags=");
        add("ui:install", "lynj ui:install <bundle.lyn-ui.json> [dir] [--force]", 2, "--force");
        add("schedule:list", "lynj schedule:list [dir]", 1);
        add("schedule:run", "lynj schedule:run [dir]", 1, "--studio=");
        add("schedule:work", "lynj schedule:work [dir]", 1);
        add("queue:work", "lynj queue:work [dir] [--dir=.lyn-queue] [--once] [--sleep=500]", 1, "--dir=", "--once", "--sleep=");
        add("queue:failed", "lynj queue:failed [dir] [--dir=.lyn-queue]", 1, "--dir=");
        add("list", "lynj list [dir] [--json]", 1, "--json");
        add("compile", "lynj compile <file.lynj> [--js]", 1, "--js");
        add("cache", "lynj cache [dir]", 1);
        add("split:plan", "lynj split:plan [dir] [--json]", 1, "--json");
        add("lsp", "lynj lsp", 0, "--stdio");
        add("version", "lynj version", 0);
        add("help", "lynj help", 1);
        ALSO.put("dev", "serve");
        ALSO.put("routes", "list");
        ALSO.put("ui:crud", "make:crud");
        ALSO.put("-h", "help");
        ALSO.put("--help", "help");
        ALSO.put("-v", "version");
        ALSO.put("--version", "version");
    }

    private Commands() {}

    /** The command with this name, an old one included; null when there is none. */
    static Command find(String name) { return ALL.get(ALSO.containsKey(name) ? ALSO.get(name) : name); }

    static String unknown(String name) {
        return "Unknown command " + name + ": there are " + String.join(", ", ALL.keySet()) + " (see \"lynj help\")";
    }

    /** One line that says which word the command doesn't take; null when it takes them all. */
    static String problem(Command c, String[] args) {
        int words = 0;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("-") || a.equals("-")) {
                if (++words > c.words) return c.name + " doesn't take \"" + a + "\". Usage: " + c.usage;
                continue;
            }
            int eq = a.indexOf('=');
            String name = eq < 0 ? a : a.substring(0, eq);
            boolean valued = c.options.contains(name + "="), plain = c.options.contains(name);
            boolean optional = name.equals("--split"); // --split, --split svc=url and --split=svc=url
            if (!valued && !plain || (plain && eq >= 0 && !optional)) {
                return "Unknown option " + a + " for lynj " + c.name + ": " + (c.options.isEmpty() ? "it takes none" : "there are " + c.plain()) + " (see \"lynj help\")";
            }
            if (valued && eq < 0 && ++i >= args.length) return name + " needs a value, as in " + name + "=... Usage: " + c.usage;
            if (optional && eq < 0 && i + 1 < args.length && isService(args[i + 1])) i++;
        }
        return null;
    }

    /** What follows --split: names of services, not the app's folder. */
    static boolean isService(String word) { return !word.startsWith("-") && (word.contains("=") || !java.nio.file.Files.isDirectory(java.nio.file.Paths.get(word))); }

    /** Every "--port 8080" as "--port=8080". */
    static String[] joined(Command c, String[] args) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            boolean value = args[i].startsWith("-") && args[i].indexOf('=') < 0 && c.options.contains(args[i] + "=");
            out.add(value ? args[i] + "=" + args[++i] : args[i]);
        }
        return out.toArray(new String[0]);
    }
}
