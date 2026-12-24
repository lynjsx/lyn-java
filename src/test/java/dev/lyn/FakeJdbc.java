package dev.lyn;

import dev.lyn.db.LynDb;
import dev.lyn.util.Java8;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/**
 * A database behind JDBC for tests, without a driver to download: java.sql's interfaces over the sqlite3 program, under
 * the product name of the database it stands for. It keeps a connection's state (auto-commit, read-only, SQLite's
 * query_only), refuses writes while it is read-only, matches metadata patterns as LIKE does, and logs what changed it.
 */
public final class FakeJdbc {
    private static int count;

    public final String product;
    public final List<String> log = Collections.synchronizedList(new ArrayList<String>());
    /** The values statements were run with: PostgreSQL refuses one of another type than the column's, which SQLite doesn't. */
    public final List<Object> bound = Collections.synchronizedList(new ArrayList<Object>());
    /** Names of methods that throw, as a driver without them does. */
    public final Set<String> unsupported = new HashSet<>();
    /** What every call answers while the server is gone; null while it is there. */
    public volatile String down;
    private final LynDb.Conn engine;
    private boolean autoCommit = true, readOnly = false, queryOnly = false;
    public final Connection connection = proxy(Connection.class, this::connection);

    public FakeJdbc(String product, Path file) {
        this.product = product;
        this.engine = new LynDb.Conn(file.toString(), false, null);
    }

    public boolean writable() { return autoCommit && !readOnly && !queryOnly; }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler h) {
        final int id = ++count;
        return (T) Proxy.newProxyInstance(FakeJdbc.class.getClassLoader(), new Class<?>[] { type }, (p, m, args) -> {
            switch (m.getName()) {
                case "hashCode": return id;
                case "equals": return p == args[0];
                case "toString": return type.getSimpleName() + "#" + id;
                case "close": return null;
                default: return h.invoke(p, m, args == null ? new Object[0] : args);
            }
        });
    }

    private void supported(String method) throws SQLException {
        if (down != null) throw new SQLException(down);
        if (!unsupported.contains(method)) return;
        if (method.equals("getSchema")) throw new AbstractMethodError("a driver from before JDBC 4.1");
        throw new SQLFeatureNotSupportedException(method + " is not supported");
    }

    private Object connection(Object self, java.lang.reflect.Method m, Object[] args) throws Throwable {
        supported(m.getName());
        switch (m.getName()) {
            case "getMetaData": return proxy(DatabaseMetaData.class, this::metaData);
            case "createStatement": return proxy(Statement.class, statement(null));
            case "prepareStatement": return proxy(PreparedStatement.class, statement((String) args[0]));
            case "getAutoCommit": return autoCommit;
            case "setAutoCommit": autoCommit = (Boolean) args[0]; log.add("autoCommit=" + autoCommit); return null;
            case "isReadOnly": return readOnly;
            case "setReadOnly": readOnly = (Boolean) args[0]; log.add("readOnly=" + readOnly); return null;
            case "commit": case "rollback": log.add(m.getName()); return null;
            case "getCatalog": return "shop";
            case "getSchema": return "public";
            case "isClosed": return false;
            default: throw new SQLFeatureNotSupportedException("Connection." + m.getName());
        }
    }

    private List<Map<String, Object>> run(String sql, List<Object> params) throws SQLException {
        if (params != null) bound.addAll(params);
        String s = sql.trim().toUpperCase(Locale.ROOT);
        if (s.equals("PRAGMA QUERY_ONLY")) return Collections.singletonList(Java8.<String, Object>linkedMap("query_only", queryOnly ? 1 : 0));
        if (s.startsWith("PRAGMA QUERY_ONLY")) {
            queryOnly = s.endsWith("ON") || s.endsWith("1");
            log.add("query_only=" + queryOnly);
            return Collections.emptyList();
        }
        if (s.endsWith(" FOR UPDATE")) { // (SQLite has one writer, and no such words)
            log.add(sql.trim());
            sql = sql.trim().substring(0, sql.trim().length() - " FOR UPDATE".length());
        }
        boolean read = s.startsWith("SELECT") || s.startsWith("PRAGMA") || s.startsWith("WITH");
        if (!read && (readOnly || queryOnly)) throw new SQLException("attempt to write a readonly database");
        try {
            if (read) return engine.query(sql, params);
            return Collections.singletonList(Java8.<String, Object>linkedMap("updated", engine.isJdbc() ? 0 : engine.statement(inline(sql, params))));
        } catch (RuntimeException e) {
            throw new SQLException(e.getMessage(), e);
        }
    }

    private String inline(String sql, List<Object> params) {
        for (Object p : params) sql = sql.replaceFirst("\\?", java.util.regex.Matcher.quoteReplacement(engine.quoteVal(p)));
        return sql;
    }

    private InvocationHandler statement(String prepared) {
        final List<Object> params = new ArrayList<>();
        final int[] updated = { -1 };
        return (self, m, args) -> {
            supported(m.getName());
            String sql = prepared != null ? prepared : args.length > 0 && args[0] instanceof String ? (String) args[0] : null;
            switch (m.getName()) {
                case "setQueryTimeout": return null;
                case "setObject":
                    while (params.size() < (Integer) args[0]) params.add(null);
                    params.set((Integer) args[0] - 1, args[1]);
                    return null;
                case "executeQuery": return rows(run(sql, params));
                case "execute": case "executeUpdate": {
                    List<Map<String, Object>> r = run(sql, params);
                    updated[0] = !r.isEmpty() && r.get(0).get("updated") instanceof Number ? ((Number) r.get(0).get("updated")).intValue() : -1;
                    return m.getName().equals("execute") ? (Object) (updated[0] < 0) : (Object) Math.max(0, updated[0]);
                }
                case "getUpdateCount": return updated[0];
                case "getGeneratedKeys": return rows(engine.query("SELECT max(rowid) AS id FROM " + prepared.split("(?i)INTO\\s+")[1].split("[\\s(]")[0].replace('`', '"')));
                default: throw new SQLFeatureNotSupportedException("Statement." + m.getName());
            }
        };
    }

    /** Values as a driver hands them out: columns called *_bin are bytes, *_at timestamps, *_dec exact decimals. */
    private static Object value(String column, Object v) {
        if (!(v instanceof String)) return v;
        if (column.endsWith("_bin")) return ((String) v).getBytes(StandardCharsets.UTF_8);
        if (column.endsWith("_at") && ((String) v).matches("[\\d-]+ .*")) return Timestamp.valueOf((String) v);
        if (column.endsWith("_dec")) return new java.math.BigDecimal((String) v);
        return v;
    }

    private static ResultSet rows(List<Map<String, Object>> rows) {
        final int[] at = { -1 };
        final List<String> columns = rows.isEmpty() ? Collections.<String>emptyList() : new ArrayList<>(rows.get(0).keySet());
        return proxy(ResultSet.class, (self, m, args) -> {
            switch (m.getName()) {
                case "next": return ++at[0] < rows.size();
                case "getObject": { String c = columns.get((Integer) args[0] - 1); return value(c, rows.get(at[0]).get(c)); }
                case "getString": { Object v = rows.get(at[0]).get(args[0]); return v == null ? null : String.valueOf(v); }
                case "getInt": return ((Number) rows.get(at[0]).get(args[0] instanceof Integer ? columns.get((Integer) args[0] - 1) : args[0])).intValue();
                case "getMetaData": return proxy(ResultSetMetaData.class, (md, mm, a) -> mm.getName().equals("getColumnCount") ? (Object) columns.size() : columns.get((Integer) a[0] - 1));
                default: throw new SQLFeatureNotSupportedException("ResultSet." + m.getName());
            }
        });
    }

    private Object metaData(Object self, java.lang.reflect.Method m, Object[] args) throws Throwable {
        supported(m.getName());
        boolean known = args.length < 3 || product.equals("MySQL") == "shop".equals(args[0]);
        switch (m.getName()) {
            case "getDatabaseProductName": return product;
            case "getSearchStringEscape": return "\\";
            case "getTables": return rows(known ? engine.query("SELECT name AS TABLE_NAME FROM sqlite_master WHERE type = 'table' ORDER BY rowid DESC") : Collections.<Map<String, Object>>emptyList());
            case "getPrimaryKeys": return rows(engine.query("SELECT p.name AS COLUMN_NAME FROM pragma_table_info(?) p WHERE p.pk > 0", Java8.<Object>listOf(args[2])));
            case "getColumns": return rows(engine.query("SELECT m.name AS TABLE_NAME, p.name AS COLUMN_NAME, p.type AS TYPE_NAME, 1 - p.\"notnull\" AS NULLABLE, p.dflt_value AS COLUMN_DEF"
                + " FROM sqlite_master m JOIN pragma_table_info(m.name) p WHERE m.type = 'table' AND m.name LIKE ? ESCAPE '\\' ORDER BY m.name, p.cid", Java8.<Object>listOf(args[2])));
            default: throw new SQLFeatureNotSupportedException("DatabaseMetaData." + m.getName());
        }
    }
}
