package dev.lyn.studio;

import dev.lyn.util.Java8;

import java.util.*;

/** Which columns each placeholder of a statement belongs to; the cases are lyn-php's. */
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
            { "insert\n into	t(a,secret)values(1,?)", "secret" },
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
            { "SELECT * FROM (VALUES ROW(?, 1), ROW(2, ?)) AS v (a, secret)", "a+? secret+?" },
            { "SELECT * FROM t WHERE a = 1 AND \"t\".\"secret\" = ? OR b <> ? LIMIT ? OFFSET ?", "secret b  " },
            { "SELECT * FROM t WHERE secret IN (?, ?) AND b NOT IN (?) AND c NOT LIKE ? AND ? < d", "secret secret b c d" },
            { "SELECT * FROM t WHERE secret BETWEEN ? AND ? AND ? = b", "secret secret b" },
            { "UPDATE t SET a = a + ?, secret = COALESCE(?, secret), b = CASE WHEN c = ? THEN ? ELSE b END WHERE LOWER(d) = ?", "a secret b+c b d" },
            { "UPDATE t SET a = REPLACE(a, ?, ?), b = INSERT(b, 1, 2, ?), secret = ?", "a a b secret" },
            { "SELECT * FROM t WHERE LOWER(?) = secret", "secret" },
            { "SELECT * FROM t WHERE CAST(? AS TEXT) = secret", "secret+TEXT" },
            { "SELECT ?, secret FROM t WHERE x->>'a' = ? AND data ?? 'k' AND e = ?", " x e" },
            { "SELECT '?', \"a?\", `b?` FROM t WHERE a = $$ ? $$ AND b = $x$ ? $$ $x$ AND c = ? /* ? */ -- ?", "c" },
            { "SELECT * FROM t WHERE (secret, a) = (?, ?) AND b = ?", "secret+a secret+a b" },
            { "SELECT * FROM t WHERE (a, secret) IN ((?, ?), (?, ?))", "a+secret a+secret a+secret a+secret" },
            { "UPDATE t SET (secret, a) = ROW(?, ?), b = ?", "secret+a secret+a b" },
            { "SELECT * FROM t WHERE COALESCE(secret, '') = ? AND ? = COALESCE(b, secret, 'x')", "secret b+secret" },
            { "SELECT * FROM t WHERE ? = LOWER(t.secret) OR ? = b", "secret b" },
            { "SELECT * FROM t WHERE secret || a = ? AND ? IN (b, secret)", "secret+a b+secret" },
            { "SELECT * FROM t WHERE (a = ? OR secret = ?) AND NOT (secret = 1 AND a = 2) AND b = ?", "a secret b" },
            { "SELECT * FROM t WHERE secret IS NOT DISTINCT FROM ? AND SUBSTRING(secret FROM ? FOR 2) = b", "secret b+secret" },
            { "SELECT * FROM t WHERE ? = (SELECT secret FROM u WHERE id = ? LIMIT 1) AND a = ?::text", "secret id a" },
            { "SELECT ARRAY[?], b FROM t WHERE secret && ARRAY[?] AND ARRAY[?, 1] = a AND secret = ANY(ARRAY[?])", " secret a secret" },
            { "UPDATE t SET a = ARRAY[?], secret = ARRAY[b, ?]", "a secret+b" },
            { "SELECT * FROM t WHERE CASE secret WHEN ? THEN 1 WHEN ? THEN ? ELSE ? END = b", "b+secret b+secret b b" },
            { "SELECT * FROM t WHERE CASE ? WHEN 1 THEN 2 WHEN secret THEN a END = b", "b+secret" },
            { "SELECT CASE WHEN secret = ? AND c = ? THEN b WHEN c = ? THEN ? END, CASE a WHEN 1 THEN 2 WHEN ? END FROM t", "secret c c  a" },
            { "SELECT 1 WHERE c1 || c2 || c3 || c4 || c5 || c6 || c7 || c8 || c9 || c10 || c11 || c12 || c13 || c14 || c15 || c16 || c17 || c18 || c19 || c20 || c21 || c22 || c23 || c24 || c25 || c26 || c27 || c28 || c29 || c30 || c31 || c32 || c33 || c34 || c35 || c36 || c37 || c38 || c39 || c40 || c41 || c42 || c43 || c44 || c45 || c46 || c47 || c48 || c49 || c50 || c51 || c52 || c53 || c54 || c55 || c56 || c57 || c58 || c59 || c60 = ?", "c1+c2+c3+c4+c5+c6+c7+c8+c9+c10+c11+c12+c13+c14+c15+c16+c17+c18+c19+c20+c21+c22+c23+c24+c25+c26+c27+c28+c29+c30+c31+c32+c33+c34+c35+c36+c37+c38+c39+c40+c41+c42+c43+c44+c45+c46+c47+c48+c49+c50+?" },
            { "INSERT INTO t (a, secret) SELECT ?, ? UNION SELECT ?, ? INTERSECT SELECT ?, ?", "a secret a secret a secret" },
            { "INSERT INTO t (a, secret) (SELECT ?, ?) UNION ALL ((SELECT ?, ?)) ORDER BY 1 LIMIT ?", "a secret a secret " },
            { "INSERT INTO t (a, secret) SELECT u.*, ? FROM u", "?" },
            { "INSERT INTO t (a, secret) SELECT 1, 2 * ? FROM u ON CONFLICT (a) DO UPDATE SET b = ?", "secret b" },
            { "INSERT INTO t (a, secret) (VALUES (?, ?))", "a secret" },
            { "INSERT INTO t (a, secret) WITH u AS (SELECT ? AS x, ? AS y WHERE n = ?), v AS (SELECT 1) SELECT x, ? FROM u", "?+x ?+y n secret" },
            { "INSERT INTO t (a, secret) WITH u (x, secret) AS (VALUES (?, 1)) VALUES (?, ?)", "x+secret+? a secret" },
            { "UPDATE t SET secret = v.x FROM (SELECT ? AS x FROM w WHERE n = ?) v WHERE t.id = ?", "?+x n id" },
            { "SELECT COUNT(*) FROM (SELECT * FROM t WHERE a = ? AND secret = ?) AS s JOIN unnest(?) AS token ON b = ?", "a secret token+? b" },
            { "WITH secrets AS (INSERT INTO t (a, secret) VALUES (?, ?) RETURNING id), d AS (UPDATE t SET a = ?, secret = ? WHERE b = ?) SELECT 1", "a secret a secret b" },
            { "MERGE INTO t USING (SELECT 1 AS b, ?) AS s ON (t.a = s.a) WHEN MATCHED THEN UPDATE SET c = ?", "? c" },
            { "SELECT * FROM t WHERE data->>'secret' = ? AND data->>'a' = ? AND b = 'secret'", "data+'secret' data" },
            { "UPDATE t SET data = json_set(data, '$.secret', ?), b = ? WHERE kind = 'secret' AND c = ?", "data+'$.secret' b c" },
            { "SELECT set_secret(?, ?), LOWER(?)", "set_secret set_secret " },
            { "SELECT 'secretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecretsecret' || ?", "" },
            { "WITH u AS (SELECT LOWER(secret) AS s, b AS c FROM t AS b) SELECT * FROM u WHERE s = ? AND C = ?", "s+secret C+b" },
            { "SELECT x AS y, CAST(b AS y) FROM (SELECT secret AS X FROM t) AS u WHERE y = ? AND b = ?", "y+x+secret b" },
            { "SELECT c1 AS k, c2 AS k, c3 AS k, c4 AS k, c5 AS k, c6 AS k, c7 AS k, c8 AS k, c9 AS k, c10 AS k, c11 AS k, c12 AS k, c13 AS k, c14 AS k, c15 AS k, c16 AS k, c17 AS k, c18 AS k, c19 AS k, c20 AS k, c21 AS k, c22 AS k, c23 AS k, c24 AS k, c25 AS k, c26 AS k, c27 AS k, c28 AS k, c29 AS k, c30 AS k, c31 AS k, c32 AS k, c33 AS k, c34 AS k, c35 AS k, c36 AS k, c37 AS k, c38 AS k, c39 AS k, c40 AS k, c41 AS k, c42 AS k, c43 AS k, c44 AS k, c45 AS k, c46 AS k, c47 AS k, c48 AS k, c49 AS k, c50 AS k, c51 AS k, c52 AS k, c53 AS k, c54 AS k, c55 AS k, c56 AS k, c57 AS k, c58 AS k, c59 AS k, c60 AS k WHERE k = ?", "k+c1+c2+c3+c4+c5+c6+c7+c8+c9+c10+c11+c12+c13+c14+c15+c16+c17+c18+c19+c20+c21+c22+c23+c24+c25+c26+c27+c28+c29+c30+c31+c32+c33+c34+c35+c36+c37+c38+c39+c40+c41+c42+c43+c44+c45+c46+c47+c48+c49+?" },
            { "SELECT 1 FROM t WHERE (SELECT * FROM u) = ? AND a = ?", "? a" },
            { "SELECT 1 FROM t WHERE ? IN (SELECT u.* FROM u) AND ? = (SELECT COUNT(*) FROM u)", "? " },
            { "SELECT 1 FROM t WHERE ? IN (SELECT a, * FROM u) OR ? IN (SELECT DISTINCT * FROM u) OR ? IN (TABLE u) OR 2 * ? = b", "a+? ? ?+TABLE+u b" },
            { "INSERT INTO t (a, secret, b, c) VALUES (?3, ?1, ?, ?1)", "secret+c ? a b" },
            { "SELECT 1 WHERE a = ?3", "? ? a" },
            { "UPDATE t SET secret = u.s FROM unnest(?, ?) AS u (id, s) WHERE t.id = u.id AND b = ?", "id+s+? id+s+? b" },
            { "SELECT * FROM login(?, LOWER(?)) WHERE a = ?", "? ? a" },
            { "INSERT INTO t (a, secret) VALUES (1, :v) ON CONFLICT DO UPDATE SET n = :n::int", ":v=secret :n=n" },
            { ")) ] END , ? (", "" },
            // JDBC has only ?; what else can stand in a statement
            { "SELECT a ! b, $x, $1", "" },
            { "SELECT 1 /* ? ", "" },
            { "SELECT `a` -- ?", "" },
            { "SELECT 1 FROM t WHERE a = ? AND $x$ no end", null },
            { "SELECT 1 FROM t WHERE tags[1] = ? AND x[] = ? AND [a:b] = ?", "tags+1 x :b=a a" },
            { "INSERT INTO t (a, secret) SELECT CAST(? AS TEXT), ?::text", "a+TEXT secret" },
        };
        for (String[] c : cases) {
            List<SqlPlaceholders.Found> found = SqlPlaceholders.read(c[0], -1);
            StringJoiner said = new StringJoiner(" ");
            if (found != null) for (SqlPlaceholders.Found f : found) said.add(f.toString());
            eq(String.valueOf(c[1]), found == null && c[1] == null ? "null" : said.toString(), c[0]);
        }
        StringJoiner many50 = new StringJoiner(" || "), as = new StringJoiner(", "), names50 = new StringJoiner("+"), names49 = new StringJoiner("+");
        for (int i = 1; i <= 60; i++) {
            many50.add("c" + i);
            as.add("c" + i + " AS k");
            if (i <= 50) names50.add("c" + i);
            if (i <= 49) names49.add("c" + i);
        }
        eq(names50 + "+?", columns("SELECT 1 WHERE " + many50 + " = ?", 1), "more columns than are named");
        eq("k+" + names49 + "+?", columns("SELECT " + as + " WHERE k = ?", 1), "also of another name");
        eq("", columns("SELECT '" + Java8.repeat("secret", 40) + "' || ?", 1), "a long text is no name");
        eq("", columns("SELECT $$" + Java8.repeat("secret", 40) + "$$ || ?", 1), "nor one between dollars");
        eq("$$secret$$", columns("SELECT $$secret$$ || ?", 1), "a short one is");

        // In MySQL \\' doesn't end a text, elsewhere it does: the number of values tells which it is
        eq("b", columns("INSERT INTO t (a, b) VALUES ('x\\', ?)", 1), "a backslash that is one");
        eq("secret", columns("INSERT INTO t (a, b, secret) VALUES ('x\\'?', 2, ?)", 1), "a backslash that takes the quote along");
        for (int times = 1; times <= 3; times++) eq("secret", columns("UPDATE t SET a = '" + Java8.repeat("it\\'s ?", times) + "', secret = ?", 1), times + " of them");
        // Both can be: a value has the columns of either
        eq("b+secret c", columns("INSERT INTO t (a, secret, b) VALUES ('x\\',\\'', ?, 1) ON CONFLICT DO UPDATE SET c = ?", 2), "both readings");
        eq("[:v=b, :v=secret]", String.valueOf(SqlPlaceholders.read("INSERT INTO t (a, secret, b) VALUES ('x\\',\\'', :v, 1)", -1)), "of a named one");
        // Another number of values than placeholders: nothing is said
        eq("? ? ?", columns("SELECT 1 WHERE a = ?", 3), "too few");
        eq("?", columns("SELECT 1", 1), "none");
        eq("", columns("SELECT 1", 0), "and no value");
        eq("? ?", columns(null, 2), "no statement");
        // Words and brackets where they can't be: the statement is wrong, or was misread, and nothing is said
        for (String sql : new String[] {
            "SELECT CASE a ? THEN 1 SELECT ? ; ELSE 3 END", "CASE 0 ? ELSE UPDATE THEN USING (THEN", "SELECT CASE a WHEN 1 THEN ? SELECT ? END", "SELECT CASE a WHEN ? THEN 1 FROM t", "CASE [ ? ] THEN INSERT INSERT t (a) THEN",
            "SELECT 1 WHERE a = ?) OR b = ?", "SELECT 1 WHERE a = (? ; b = ?", "INSERT INTO t (a, b) VALUES (?, ?", "INSERT INTO t (a, b) VALUES (? ; ?)", "SELECT (CASE WHEN a = ?) FROM t", "SELECT 1 WHERE a = ?300000000", "SELECT 1 WHERE a = ?3000000000000000000000",
            // A text that doesn't end: it began somewhere else than it looks
            "SELECT 1 # it's\n WHERE a = ?", "SELECT 1 WHERE $x$ = $y$ AND a = ?", "UPDATE t SET b = \"x, a = ?", "UPDATE t SET `b = 1, a = ?" }) {
            int marks = sql.length() - sql.replace("?", "").length();
            StringJoiner nothing = new StringJoiner(" ");
            for (int i = 0; i < marks; i++) nothing.add("?");
            eq(nothing.toString(), columns(sql, marks), sql);
        }

        List<List<String>> many = soon("INSERT INTO t (a, secret) VALUES " + Java8.repeat("(?, ?), ", 4_999) + "(?, ?) -- '" + Java8.repeat("x", 50_000), 10_000);
        eq("[[a], [secret]]", many.subList(9_998, 10_000).toString(), "many rows");
        for (String part : new String[] { "it''s ", "\\'" }) eq("[[secret]]", soon("UPDATE t SET a = '" + Java8.repeat(part, 30_000) + "', secret = ?", 1).toString(), "a long text");
        eq("?", columns("UPDATE t SET a = '" + Java8.repeat("x", 200_000) + "', secret = ?", 1), "too long");
        eq("secret", columns("SELECT " + Java8.repeat("(", 499) + "secret = ?" + Java8.repeat(")", 499), 1), "499 brackets");
        eq(Java8.repeat("x", 512), columns("UPDATE t SET [" + Java8.repeat("x", 512) + "] = ?", 1), "a long name in brackets");
        // Brackets that nobody closes: nothing is known then
        for (String[] d : new String[][] { { "", "(a, " }, { "(", "(" }, { "VALUES (", "(" }, { "CASE ", "CASE " }, { "x", "[x" }, { "INSERT INTO t VALUES (", "INSERT INTO t VALUES (" } }) {
            eq("[[?]]", soon(d[0] + Java8.repeat(d[1], 190_000 / d[1].length()) + " ?", 1).toString(), "endless " + d[1]);
        }
        // Nor do these take long: a request waits for them
        StringJoiner names = new StringJoiner(",");
        for (int i = 1; i <= 20_000; i++) names.add("b" + i + "=?");
        StringBuilder deep = new StringBuilder(), tags = new StringBuilder();
        for (int i = 1; i <= 490; i++) deep.append("a").append(i).append(" = (");
        for (int i = 1; i <= 20_000; i++) tags.append("$a").append(i).append("$ ");
        String[][] slow = { { "(", "" }, { "CASE ", "" }, { "[x", "" }, { "? ", "" }, { "? a ", "" }, { ":a", "" }, { "INSERT(", "" }, { "INSERT(a ", "" }, { "REPLACE(a,", "" }, { "INSERT INTO t OUTPUT a ", "" }, { "$a ", "" }, { "(?)", "" },
            { "a=?1 OR ", "" }, { "VALUES (?),", "" }, { "(VALUES (?)) AS s (a) ", "" }, { "CASE a WHEN ? END ", "" }, { "UNION SELECT ?, ? ", "INSERT INTO t (a, b) SELECT 1, 2 " }, { "?,", Java8.repeat("a = (", 490) }, { "b", Java8.repeat("? ", 40_000) } };
        for (String[] s : slow) soon(s[1] + Java8.repeat(s[0], 190_000 / s[0].length()), -1);
        soon(deep + names.toString(), -1);
        soon(tags.toString(), -1);
        return assertions;
    }

    /** The columns, in less than a second of this thread's time (the clock's depends on what else the computer does). */
    private static List<List<String>> soon(String sql, int count) {
        java.lang.management.ThreadMXBean time = java.lang.management.ManagementFactory.getThreadMXBean();
        if (count < 0) count = sql.length() - sql.replace("?", "").length();
        long since = time.getCurrentThreadCpuTime();
        List<List<String>> out = SqlPlaceholders.columns(sql, count);
        long took = (time.getCurrentThreadCpuTime() - since) / 1_000_000;
        assertions++;
        if (took > 1_000) throw new AssertionError(sql.substring(0, Math.min(40, sql.length())) + " takes " + took + " ms");
        return out;
    }

    private static String columns(String sql, int count) {
        StringJoiner out = new StringJoiner(" ");
        for (List<String> c : SqlPlaceholders.columns(sql, count)) out.add(String.join("+", c));
        return out.toString();
    }

    private static void eq(String expected, String actual, String what) {
        assertions++;
        if (!expected.equals(actual)) throw new AssertionError(what + " — expected <" + expected + "> but got <" + actual + ">");
    }
}
