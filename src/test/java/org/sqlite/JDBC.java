package org.sqlite;

import dev.lyn.FakeJdbc;

import java.nio.file.Paths;
import java.sql.*;
import java.util.Properties;
import java.util.logging.Logger;

/** Stands in for the SQLite JDBC driver (xerial's has this name), which lyn-java uses where there is no sqlite3 program. */
public final class JDBC implements Driver {
    static {
        try { DriverManager.registerDriver(new JDBC()); } catch (SQLException e) { throw new ExceptionInInitializerError(e); }
    }

    @Override public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) return null;
        if (url.contains("locked")) throw new SQLException("database is locked");
        return new FakeJdbc("SQLite", Paths.get(url.substring("jdbc:sqlite:".length()))).connection;
    }

    @Override public boolean acceptsURL(String url) { return url.startsWith("jdbc:sqlite:"); }
    @Override public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
    @Override public int getMajorVersion() { return 3; }
    @Override public int getMinorVersion() { return 0; }
    @Override public boolean jdbcCompliant() { return false; }
    @Override public Logger getParentLogger() { return Logger.getGlobal(); }
}
