package dev.lyn.db;

import dev.lyn.json.LynJson;
import dev.lyn.runtime.LiveHub;
import dev.lyn.util.Java8;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Zero-dependency SQLite3 database layer + pluggable JDBC Connection support (PostgreSQL, MySQL, SQLite, H2),
 * lazy connection registration (`LynDb.register`), fluent Query Builder, Model with LiveHub auto-notify, and Migrator (Java 8+).
 */
public final class LynDb {
    private static final Map<String, Supplier<Conn>> FACTORIES = new ConcurrentHashMap<>();
    private static final Map<String, Conn> CONNECTIONS = new ConcurrentHashMap<>();
    /** Bumped whenever a connection is added, replaced or reset: caches of database rows compare it (see generation()). */
    private static final java.util.concurrent.atomic.AtomicLong GENERATION = new java.util.concurrent.atomic.AtomicLong();

    private LynDb() {}

    /**
     * Changes whenever {@link #register}, {@link #connect}, {@link #connectJdbc} or {@link #reset} could point a
     * connection name at another database. Process-wide caches of rows (such as {@code Permissions}' per-user
     * permissions) drop their entries when it changes, so one database never sees another's values.
     */
    public static long generation() { return GENERATION.get(); }

    public static void register(Supplier<Conn> factory) { register("default", factory); }

    public static void register(String name, Supplier<Conn> factory) {
        FACTORIES.put(name, factory);
        CONNECTIONS.remove(name);
        GENERATION.incrementAndGet();
    }

    public static Conn connect(String sqlitePath) { return connect(sqlitePath, "default", false); }

    public static Conn connect(String sqlitePath, String name, boolean wal) {
        Conn c = new Conn(sqlitePath, wal, null);
        CONNECTIONS.put(name, c);
        GENERATION.incrementAndGet();
        return c;
    }

    public static Conn connectJdbc(java.sql.Connection jdbcConn, String name) {
        Conn c = new Conn(":jdbc:", false, jdbcConn);
        CONNECTIONS.put(name, c);
        GENERATION.incrementAndGet();
        return c;
    }

    public static boolean hasConnection() { return hasConnection("default"); }

    public static boolean hasConnection(String name) {
        return CONNECTIONS.containsKey(name) || FACTORIES.containsKey(name);
    }

    public static boolean hasTable(String tableName) {
        return hasConnection() && connection().hasTable(tableName);
    }

    public static List<String> columns(String tableName) {
        return hasConnection() ? connection().columns(tableName) : Collections.<String>emptyList();
    }

    public static Conn connection() { return connection("default"); }

    public static Conn connection(String name) {
        Conn c = CONNECTIONS.get(name);
        if (c != null) return c;
        Supplier<Conn> f = FACTORIES.get(name);
        if (f != null) {
            c = f.get();
            CONNECTIONS.put(name, c);
            return c;
        }
        throw new IllegalStateException("No LynDb connection registered for '" + name + "'");
    }

    public static Query table(String tableName) { return connection().table(tableName); }
    public static Query table(String tableName, String connName) { return connection(connName).table(tableName); }

    public static void reset() {
        FACTORIES.clear();
        CONNECTIONS.clear();
        GENERATION.incrementAndGet();
    }

    public static final class Conn {
        private final String path;
        private final boolean wal;
        private final java.sql.Connection jdbc;
        private boolean walApplied = false;

        public Conn(String path, boolean wal, java.sql.Connection jdbc) {
            this.path = path;
            this.wal = wal;
            this.jdbc = jdbc;
            if (jdbc == null && !":memory:".equals(path)) {
                Path parent = Paths.get(path).toAbsolutePath().getParent();
                if (parent != null) {
                    try { Files.createDirectories(parent); } catch (IOException ignored) {}
                }
            }
        }

        public boolean isJdbc() { return jdbc != null; }

        private static volatile Boolean SAFE_SUPPORTED;

        /** sqlite3 >= 3.37 supports -safe (no ATTACH, load_extension, readfile/writefile or shell dot-commands). */
        static boolean sqliteSafeSupported() {
            Boolean v = SAFE_SUPPORTED;
            if (v != null) return v;
            boolean ok;
            try {
                Process p = new ProcessBuilder("sqlite3", "-safe", ":memory:", "SELECT 1;").redirectErrorStream(true).start();
                String out = new String(Java8.readAllBytes(p.getInputStream()), StandardCharsets.UTF_8).trim();
                ok = p.waitFor() == 0 && out.equals("1");
            } catch (Exception e) {
                ok = false;
            }
            SAFE_SUPPORTED = ok;
            return ok;
        }

        /** sqlite3 echoes the failing input on later lines; keep the first line only, with quoted literals masked. */
        static String redactStderr(String stderr) {
            String first = stderr.split("\\r?\\n", 2)[0].trim();
            first = first.replaceAll("'(?:[^']|'')*'", "'…'");
            return first.length() > 300 ? first.substring(0, 300) + "…" : first;
        }

        private static final java.util.regex.Pattern IDENT = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");

        /**
         * Quotes a table/column name. Only plain identifiers are accepted: anything else is an error, never silently
         * rewritten (stripping characters let "is_admin;--" address the is_admin column).
         */
        public String quoteIdent(String name) {
            if (name == null || !IDENT.matcher(name).matches()) {
                throw new IllegalArgumentException("Invalid SQL identifier: " + (name == null ? "null" : LynDb.preview(name)));
            }
            return "\"" + name + "\"";
        }

        /**
         * Renders a bound value as a SQLite literal for the CLI driver. Only well-known numeric types are
         * emitted bare; strings with control characters (NUL/CR/LF…) are sent as hex so the CLI's line reader
         * never sees them; anything else is a quoted string.
         */
        public String quoteVal(Object val) {
            if (val == null) return "NULL";
            if (val instanceof Boolean) return ((Boolean) val).booleanValue() ? "1" : "0";
            if (val instanceof Integer || val instanceof Long || val instanceof Short || val instanceof Byte
                || val instanceof java.math.BigInteger || val instanceof java.util.concurrent.atomic.AtomicInteger
                || val instanceof java.util.concurrent.atomic.AtomicLong) {
                return val instanceof java.math.BigInteger ? val.toString() : Long.toString(((Number) val).longValue());
            }
            if (val instanceof Double || val instanceof Float) {
                double d = ((Number) val).doubleValue();
                return (Double.isNaN(d) || Double.isInfinite(d)) ? "NULL" : Double.toString(d);
            }
            if (val instanceof java.math.BigDecimal) return ((java.math.BigDecimal) val).toPlainString();
            if (val instanceof byte[]) return "X'" + hex((byte[]) val) + "'";
            String str = String.valueOf(val);
            for (int i = 0; i < str.length(); i++) {
                char c = str.charAt(i);
                if (c < 0x20 || c == 0x7f || c == '\u2028' || c == '\u2029') {
                    return "CAST(X'" + hex(str.getBytes(StandardCharsets.UTF_8)) + "' AS TEXT)";
                }
            }
            return "'" + str.replace("'", "''") + "'";
        }

        private static String hex(byte[] b) {
            char[] digits = "0123456789ABCDEF".toCharArray();
            StringBuilder sb = new StringBuilder(b.length * 2);
            for (byte x : b) sb.append(digits[(x >> 4) & 0xf]).append(digits[x & 0xf]);
            return sb.toString();
        }

        /**
         * A bound value as the literal the sqlite3 CLI stores in its parameter table: text always goes as hex
         * (CAST(X'..' AS TEXT)), so no quote, backslash or control character in a value is ever read as SQL.
         */
        static String bindLiteral(Object val) {
            if (val == null) return "NULL";
            if (val instanceof Boolean) return ((Boolean) val).booleanValue() ? "1" : "0";
            if (val instanceof Integer || val instanceof Long || val instanceof Short || val instanceof Byte
                || val instanceof java.util.concurrent.atomic.AtomicInteger || val instanceof java.util.concurrent.atomic.AtomicLong) {
                return Long.toString(((Number) val).longValue());
            }
            if (val instanceof java.math.BigInteger) return val.toString();
            if (val instanceof Double || val instanceof Float) {
                double d = ((Number) val).doubleValue();
                return (Double.isNaN(d) || Double.isInfinite(d)) ? "NULL" : Double.toString(d);
            }
            if (val instanceof java.math.BigDecimal) return ((java.math.BigDecimal) val).toPlainString();
            if (val instanceof byte[]) return "X'" + hex((byte[]) val) + "'";
            String str = String.valueOf(val);
            if (str.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Text with a NUL character (\\0) can't pass through the sqlite3 CLI driver "
                    + "(it would be cut at the NUL): bind it as byte[], or use a JDBC connection (LynDb.connectJdbc)");
            }
            return "CAST(X'" + hex(str.getBytes(StandardCharsets.UTF_8)) + "' AS TEXT)";
        }

        /**
         * The CLI's own parameter binding: values go into temp.sqlite_parameters and SQLite binds them to the
         * statement's ? placeholders itself (?1, ?2... per statement), so a ? inside a string literal or comment of
         * the SQL stays text, and no value is ever spliced into the SQL.
         */
        static String bindScript(List<Object> params, boolean clear) {
            if (params == null || params.isEmpty()) return clear ? ".parameter clear\n" : "";
            // .parameter clear drops the table (the previous statement's values); init creates it again
            StringBuilder sb = new StringBuilder(clear ? ".parameter clear\n.parameter init\n" : ".parameter init\n");
            sb.append("INSERT INTO temp.sqlite_parameters(key, value) VALUES ");
            for (int i = 0; i < params.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append("('?").append(i + 1).append("', ").append(bindLiteral(params.get(i))).append(')');
            }
            return sb.append(";\n").toString();
        }

        private synchronized void ensureWal() {
            if (wal && !walApplied && !":memory:".equals(path)) {
                walApplied = true;
                runSqliteCli("PRAGMA journal_mode = WAL;", null, "PRAGMA journal_mode = WAL;", false);
            }
        }

        private List<String> cliCommand(boolean bail, boolean asJson) {
            List<String> cmd = new ArrayList<>();
            cmd.add("sqlite3");
            if (bail) cmd.add("-bail");
            if (sqliteSafeSupported()) cmd.add("-safe");
            if (asJson) cmd.add("-json");
            cmd.add(path.startsWith("-") ? "./" + path : path);
            return cmd;
        }

        /** Waits this long for another process's write lock (a transaction() open elsewhere) before "database is locked". */
        private static final int BUSY_TIMEOUT_MS = 5000;

        /** @param sql the SQL to run; @param params its bound values; @param template the only SQL text errors may show. */
        private String runSqliteCli(String sql, List<Object> params, String template, boolean asJson) {
            String script = ".timeout " + BUSY_TIMEOUT_MS + "\n" + bindScript(params, false) + sql;
            try {
                Process p = new ProcessBuilder(cliCommand(true, asJson)).start();
                try (OutputStream os = p.getOutputStream()) {
                    os.write((script + "\n").getBytes(StandardCharsets.UTF_8));
                }
                String stdout = new String(Java8.readAllBytes(p.getInputStream()), StandardCharsets.UTF_8);
                String stderr = new String(Java8.readAllBytes(p.getErrorStream()), StandardCharsets.UTF_8);
                int code = p.waitFor();
                if (code != 0) throw new RuntimeException("SQLite error: " + redactStderr(stderr.trim()) + " (SQL: " + template + ")");
                return stdout;
            } catch (RuntimeException re) {
                throw re;
            } catch (Exception e) {
                throw new RuntimeException("SQLite execution failed: " + e.getMessage(), e);
            }
        }

        public boolean execute(String sql, List<Object> params) {
            if (jdbc != null) {
                lockJdbc();
                try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
                    bindJdbc(ps, params);
                    ps.executeUpdate();
                    return true;
                } catch (SQLException e) {
                    throw new RuntimeException("JDBC execute error: " + e.getMessage(), e);
                } finally {
                    jdbcLock.unlock();
                }
            }
            CliSession session = cliSessionFor();
            if (session != null) {
                session.run(bindScript(params, true) + sql, sql);
                return true;
            }
            ensureWal();
            waitForOtherTransaction(() -> runSqliteCli(sql, params, sql, false));
            return true;
        }

        public boolean execute(String sql) { return execute(sql, Collections.<Object>emptyList()); }

        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> query(String sql, List<Object> params) {
            if (jdbc != null) {
                lockJdbc();
                try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
                    bindJdbc(ps, params);
                    try (ResultSet rs = ps.executeQuery()) {
                        List<Map<String, Object>> rows = new ArrayList<>();
                        ResultSetMetaData md = rs.getMetaData();
                        int cols = md.getColumnCount();
                        while (rs.next()) {
                            Map<String, Object> row = new LinkedHashMap<>();
                            for (int i = 1; i <= cols; i++) row.put(md.getColumnLabel(i), rs.getObject(i));
                            rows.add(row);
                        }
                        return rows;
                    }
                } catch (SQLException e) {
                    throw new RuntimeException("JDBC query error: " + e.getMessage(), e);
                } finally {
                    jdbcLock.unlock();
                }
            }
            CliSession session = cliSessionFor();
            String raw;
            if (session != null) {
                raw = session.run(bindScript(params, true) + sql, sql).trim();
            } else {
                ensureWal();
                raw = waitForOtherTransaction(() -> runSqliteCli(sql, params, sql, true)).trim();
            }
            if (raw.isEmpty()) return new ArrayList<>();
            List<Object> arr = LynJson.parseArray(raw);
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object item : arr) if (item instanceof Map<?, ?>) out.add((Map<String, Object>) item);
            return out;
        }

        public List<Map<String, Object>> query(String sql) { return query(sql, Collections.<Object>emptyList()); }

        public Map<String, Object> queryOne(String sql, List<Object> params) {
            List<Map<String, Object>> rows = query(sql, params);
            return rows.isEmpty() ? null : rows.get(0);
        }

        public Query table(String name) { return new Query(this, name); }

        public boolean hasTable(String tableName) {
            if (tableName == null || !IDENT.matcher(tableName).matches()) return false;
            if (jdbc != null) {
                try {
                    DatabaseMetaData md = jdbc.getMetaData();
                    try (ResultSet rs = md.getTables(null, null, null, new String[] { "TABLE" })) {
                        while (rs.next()) {
                            String name = rs.getString("TABLE_NAME");
                            if (tableName.equalsIgnoreCase(name)) return true;
                        }
                    }
                    return false;
                } catch (SQLException e) {
                    try {
                        query("SELECT 1 FROM " + quoteIdent(tableName) + " WHERE 1=0;");
                        return true;
                    } catch (RuntimeException ignored) {
                        return false;
                    }
                }
            }
            try {
                Map<String, Object> row = queryOne(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?;",
                    Java8.<Object>listOf(tableName)
                );
                return row != null;
            } catch (RuntimeException e) {
                return false;
            }
        }

        public List<String> columns(String tableName) {
            if (tableName == null || !IDENT.matcher(tableName).matches()) return Collections.emptyList();
            List<String> out = new ArrayList<>();
            if (jdbc != null) {
                try {
                    DatabaseMetaData md = jdbc.getMetaData();
                    try (ResultSet rs = md.getColumns(null, null, tableName, null)) {
                        while (rs.next()) {
                            out.add(rs.getString("COLUMN_NAME"));
                        }
                    }
                    return out;
                } catch (SQLException e) {
                    return out;
                }
            }
            try {
                for (Map<String, Object> row : query("PRAGMA table_info(" + quoteIdent(tableName) + ");")) {
                    Object n = row.get("name");
                    if (n != null) out.add(String.valueOf(n));
                }
            } catch (RuntimeException ignored) {}
            return out;
        }

        public Long insertJdbc(String sql, List<Object> params) {
            lockJdbc();
            try (PreparedStatement ps = jdbc.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                bindJdbc(ps, params);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        Object v = keys.getObject(1);
                        if (v instanceof Number) return ((Number) v).longValue();
                    }
                }
                return null;
            } catch (SQLException e) {
                throw new RuntimeException("JDBC insert error: " + e.getMessage(), e);
            } finally {
                jdbcLock.unlock();
            }
        }

        private void bindJdbc(PreparedStatement ps, List<Object> params) throws SQLException {
            if (params == null) return;
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
        }

        // ---- Transactions (JDBC connections) ----

        /**
         * Held for each statement on the JDBC connection, and by transaction() from BEGIN to COMMIT: every thread shares
         * the connection, so a write another request made meanwhile would join the transaction and vanish if it rolled
         * back.
         */
        private final java.util.concurrent.locks.ReentrantLock jdbcLock = new java.util.concurrent.locks.ReentrantLock();
        private static final long LOCK_WAIT_SECONDS = 30;

        private void lockJdbc() {
            try {
                if (jdbcLock.tryLock(LOCK_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Interrupted while waiting for the JDBC connection", e);
            }
            throw new RuntimeException("The JDBC connection was busy with another thread's transaction for " + LOCK_WAIT_SECONDS
                + " s (a transaction() that waits for another thread's write can't finish)");
        }

        /** Levels of transaction() open on this connection: 1 is the outermost, deeper ones are SAVEPOINTs. */
        private volatile int txDepth = 0;
        /** afterCommit() work per open transaction() level (index 0 is the outermost). */
        private final List<List<Runnable>> afterCommitLevels = new ArrayList<>();
        /** afterCommit() work from inside a transaction begun on the JDBC connection itself, run once it ends. */
        private final List<Runnable> deferred = new ArrayList<>();

        /**
         * Runs {@code work} in a transaction and returns its result: COMMIT when it returns, ROLLBACK when it throws
         * (the exception is rethrown). A nested call, or a call inside a transaction begun on the JDBC connection
         * itself, uses a SAVEPOINT. Calls on one connection are serialized, since all threads share it.
         *
         * <p>On the sqlite3 CLI driver, the transaction runs in one sqlite3 process kept open from BEGIN IMMEDIATE to
         * COMMIT; the thread that opened it sends its statements there, and other threads wait for it to end.
         */
        public <T> T transaction(Supplier<T> work) {
            if (jdbc == null) return cliTransaction(work);
            List<Runnable> committed;
            T result;
            lockJdbc();
            try {
                boolean outermost;
                Savepoint savepoint = null;
                try {
                    outermost = txDepth == 0 && jdbc.getAutoCommit();
                    if (outermost) jdbc.setAutoCommit(false);
                    else savepoint = jdbc.setSavepoint();
                } catch (SQLException e) {
                    throw new RuntimeException("JDBC transaction error: " + e.getMessage(), e);
                }
                txDepth++;
                afterCommitLevels.add(new ArrayList<Runnable>());
                try {
                    result = work.get();
                    if (outermost) jdbc.commit();
                    else releaseSavepoint(savepoint);
                } catch (RuntimeException | Error | SQLException e) {
                    try {
                        if (outermost) jdbc.rollback();
                        else jdbc.rollback(savepoint);
                    } catch (SQLException re) {
                        e.addSuppressed(re);
                    }
                    endLevel(outermost); // its afterCommit() work is dropped
                    if (e instanceof SQLException) throw new RuntimeException("JDBC commit error: " + e.getMessage(), e);
                    if (e instanceof Error) throw (Error) e;
                    throw (RuntimeException) e;
                }
                committed = endLevel(outermost);
                if (txDepth > 0) {
                    // A SAVEPOINT was released: its work waits for the enclosing transaction()
                    afterCommitLevels.get(afterCommitLevels.size() - 1).addAll(committed);
                    return result;
                }
            } finally {
                jdbcLock.unlock();
            }
            // Outside the lock; still deferred if a transaction begun on the connection itself is open
            for (Runnable r : committed) afterCommit(r);
            return result;
        }

        /** {@link #transaction(Supplier)} for work with no result. */
        public void transaction(Runnable work) {
            transaction(() -> { work.run(); return null; });
        }

        // ---- Transactions on the sqlite3 CLI driver: one long-lived sqlite3 process per transaction ----

        /** The open transaction's sqlite3 process (null: none); used only by the thread holding jdbcLock. */
        private volatile CliSession cliSession;

        private CliSession cliSessionFor() {
            CliSession s = cliSession;
            return s != null && jdbcLock.isHeldByCurrentThread() ? s : null;
        }

        /** A statement from another thread while a transaction is open waits for it, as on a JDBC connection. */
        private <R> R waitForOtherTransaction(Supplier<R> run) {
            if (cliSession == null) return run.get();
            lockJdbc();
            try {
                return run.get();
            } finally {
                jdbcLock.unlock();
            }
        }

        private <T> T cliTransaction(Supplier<T> work) {
            List<Runnable> committed;
            T result;
            lockJdbc();
            try {
                boolean outermost = txDepth == 0;
                String savepoint = outermost ? null : "lyn_sp_" + (txDepth + 1);
                if (outermost) {
                    ensureWal();
                    cliSession = new CliSession(cliCommand(false, true), BUSY_TIMEOUT_MS);
                    try {
                        cliSession.run("BEGIN IMMEDIATE;", "BEGIN IMMEDIATE;");
                    } catch (RuntimeException e) {
                        cliSession.close();
                        cliSession = null;
                        throw e;
                    }
                } else {
                    cliSession.run("SAVEPOINT " + savepoint + ";", "SAVEPOINT");
                }
                txDepth++;
                afterCommitLevels.add(new ArrayList<Runnable>());
                try {
                    result = work.get();
                    if (outermost) cliSession.run("COMMIT;", "COMMIT;");
                    else cliSession.run("RELEASE SAVEPOINT " + savepoint + ";", "RELEASE SAVEPOINT");
                } catch (RuntimeException | Error e) {
                    try {
                        if (outermost) cliSession.run("ROLLBACK;", "ROLLBACK;");
                        else cliSession.run("ROLLBACK TO SAVEPOINT " + savepoint + "; RELEASE SAVEPOINT " + savepoint + ";", "ROLLBACK TO SAVEPOINT");
                    } catch (RuntimeException re) {
                        e.addSuppressed(re); // closing the process rolls back what is still open
                    }
                    endLevel(outermost);
                    throw e;
                }
                committed = endLevel(outermost);
                if (txDepth > 0) {
                    afterCommitLevels.get(afterCommitLevels.size() - 1).addAll(committed);
                    return result;
                }
            } finally {
                jdbcLock.unlock();
            }
            for (Runnable r : committed) afterCommit(r);
            return result;
        }

        private List<Runnable> endLevel(boolean outermost) {
            List<Runnable> level = afterCommitLevels.remove(afterCommitLevels.size() - 1);
            txDepth--;
            if (outermost && jdbc == null) {
                CliSession s = cliSession;
                cliSession = null;
                if (s != null) s.close();
            } else if (outermost) {
                try {
                    jdbc.setAutoCommit(true);
                } catch (SQLException e) {
                    System.err.println("[lyn] could not restore JDBC auto-commit: " + dev.lyn.util.LogText.line(e.getMessage()));
                }
            }
            return level;
        }

        private void releaseSavepoint(Savepoint savepoint) throws SQLException {
            try {
                jdbc.releaseSavepoint(savepoint);
            } catch (SQLFeatureNotSupportedException ignored) {
                // Released at COMMIT anyway
            }
        }

        /**
         * Whether a transaction is open on this connection: one begun by {@link #transaction(Supplier)} (checked
         * first: Lyn's own depth doesn't depend on what the driver reports) or on the JDBC connection directly
         * ({@code setAutoCommit(false)}). On the sqlite3 CLI driver, only transaction() opens one.
         */
        public boolean inTransaction() {
            if (txDepth > 0) return true;
            if (jdbc == null) return false;
            try {
                return !jdbc.getAutoCommit();
            } catch (SQLException e) {
                return false;
            }
        }

        /**
         * Runs {@code work} once the current transaction has committed, or now when none is open. Work registered
         * inside {@link #transaction(Supplier)} is dropped if that transaction (or the SAVEPOINT it was registered
         * in) rolls back. Inside a transaction begun on the JDBC connection itself, Lyn can't see the COMMIT: the work
         * runs once the transaction is over, however it ended, at the next afterCommit() or {@link #flushDeferred()}.
         */
        public void afterCommit(Runnable work) {
            lockJdbc();
            try {
                if (txDepth > 0) {
                    afterCommitLevels.get(afterCommitLevels.size() - 1).add(work);
                    return;
                }
                if (inTransaction()) {
                    deferred.add(work);
                    return;
                }
            } finally {
                jdbcLock.unlock();
            }
            flushDeferred();
            runAfterCommit(work);
        }

        /** Runs work afterCommit() held for a transaction begun on the JDBC connection, if it has ended. */
        public void flushDeferred() {
            List<Runnable> pending;
            lockJdbc();
            try {
                if (deferred.isEmpty() || inTransaction()) return;
                pending = new ArrayList<>(deferred);
                deferred.clear();
            } finally {
                jdbcLock.unlock();
            }
            for (Runnable r : pending) runAfterCommit(r);
        }

        private static void runAfterCommit(Runnable work) {
            try {
                work.run();
            } catch (RuntimeException e) {
                // The data is committed: a failing listener mustn't look like a failed write
                System.err.println("[lyn] afterCommit work failed: " + dev.lyn.util.LogText.line(String.valueOf(e)));
            }
        }
    }

    /**
     * One sqlite3 process kept open for a transaction: statements are written to its stdin, and each ends with a
     * marker query whose row tells where its output stops. Without -bail an error doesn't end the process, so the
     * transaction can still roll back.
     */
    static final class CliSession implements Closeable {
        private final Process process;
        private final BufferedReader out;
        private final Writer in;
        private final String marker = "lyn_end_" + Long.toHexString(new java.security.SecureRandom().nextLong());
        private int seq;

        CliSession(List<String> cmd, int busyTimeoutMs) {
            try {
                process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            } catch (IOException e) {
                throw new RuntimeException("SQLite execution failed: " + e.getMessage(), e);
            }
            out = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            in = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
            run(".timeout " + busyTimeoutMs, ".timeout");
        }

        /** Runs a script; returns its JSON output, or throws the first error it printed. */
        synchronized String run(String script, String template) {
            String end = marker + "_" + (++seq);
            String endRow = "[{\"__lyn_end\":\"" + end + "\"}]";
            try {
                // The lone ';' ends a statement written without one, so the marker query is a statement of its own
                in.write(script + "\n;\nSELECT '" + end + "' AS __lyn_end;\n");
                in.flush();
                StringBuilder rows = new StringBuilder();
                String error = null;
                String line;
                while ((line = out.readLine()) != null) {
                    if (line.equals(endRow)) {
                        if (error != null) {
                            throw new RuntimeException("SQLite error: " + Conn.redactStderr(error) + " (SQL: " + template + ")");
                        }
                        return rows.toString();
                    }
                    if (error == null && !line.startsWith("[") && !line.startsWith("{")) error = line;
                    else if (error == null) rows.append(line).append('\n');
                }
                throw new RuntimeException("SQLite process ended in a transaction" + (error != null ? ": " + Conn.redactStderr(error) : ""));
            } catch (IOException e) {
                throw new RuntimeException("SQLite execution failed: " + e.getMessage(), e);
            }
        }

        @Override
        public void close() {
            try { in.close(); } catch (IOException ignored) {}
            try {
                if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }
    }

    public static final class Query {
        private static final Set<String> ALLOWED_OPS = Java8.setOf("=", "!=", "<>", "<", "<=", ">", ">=", "LIKE", "IN");
        private final Conn conn;
        private final String table;
        private List<String> cols = Java8.listOf("*");
        private final List<String> wheres = new ArrayList<>();
        private final List<Object> params = new ArrayList<>();
        private final List<String> orders = new ArrayList<>();
        private Integer limitVal, offsetVal;

        public Query(Conn conn, String table) { this.conn = conn; this.table = table; }

        public Query select(String... c) { this.cols = Arrays.asList(c); return this; }

        public Query where(String col, Object val) {
            wheres.add(conn.quoteIdent(col) + " = ?");
            params.add(val);
            return this;
        }

        public Query where(String col, String op, Object val) {
            String u = op.toUpperCase(Locale.ROOT);
            if (!ALLOWED_OPS.contains(u)) u = "=";
            if (u.equals("IN") && val instanceof Collection<?>) {
                Collection<?> list = (Collection<?>) val;
                if (list.isEmpty()) {
                    wheres.add("1 = 0");
                } else {
                    String qs = String.join(", ", Collections.nCopies(list.size(), "?"));
                    wheres.add(conn.quoteIdent(col) + " IN (" + qs + ")");
                    params.addAll(list);
                }
            } else {
                wheres.add(conn.quoteIdent(col) + " " + u + " ?");
                params.add(val);
            }
            return this;
        }

        public Query orderBy(String col, String dir) {
            String d = "DESC".equalsIgnoreCase(dir) ? "DESC" : "ASC";
            orders.add(conn.quoteIdent(col) + " " + d);
            return this;
        }

        public Query limit(int n) { this.limitVal = n; return this; }
        public Query offset(int n) { this.offsetVal = n; return this; }

        private String buildSelectSql() {
            List<String> qCols = new ArrayList<>();
            for (String c : cols) qCols.add("*".equals(c) ? "*" : conn.quoteIdent(c));
            StringBuilder sb = new StringBuilder("SELECT ").append(String.join(", ", qCols))
                .append(" FROM ").append(conn.quoteIdent(table));
            if (!wheres.isEmpty()) sb.append(" WHERE ").append(String.join(" AND ", wheres));
            if (!orders.isEmpty()) sb.append(" ORDER BY ").append(String.join(", ", orders));
            if (limitVal != null) sb.append(" LIMIT ").append(limitVal);
            if (offsetVal != null) sb.append(" OFFSET ").append(offsetVal);
            return sb.toString();
        }

        public List<Map<String, Object>> get() { return conn.query(buildSelectSql(), params); }
        public Map<String, Object> first() {
            List<Map<String, Object>> rows = limit(1).get();
            return rows.isEmpty() ? null : rows.get(0);
        }

        public int count() {
            StringBuilder sb = new StringBuilder("SELECT COUNT(*) AS cnt FROM ").append(conn.quoteIdent(table));
            if (!wheres.isEmpty()) sb.append(" WHERE ").append(String.join(" AND ", wheres));
            Map<String, Object> row = conn.queryOne(sb.toString(), params);
            return (row != null && row.get("cnt") instanceof Number) ? ((Number) row.get("cnt")).intValue() : 0;
        }

        public boolean exists() { return count() > 0; }

        public Long insert(Map<String, Object> attrs) {
            List<String> keys = new ArrayList<>(attrs.keySet());
            List<String> qCols = keys.stream().map(conn::quoteIdent).collect(Collectors.toList());
            List<Object> vals = keys.stream().map(attrs::get).collect(Collectors.toList());
            String qs = String.join(", ", Collections.nCopies(keys.size(), "?"));
            String sql = "INSERT INTO " + conn.quoteIdent(table) + " (" + String.join(", ", qCols) + ") VALUES (" + qs + ");";
            if (!conn.isJdbc()) {
                Map<String, Object> row = conn.queryOne(sql + " SELECT last_insert_rowid() AS id;", vals);
                return (row != null && row.get("id") instanceof Number) ? ((Number) row.get("id")).longValue() : null;
            }
            return conn.insertJdbc(sql, vals);
        }

        public boolean update(Map<String, Object> attrs) {
            List<String> keys = new ArrayList<>(attrs.keySet());
            List<String> sets = keys.stream().map(k -> conn.quoteIdent(k) + " = ?").collect(Collectors.toList());
            List<Object> vals = new ArrayList<>(keys.stream().map(attrs::get).collect(Collectors.toList()));
            vals.addAll(params);
            StringBuilder sb = new StringBuilder("UPDATE ").append(conn.quoteIdent(table))
                .append(" SET ").append(String.join(", ", sets));
            if (!wheres.isEmpty()) sb.append(" WHERE ").append(String.join(" AND ", wheres));
            return conn.execute(sb.toString(), vals);
        }

        public boolean delete() {
            StringBuilder sb = new StringBuilder("DELETE FROM ").append(conn.quoteIdent(table));
            if (!wheres.isEmpty()) sb.append(" WHERE ").append(String.join(" AND ", wheres));
            return conn.execute(sb.toString(), params);
        }
    }

    public static final class Model {
        private final String tableName;
        private final String liveChannel;
        private Set<String> fillable;
        private Set<String> guarded;
        private boolean unguarded;

        public Model(String tableName, String liveChannel) {
            this.tableName = tableName;
            this.liveChannel = liveChannel;
        }

        /** Columns create()/updateById() may write (an allow-list). Required unless guarded() opts out. */
        public Model fillable(String... columns) {
            this.fillable = new LinkedHashSet<>(Arrays.asList(columns));
            return this;
        }

        /**
         * Columns create()/updateById() must never write. {@code guarded()} with no columns means "everything is
         * assignable": only for models that never receive client input.
         */
        public Model guarded(String... columns) {
            this.guarded = new LinkedHashSet<>(Arrays.asList(columns));
            this.unguarded = columns.length == 0;
            return this;
        }

        public Query query() { return LynDb.table(tableName); }
        public List<Map<String, Object>> all() { return query().get(); }
        public Map<String, Object> find(Object id) { return query().where("id", id).first(); }

        public Map<String, Object> create(Map<String, Object> attrs) {
            Long id = query().insert(assignable(attrs));
            notifyChange("create", id);
            return id != null ? find(id) : attrs;
        }

        public Map<String, Object> updateById(Object id, Map<String, Object> attrs) {
            query().where("id", id).update(assignable(attrs));
            notifyChange("update", id);
            return find(id);
        }

        /**
         * Mass-assignment guard: closed by default. Every key must be a plain column name, listed in fillable (when
         * set) and not guarded. Violations throw instead of being dropped, so a bug or an attack is visible.
         */
        Map<String, Object> assignable(Map<String, Object> attrs) {
            if (fillable == null && guarded == null) {
                throw new IllegalStateException("Model '" + tableName + "' has no fillable(...) columns: declare them, "
                    + "or call guarded() to allow every column (see docs/database.md, Mass assignment)");
            }
            Map<String, Object> out = new LinkedHashMap<>();
            if (attrs == null) return out;
            for (Map.Entry<String, Object> e : attrs.entrySet()) {
                String col = e.getKey();
                if (col == null || !Conn.IDENT.matcher(col).matches()) {
                    throw new dev.lyn.LynErrors.HttpError("Invalid column name for " + tableName + ": " + preview(String.valueOf(col)), 400);
                }
                if (guarded != null && !unguarded && containsIgnoreCase(guarded, col)) {
                    throw new dev.lyn.LynErrors.HttpError("Column '" + col + "' of " + tableName + " is guarded", 400);
                }
                if (fillable != null && !containsIgnoreCase(fillable, col)) {
                    throw new dev.lyn.LynErrors.HttpError("Column '" + col + "' of " + tableName + " is not fillable", 400);
                }
                out.put(col, e.getValue());
            }
            if (out.isEmpty()) throw new dev.lyn.LynErrors.HttpError("No columns to write for " + tableName, 400);
            return out;
        }

        private static boolean containsIgnoreCase(Set<String> set, String col) {
            for (String c : set) if (c.equalsIgnoreCase(col)) return true;
            return false;
        }

        public boolean destroy(Object id) {
            query().where("id", id).delete();
            notifyChange("delete", id);
            return true;
        }

        private void notifyChange(String action, Object id) {
            if (liveChannel != null && !liveChannel.isEmpty()) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("action", action);
                p.put("id", id);
                // Not before COMMIT: subscribers would re-read a row that isn't visible yet, or that a ROLLBACK undoes
                LynDb.connection().afterCommit(() -> LiveHub.global().notify(liveChannel, p));
            }
        }
    }

    static String preview(String s) {
        String t = s.replaceAll("[\\x00-\\x1f\\x7f]", "?");
        return t.length() > 64 ? t.substring(0, 64) + "…" : t;
    }

    public static final class Migrator {
        private final Conn conn;

        public Migrator() { this(LynDb.connection()); }
        public Migrator(Conn conn) { this.conn = conn; }

        public List<String> run(Map<String, String> migrations) {
            conn.execute("CREATE TABLE IF NOT EXISTS _lyn_migrations (name TEXT PRIMARY KEY, applied_at TEXT NOT NULL);");
            Set<String> applied = new HashSet<>();
            for (Map<String, Object> r : conn.query("SELECT name FROM _lyn_migrations;")) {
                applied.add(String.valueOf(r.get("name")));
            }
            List<String> ran = new ArrayList<>();
            for (Map.Entry<String, String> e : migrations.entrySet()) {
                if (applied.contains(e.getKey())) continue;
                conn.execute(e.getValue());
                conn.execute("INSERT INTO _lyn_migrations (name, applied_at) VALUES (?, ?);",
                    Java8.<Object>listOf(e.getKey(), Instant.now().toString()));
                ran.add(e.getKey());
            }
            return ran;
        }
    }
}
