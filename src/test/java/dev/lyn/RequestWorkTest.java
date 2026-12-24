package dev.lyn;

import dev.lyn.db.LynDb;
import dev.lyn.http.LynApp;
import dev.lyn.http.LynRequest;
import dev.lyn.http.LynResponse;
import dev.lyn.json.LynJson;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.nio.file.spi.FileSystemProvider;
import java.util.*;

import static dev.lyn.TestKit.*;

/** What a request costs that needs no database, session or permission: no query, and one look at the disk for a page. */
public final class RequestWorkTest {
    private RequestWorkTest() {}

    public static int runAll() throws Exception { return run(RequestWorkTest::production); }

    private static void production() throws Exception {
        LynApp app = app(".env", "APP_ENV=production\nAPP_KEY=0123456789abcdef0123456789abcdef\n", "public/a.txt", "a file",
            "ui/pages/plain.lynj", "public LynNode Plain() { return (<h1>Plain</h1>); }",
            "ui/pages/guarded.lynj", "public LynNode Guarded() { return (<div><i permission=\"notes.edit\">Edit</i></div>); }",
            "ui/pages/counter.lynj", "public int twice(int n) { return n * 2; }\npublic LynNode Counter() { int n = state(1); return (<button onClick={() -> { n = twice(n); }}>{n}</button>); }",
            "ui/pages/asks.lynj", "public LynNode Asks() { int n = state(1); return (<div><button onClick={() -> { n = n + 1; }}>{n}</button>{is_allowed(\"notes.edit\") ? <b>Edit</b> : null}</div>); }",
            "ui/api/ping.lynj", "@Route(\"/api/ping\")\npublic String ping() { return \"pong\"; }\n");
        ok(!app.project().config().hmrEnabled(), "production");
        LynDb.connect(folder().resolve("app.sqlite").toString());
        LynDb.connection().execute("CREATE TABLE notes (id INTEGER PRIMARY KEY)");
        List<String> looks = new ArrayList<>();
        app.project().config().publicDir = watched(app.project().config().publicDir, looks);

        for (int visit = 0; visit < 2; visit++) {
            eq("200 queries=0 looks=1", cost(app, looks, "/plain", null), "a plain page");
            eq("200 queries=0 looks=1", cost(app, looks, "/counter", null), "an interactive page");
            eq("200 queries=0 looks=0", cost(app, looks, "/api/ping", null), "an endpoint");
            eq("200 queries=0 looks=0", cost(app, looks, "/_lyn/rpc", map("fn", "twice", "args", Arrays.asList(4))), "a server function");
        }
        ok(cost(app, looks, "/asks", null).matches("200 queries=[1-9]\\d* looks=1"), "browser code that asks for a permission: the tables of roles are looked for");
        eq("200", cost(app, looks, "/a.txt", null).substring(0, 3), "a file of public/");
        write(app.project().config().root, "public/plain", "newer");
        eq("newer", get(app, "/plain").body(), "a new file goes before the page");

        // With roles the list is there for the browser code that asks, and for no other page
        Permissions.ensureTables();
        Permissions.createRole("Editor", "editor", "", Collections.singletonList("notes.edit"));
        String meta = "<meta name=\"lyn-permissions\" content=\"[&quot;notes.edit&quot;]\">";
        dev.lyn.auth.LynAuth.setCurrentUserResolver(() -> map("id", 7, "role", "editor"));
        has(get(app, "/asks").body(), meta, "what this visitor may do");
        String guarded = get(app, "/guarded").body();
        has(guarded, "<i>Edit</i>", "shown by the server");
        hasNot(guarded, "lyn-permissions", "with no code in the browser that asks");
    }

    private static String cost(LynApp app, List<String> looks, String url, Object body) {
        List<LynDb.QueryRecord> queries = new ArrayList<>();
        Runnable stop = LynDb.recordQueries(queries);
        looks.clear();
        try {
            LynResponse res = send(app, "192.0.2.7", url, body, "x-lyn-rpc", "1");
            if (res.status != 200) return res.status + " " + res.body();
            return "200 queries=" + queries.size() + " looks=" + looks.size();
        } finally {
            stop.run();
        }
    }

    /** The same path, on a file system that notes what is read of the disk. */
    private static Path watched(Path real, List<String> looks) {
        return path(real, new Fs(looks));
    }

    private static Path path(Path real, Fs fs) {
        return (Path) Proxy.newProxyInstance(RequestWorkTest.class.getClassLoader(), new Class<?>[] { Path.class }, (self, m, args) -> {
            if (m.getName().equals("getFileSystem")) return fs;
            if (m.getName().equals("toRealPath")) fs.looks.add("toRealPath " + real);
            Object[] in = args == null ? new Object[0] : args.clone();
            for (int i = 0; i < in.length; i++) in[i] = plain(in[i]);
            try {
                Object out = m.invoke(real, in);
                return out instanceof Path ? path((Path) out, fs) : out;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    /** The path behind a watched one. */
    private static Object plain(Object p) {
        return p instanceof Path && Proxy.isProxyClass(p.getClass()) ? FileSystems.getDefault().getPath(p.toString()) : p;
    }

    private static final class Fs extends FileSystem {
        final List<String> looks;
        private final FileSystem real = FileSystems.getDefault();
        Fs(List<String> looks) { this.looks = looks; }
        @Override public FileSystemProvider provider() { return new Disk(looks); }
        @Override public void close() {}
        @Override public boolean isOpen() { return true; }
        @Override public boolean isReadOnly() { return false; }
        @Override public String getSeparator() { return real.getSeparator(); }
        @Override public Iterable<Path> getRootDirectories() { return real.getRootDirectories(); }
        @Override public Iterable<FileStore> getFileStores() { return real.getFileStores(); }
        @Override public Set<String> supportedFileAttributeViews() { return real.supportedFileAttributeViews(); }
        @Override public Path getPath(String first, String... more) { return real.getPath(first, more); }
        @Override public PathMatcher getPathMatcher(String s) { return real.getPathMatcher(s); }
        @Override public UserPrincipalLookupService getUserPrincipalLookupService() { return real.getUserPrincipalLookupService(); }
        @Override public WatchService newWatchService() { throw new UnsupportedOperationException(); }
    }

    private static final class Disk extends FileSystemProvider {
        private final List<String> looks;
        private final FileSystemProvider real = FileSystems.getDefault().provider();
        Disk(List<String> looks) { this.looks = looks; }
        private Path at(String what, Path p) { looks.add(what + " " + p); return (Path) plain(p); }
        @Override public String getScheme() { return "watched"; }
        @Override public FileSystem newFileSystem(URI uri, Map<String, ?> env) { throw new UnsupportedOperationException(); }
        @Override public FileSystem getFileSystem(URI uri) { throw new UnsupportedOperationException(); }
        @Override public Path getPath(URI uri) { throw new UnsupportedOperationException(); }
        @Override public SeekableByteChannel newByteChannel(Path p, Set<? extends OpenOption> o, FileAttribute<?>... a) throws java.io.IOException { return real.newByteChannel(at("open", p), o, a); }
        @Override public DirectoryStream<Path> newDirectoryStream(Path p, DirectoryStream.Filter<? super Path> f) throws java.io.IOException { return real.newDirectoryStream(at("list", p), f); }
        @Override public void createDirectory(Path p, FileAttribute<?>... a) { throw new UnsupportedOperationException(); }
        @Override public void delete(Path p) { throw new UnsupportedOperationException(); }
        @Override public void copy(Path a, Path b, CopyOption... o) { throw new UnsupportedOperationException(); }
        @Override public void move(Path a, Path b, CopyOption... o) { throw new UnsupportedOperationException(); }
        @Override public boolean isSameFile(Path a, Path b) throws java.io.IOException { return real.isSameFile(at("same", a), (Path) plain(b)); }
        @Override public boolean isHidden(Path p) throws java.io.IOException { return real.isHidden(at("hidden", p)); }
        @Override public FileStore getFileStore(Path p) { throw new UnsupportedOperationException(); }
        @Override public void checkAccess(Path p, AccessMode... modes) throws java.io.IOException { real.checkAccess(at("access", p), modes); }
        @Override public <V extends FileAttributeView> V getFileAttributeView(Path p, Class<V> type, LinkOption... o) { return real.getFileAttributeView(at("view", p), type, o); }
        @Override public <A extends BasicFileAttributes> A readAttributes(Path p, Class<A> type, LinkOption... o) throws java.io.IOException { return real.readAttributes(at("attributes", p), type, o); }
        @Override public Map<String, Object> readAttributes(Path p, String a, LinkOption... o) throws java.io.IOException { return real.readAttributes(at("attributes", p), a, o); }
        @Override public void setAttribute(Path p, String a, Object v, LinkOption... o) { throw new UnsupportedOperationException(); }
    }
}
