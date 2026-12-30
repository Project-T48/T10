package com.projectt48.T10.db;

import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * The PostgreSQL database a target names, when the server has none of that name: T10 creates it —
 * from the server's maintenance database — instead of failing on the first connection, as it does
 * for a missing schema (DbManager). A refusal is said as one, with what to do.
 */
public final class PostgresDatabases {

    /** SQLState of "database does not exist". */
    private static final String MISSING = "3D000";
    /** SQLState of "database already exists": another start created it meanwhile. */
    private static final String DUPLICATE = "42P04";
    /** Where a login can always connect to ask for a creation, in this order. */
    private static final List<String> MAINTENANCE = List.of("postgres", "template1");
    /** The name goes in a quoted identifier: nothing that could end it (DbTargetRules). */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,63}");

    private PostgresDatabases() {
        // utility class
    }

    /** Whether this connection failure says the server has no database of that name. */
    public static boolean isMissing(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && MISSING.equals(sql.getSQLState())) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    /**
     * Creates this database on the server, unless it is there by now.
     *
     * @param properties the driver properties of the connection: login, password, parameters
     * @throws IllegalArgumentException the name could not be put in a statement
     * @throws IllegalStateException the account may not create it, or no maintenance database answered
     */
    public static void create(String host, int port, String database, Properties properties) {
        requireName(database);
        SQLException last = null;
        for (String maintenance : MAINTENANCE) {
            try (Connection connection = DriverManager.getConnection(url(host, port, maintenance), properties)) {
                if (exists(connection, database)) {
                    return;
                }
                try (Statement statement = connection.createStatement()) {
                    // The name is checked above: never text that could end the statement.
                    statement.execute("CREATE DATABASE \"" + database + "\"");
                }
                LogAPI.infoFor("T10", "PostgresDatabases", "[T10] Database '" + database + "' created on " + host + ":" + port
                        + ": the server had none of that name.");
                return;
            } catch (SQLException e) {
                if (DUPLICATE.equals(e.getSQLState())) {
                    return;
                }
                last = e;
            }
        }
        throw new IllegalStateException("[T10] Database '" + database + "' cannot be created: "
                + (last == null ? "no maintenance database to ask." : last.getMessage())
                + " Create it, or give this account the right to do so (CREATEDB).", last);
    }

    /**
     * Whether this account may create a database — nothing is created: what the panel's test says
     * before anything is saved.
     *
     * @return null when it may, else why not
     */
    public static @Nullable String whyNotCreatable(String host, int port, Properties properties) {
        SQLException last = null;
        for (String maintenance : MAINTENANCE) {
            try (Connection connection = DriverManager.getConnection(url(host, port, maintenance), properties);
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT rolcreatedb OR rolsuper FROM pg_roles WHERE rolname = current_user");
                 ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1) ? null : "this account may not create databases.";
            } catch (SQLException e) {
                last = e;
            }
        }
        return "no maintenance database answered" + (last == null ? "." : " (SQLState " + last.getSQLState() + ").");
    }

    private static boolean exists(Connection connection, String database) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM pg_database WHERE datname = ?")) {
            statement.setString(1, database);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    private static void requireName(String database) {
        if (database == null || !NAME.matcher(database).matches()) {
            throw new IllegalArgumentException("[T10] Database name refused: [" + database + "]. Letters, digits, _ and -.");
        }
    }

    private static String url(String host, int port, String database) {
        return String.format("jdbc:postgresql://%s:%d/%s", host, port, database);
    }
}
