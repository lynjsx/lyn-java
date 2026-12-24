package dev.lyn.db;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** What the SQL Runner reads from the sqlite3 program: the versions write control characters and BLOBs differently. */
public final class SqliteOutputTest {
    private static int assertions;

    private SqliteOutputTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        quoteMode();
        theProgramHere();
        return assertions;
    }

    /** As sqlite3 3.46 writes it, whichever version is installed. */
    private static void quoteMode() {
        List<Map<String, Object>> rows = LynDb.Conn.quotedRows("'it''s, \"x\"','n','b','t','f'\n"
            + "1,-9223372036854775808,X'0001ff','\u00e9\t\u001b\n\r\nit''s, ''',0.1000000000000000055\r\n"
            + "NULL,9223372036854775808.0,x'','',Inf\n'NULL',1.0,X'41','X''00''',-Inf\n");
        eq(3, rows.size(), "a row for each line, not for a line break in a text");
        eq("[it's, \"x\", n, b, t, f]", rows.get(0).keySet().toString(), "the names, in their order");
        eq(1L, rows.get(0).get("it's, \"x\""), "a whole number");
        eq(Long.MIN_VALUE, rows.get(0).get("n"), "the smallest one");
        eq("[0, 1, -1]", Arrays.toString((byte[]) rows.get(0).get("b")), "a BLOB's bytes");
        eq("\u00e9\t\u001b\n\r\nit's, '", rows.get(0).get("t"), "control characters, line breaks, commas and quotes in a text");
        eq(0.1, rows.get(0).get("f"), "a number with a point");
        ok(rows.get(1).containsKey("it's, \"x\"") && rows.get(1).get("it's, \"x\"") == null, "NULL");
        eq(0, ((byte[]) rows.get(1).get("b")).length, "an empty BLOB");
        eq("", rows.get(1).get("t"), "an empty text");
        eq(Double.POSITIVE_INFINITY, rows.get(1).get("f"), "infinity");
        eq("NULL", rows.get(2).get("it's, \"x\""), "the text NULL is not NULL");
        eq("X'00'", rows.get(2).get("t"), "and a text like a BLOB is a text");
        eq(1.0, rows.get(2).get("n"), "1.0 keeps its point");
        eq(Double.NEGATIVE_INFINITY, rows.get(2).get("f"), "below zero too");
        eq(0, LynDb.Conn.quotedRows("").size(), "nothing");
        eq(0, LynDb.Conn.quotedRows("'a','b'").size(), "only names: no rows");
        eq("[{a=}]", LynDb.Conn.quotedRows("'a'\n'").toString(), "output that ends too soon");
    }

    /** The same values through the program that is installed: the same answer from every version. */
    private static void theProgramHere() throws Exception {
        Path dir = Files.createTempDirectory("lyn-sqlite-output");
        LynDb.Conn db = LynDb.openSqlite(dir.resolve("a.db").toString());
        Map<String, Object> out = db.readOnlySelect("SELECT 1 AS \"it's, \"\"x\"\"\", 'a' || char(27, 1) || '\\u0041''s' AS t, x'0001ff' AS b, 'u001b' AS letters, NULL AS n, 0.1 AS f,\n"
            + " 'two' || char(10) || 'lines, ' || char(9) AS lines, '' AS e UNION ALL SELECT 2, 't', NULL, 3, 'n', 1.0, 'x', '\u00e9\ud83d\ude42'", 10);
        eq(2, out.get("count"), "two rows");
        Map<?, ?> first = (Map<?, ?>) ((List<?>) out.get("rows")).get(0), second = (Map<?, ?>) ((List<?>) out.get("rows")).get(1);
        eq(1L, first.get("it's, \"x\""), "a name with quotes");
        eq("a\u001b\u0001\\u0041's", first.get("t"), "control characters, a backslash and a quote in one text");
        Object blob = first.get("b"); // a BLOB is bytes in quote mode, and one character a byte in -json
        eq("[0, 1, -1]", Arrays.toString(blob instanceof byte[] ? (byte[]) blob : String.valueOf(blob).getBytes(StandardCharsets.ISO_8859_1)), "every byte of a BLOB");
        eq("u001b", first.get("letters"), "letters that look like an escape");
        ok(first.containsKey("n") && first.get("n") == null, "NULL");
        eq(0.1, first.get("f"), "a number");
        eq("two\nlines, \t", first.get("lines"), "line breaks");
        eq("", first.get("e"), "an empty text");
        eq("\u00e9\ud83d\ude42", second.get("e"), "text past ASCII");
        eq(0, db.readOnlySelect("SELECT 1 AS a WHERE 0", 10).get("count"), "no rows");
        eq(1, ((List<?>) db.readOnlySelect("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 5) SELECT i FROM n", 1).get("rows")).size(), "the first rows only");
        ok(((Map<?, ?>) ((List<?>) db.readOnlySelect("EXPLAIN QUERY PLAN SELECT 1", 10).get("rows")).get(0)).containsKey("detail"), "a query plan is rows too");
        try {
            db.readOnlySelect("SELECT nope", 1);
            ok(false, "an error is one");
        } catch (RuntimeException e) {
            ok(e.getMessage().startsWith("SQLite error: ") && e.getMessage().contains("no such column: nope"), "sqlite3's message, each version's words: " + e.getMessage());
        }
    }

    private static void ok(boolean yes, String what) {
        assertions++;
        if (!yes) throw new AssertionError(what);
    }

    private static void eq(Object expected, Object got, String what) {
        ok(Objects.equals(expected, got), what + " — expected <" + expected + "> but got <" + got + ">");
    }
}
