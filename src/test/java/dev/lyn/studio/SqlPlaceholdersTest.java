package dev.lyn.studio;

import dev.lyn.util.Java8;

import java.util.*;

/** Which column each placeholder of a statement belongs to; the cases are lyn-php's and lyn-go's, those for JDBC's ? alone. */
public final class SqlPlaceholdersTest {
    private static int assertions = 0;

    private SqlPlaceholdersTest() {}

    public static int runAll() {
        assertions = 0;
        String[][] cases = {
            { "INSERT INTO t (a, secret, b) VALUES (1, ?, ?)", "secret b" },
            { "INSERT INTO t (a, secret, b) VALUES ('x, (?', ?, NULL), (?, 'it''s', ?)", "secret a b" },
            { "INSERT INTO t (a, secret, b) VALUES (COALESCE(?, 1, 2), LOWER(?), ?)", "a secret b" },
            { "INSERT INTO t (a, b, secret) VALUES (?, -1.5e3, ?),(?,?,?)", "a secret a b secret" },
            { "INSERT INTO t (a, secret) VALUES (/* , ? */ 1, -- , ?\n ?)", "secret" },
            { "INSERT INTO t (a, tags, secret) VALUES (1, ARRAY[?, ?], ?)", "tags tags secret" },
            { "INSERT INTO t (a, secret) VALUES (CASE WHEN ? THEN 1 ELSE 2 END, ?)", "a secret" },
            { "INSERT INTO t (a, owner) VALUES (?, (SELECT id FROM u WHERE token = ?))", "a owner+token" },
            { "INSERT INTO \"my db\".\"my (t)\" (\"a, b\", \"secret\"\" (x)\") VALUES (1, ?)", "secret\" (x)" },
            { "INSERT INTO `s`.`t` (`a`, `VALUES`, `secret`) VALUES (1, 2, ?)", "secret" },
            { "INSERT INTO [dbo].[my t] ([a], [secret (x)]) OUTPUT inserted.id VALUES (1, ?)", "secret (x)" },
            { "insert\n into\tt(a,secret)values(1,?)", "secret" },
            { "INSERT INTO t (\"ключ\", пароль) VALUES (1, ?)", "пароль" },
            { "INSERT OR REPLACE INTO t (a, secret) VALUES (1, ?)", "secret" },
            { "INSERT IGNORE INTO t (a, secret) VALUE (1, ?)", "secret" },
            { "REPLACE INTO t (a, secret) VALUES (1, ?)", "secret" },
            { "INSERT INTO t AS x (a, secret) OVERRIDING SYSTEM VALUE VALUES (1, ?)", "secret" },
            { "INSERT INTO t (a, secret) VALUES (1, ?) ON CONFLICT (a) DO UPDATE SET b = ?, secret = excluded.secret, c = ? RETURNING id", "secret b c" },
            { "INSERT INTO t (a, secret) VALUES (1, ?) ON DUPLICATE KEY UPDATE a = VALUES(a), secret = ?, b = ?", "secret secret b" },
            { "INSERT INTO t SET a = ?, secret = ?", "a secret" },
            { "INSERT INTO t (a, secret, b) SELECT 1, ?, ? FROM u WHERE id = ? UNION ALL SELECT ?, ?, 3", "secret b id a secret" },
            { "INSERT INTO t (a, secret) (SELECT 1, ? FROM u WHERE id = ?)", "secret id" },
            { "WITH u AS (SELECT id FROM v WHERE n = ?) INSERT INTO t (a, secret) SELECT id, ? FROM u", "n secret" },
            { "INSERT INTO t (a, secret) WITH u AS (SELECT 1 WHERE n = ?) SELECT 1, ? FROM u", "n secret" },
            { "INSERT INTO a (x, y) VALUES (?, ?); UPDATE b SET z = ?", "x y z" },
            { "INSERT INTO t DEFAULT VALUES", "" },
            { "INSERT INTO t VALUES (1, ?, ?)", "? ?" },
            { "INSERT INTO t SELECT ?, ? FROM u WHERE id = ?", "? ? id" },
            { "INSERT INTO t (a) VALUES (?, ?)", "a ?" },
            { "INSERT INTO t", "" },
            { "INSERT", "" },
            { "MERGE INTO t USING (SELECT ? AS [a], ? AS [secret]) AS [s] ON (t.a = s.a) WHEN NOT MATCHED THEN INSERT ([a], [secret]) VALUES ([s].[a], ?);", "a secret secret" },
            { "MERGE INTO t USING (VALUES (1, ?, ?), (?, ?, ?)) AS s (a, secret, b) ON t.a = s.a", "secret b a secret b" },
            { "SELECT * FROM (VALUES (?, ?)) v", "? ?" },
            { "SELECT * FROM (VALUES ROW(?, 1), ROW(2, ?)) AS v (a, secret)", "a secret" },
            { "SELECT * FROM t WHERE a = 1 AND \"t\".\"secret\" = ? OR b <> ? LIMIT ? OFFSET ?", "secret b  " },
            { "SELECT * FROM t WHERE secret IN (?, ?) AND b NOT IN (?) AND c NOT LIKE ? AND ? < d", "secret secret b c d" },
            { "SELECT * FROM t WHERE secret BETWEEN ? AND ? AND ? = b", "secret secret b" },
            { "UPDATE t SET a = a + ?, secret = COALESCE(?, secret), b = CASE WHEN c = ? THEN ? ELSE b END WHERE LOWER(d) = ?", "a secret b+c b d" },
            { "UPDATE t SET a = REPLACE(a, ?, ?), b = INSERT(b, 1, 2, ?), secret = ?", "a a b secret" },
            { "SELECT * FROM t WHERE LOWER(?) = secret", "secret" },
            { "UPDATE t SET secret = COALESCE(end, ?), b = CASE a WHEN 1 THEN 2 ELSE ? END", "secret b" },
            { "INSERT INTO t (a, secret) VALUES (? END], ?)", "a secret" },
            { "UPDATE t SET tags[LOWER(a]) = 1, secret = ARRAY[COALESCE(b, ?)]", "secret" },
            { "SELECT * FROM t WHERE CAST(? AS TEXT) = secret", "TEXT+secret" },
            { "SELECT ?, secret FROM t WHERE x->>'a' = ? AND data ?? 'k' AND e = ?", " x e" },
            { "SELECT '?', \"a?\", `b?` FROM t WHERE a = $$ ? $$ AND b = $x$ ? $$ $x$ AND c = ? /* ? */ -- ?", "c" },
            { ")) ] END , ? (", "" },
            { "SELECT a ! b, $x, \"open", "" },
            { "SELECT 1 /* ? ", "" },
            { "SELECT `a` -- ?", "" },
            // Several columns at once: any of them may be the secret
            { "SELECT 1 FROM t WHERE (secret, a) = (?, ?)", "secret+a secret+a" },
            { "SELECT 1 FROM t WHERE (secret, a) IN ((?, ?), (?, ?)) AND b = ?", "secret+a secret+a secret+a secret+a b" },
            { "SELECT 1 FROM t WHERE ((secret), LOWER(a)) IN (VALUES (?, ?))", "secret+a+? secret+a+?" },
            { "UPDATE t SET (secret, a) = (SELECT ?, ?), b = ?", "secret+a secret+a b" },
            { "SELECT 1 FROM t WHERE COALESCE(secret, '') = ?", "secret" },
            { "SELECT 1 FROM t WHERE (SELECT secret, b FROM x) = ? AND c = ?", "x c" },
            { "SELECT 1 FROM t WHERE (?, ?) = (secret, a)", " " },
            { "INSERT INTO t (a, secret) SELECT CAST(? AS TEXT), ?::text", "a secret" },
        };
        for (String[] c : cases) {
            List<List<String>> found = SqlPlaceholders.read(c[0], false);
            eq(c[1], text(found), c[0]);
            eq(c[1], columns(c[0], found.size()), c[0] + " with its values");
        }
        // In MySQL \\' doesn't end a text, elsewhere it does: the number of values tells which it is
        eq("b", columns("INSERT INTO t (a, b) VALUES ('x\\', ?)", 1), "a backslash that is one");
        eq("secret", columns("INSERT INTO t (a, b, secret) VALUES ('x\\'?', 2, ?)", 1), "a backslash that takes the quote along");
        // Another number of values than placeholders, or too much of it: nothing is said
        eq("? ? ?", columns("SELECT 1 WHERE a = ?", 3), "too few");
        eq("?", columns("SELECT 1", 1), "none");
        eq("", columns("SELECT 1", 0), "and no value");
        eq("secret", columns("UPDATE t SET a = '" + Java8.repeat("it''s ", 30_000) + "', secret = ?", 1), "a long text");
        eq("?", columns("UPDATE t SET a = '" + Java8.repeat("x", 200_000) + "', secret = ?", 1), "too long");
        // Brackets that nobody closes: nothing is known then, and it takes no time
        StringBuilder wide = new StringBuilder("SELECT 1 FROM t WHERE (");
        for (int i = 0; i < 40; i++) wide.append("c").append(i).append(", ");
        eq("?", columns(wide + "secret) = (?)", 1), "more columns than are named");
        String[][] deep = { { "", "(a, " }, { "(", "(" }, { "VALUES (", "(" }, { "CASE ", "CASE " }, { "x", "[x" }, { "INSERT INTO t VALUES (", "INSERT INTO t VALUES (" }, { "INSERT INTO t SELECT ", "(SELECT " } };
        for (String[] d : deep) {
            long since = System.nanoTime();
            eq("?", columns(d[0] + Java8.repeat(d[1], 190_000 / d[1].length()) + " ?", 1), "endless " + d[1]);
            if (System.nanoTime() - since > 5_000_000_000L) throw new AssertionError(d[1] + " takes " + (System.nanoTime() - since) / 1_000_000 + " ms");
        }
        eq("secret", columns("SELECT " + Java8.repeat("(", 499) + "secret = ?" + Java8.repeat(")", 499), 1), "499 brackets");
        eq(Java8.repeat("x", 512), columns("UPDATE t SET [" + Java8.repeat("x", 512) + "] = ?", 1), "a long name in brackets");
        List<List<String>> many = SqlPlaceholders.columns("INSERT INTO t (a, secret) VALUES " + Java8.repeat("(?, ?), ", 4_999) + "(?, ?) -- '" + Java8.repeat("x", 50_000), 10_000);
        eq("[[a], [secret]]", many.subList(9_998, 10_000).toString(), "many rows");
        return assertions;
    }

    private static String columns(String sql, int count) {
        return text(SqlPlaceholders.columns(sql, count));
    }

    private static String text(List<List<String>> columns) {
        StringJoiner out = new StringJoiner(" ");
        for (List<String> c : columns) out.add(String.join("+", c));
        return out.toString();
    }

    private static void eq(String expected, String actual, String what) {
        assertions++;
        if (!expected.equals(actual)) throw new AssertionError(what + " — expected <" + expected + "> but got <" + actual + ">");
    }
}
