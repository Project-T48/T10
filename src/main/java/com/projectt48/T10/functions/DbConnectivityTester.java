package com.projectt48.T10.functions;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.PostgresDatabases;
import com.projectt48.T10.internal.DbTargetCheck;
import com.projectt48.logFacility.LogAPI;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Standalone connectivity checks for every DatabaseType T10 supports — host/port/database/user/
 * password for the two remote types (PostgreSQL, H2 TCP server), a filesystem check for H2_LOCAL —
 * independent of DbManager's HikariCP pool (a lightweight, one-shot DriverManager connection with a
 * short login timeout, not meant to be reused for real traffic).
 */
public final class DbConnectivityTester {

    private static final int LOGIN_TIMEOUT_SECONDS = 5;
    private static final Pattern DATABASE_NAME = Pattern.compile("[A-Za-z0-9_-]{1,63}");

    private DbConnectivityTester() {
        // utility class
    }

    /** @param message the same in English, for the logs and the reason of a move refused at the start */
    public record Result(DbTargetCheck check, String message) {

        public boolean success() {
            return check.isAccepted();
        }
    }

    /** Attempts a real connection to a PostgreSQL server with the given parameters. */
    public static Result testPostgres(String host, int port, String database, String user, String password,
                                      Map<String, String> parameters) {
        return testRemote("org.postgresql.Driver", "jdbc:postgresql://%s:%d/%s", DbTargetRules.POSTGRES_PARAMETERS,
                true, host, port, database, user, password, parameters);
    }

    /**
     * Attempts a real connection to a remote H2 server (TCP mode, DatabaseType#H2_REMOTE) with the
     * given parameters.
     */
    public static Result testH2Remote(String host, int port, String database, String user, String password,
                                      Map<String, String> parameters) {
        return testRemote("org.h2.Driver", "jdbc:h2:tcp://%s:%d/%s", DbTargetRules.H2_REMOTE_PARAMETERS,
                false, host, port, database, user, password, parameters);
    }

    private static Result testRemote(String driverClassName, String urlFormat, Set<String> allowedParameters,
                                     boolean postgres, String host, int port, String database, String user,
                                     String password, Map<String, String> parameters) {
        if (host == null || host.isBlank()) {
            return new Result(DbTargetCheck.HOST, "Host is required.");
        }
        if (!DbTargetRules.isValidHost(host)) {
            return new Result(DbTargetCheck.HOST, "Invalid host: a host name or an IP address, without port or path.");
        }
        if (!DbTargetRules.isValidPort(port)) {
            return new Result(DbTargetCheck.PORT, "Port must be between 1 and 65535.");
        }
        if (database == null || !DATABASE_NAME.matcher(database).matches()) {
            return new Result(DbTargetCheck.NAME, "Database name is required: letters, digits, _ and -.");
        }
        if (parameters != null && !allowedParameters.containsAll(parameters.keySet())) {
            return new Result(DbTargetCheck.PARAMETERS, "Connection parameters not allowed: " + parameters.keySet().stream()
                    .filter(key -> !allowedParameters.contains(key)).toList() + ".");
        }

        try {
            Class.forName(driverClassName);
        } catch (ClassNotFoundException e) {
            return new Result(DbTargetCheck.DRIVER, "Driver (" + driverClassName + ") not found on the classpath.");
        }

        Properties properties = new Properties();
        if (parameters != null) {
            properties.putAll(parameters);
        }
        // Credentials last, so a parameter can never stand in for the ones being tested.
        if (user != null) {
            properties.setProperty("user", user);
        }
        if (password != null) {
            properties.setProperty("password", password);
        }

        String url = String.format(urlFormat, host, port, database);
        if (postgres) {
            // This connection's own: DriverManager's is the whole JVM's, the application's included. H2 gives
            // up by itself after two seconds.
            properties.putIfAbsent("loginTimeout", String.valueOf(LOGIN_TIMEOUT_SECONDS));
            properties.putIfAbsent("connectTimeout", String.valueOf(LOGIN_TIMEOUT_SECONDS));
        }
        try (Connection connection = DriverManager.getConnection(url, properties)) {
            boolean valid = connection.isValid(LOGIN_TIMEOUT_SECONDS);
            return valid
                    ? new Result(DbTargetCheck.ACCEPTED, "Connected successfully to " + host + ":" + port + "/" + database + ".")
                    : new Result(DbTargetCheck.FAILED, "Connection opened but failed validation (isValid() returned false).");
        } catch (SQLException e) {
            if (postgres && PostgresDatabases.isMissing(e)) {
                return missingDatabase(host, port, database, properties);
            }
            LogAPI.warnFor("T10", "DbConnectivityTester", "[T10] Connection test to " + host + ":" + port + "/" + database
                    + " failed — SQLState " + e.getSQLState() + ": " + e.getMessage());
            return new Result(checkOf(e.getSQLState()), failureKind(e.getSQLState()));
        }
    }

    /**
     * The server answers but has no database of that name: T10 creates it at the next start, if the
     * account may — which is asked here, nothing being created by a test.
     */
    private static Result missingDatabase(String host, int port, String database, Properties properties) {
        String why = PostgresDatabases.whyNotCreatable(host, port, properties);
        if (why == null) {
            return new Result(DbTargetCheck.ACCEPTED, "Connected to " + host + ":" + port + ". Database '" + database
                    + "' does not exist yet: T10 will create it at the next start, this account being allowed to.");
        }
        return new Result(DbTargetCheck.NOT_FOUND, "Database '" + database + "' not found, and " + why
                + " Create it, or give the account the CREATEDB right.");
    }

    /** What kind of failure a SQLState reports. */
    public static DbTargetCheck checkOf(String sqlState) {
        if (sqlState == null || sqlState.length() < 2) {
            return DbTargetCheck.FAILED;
        }
        if (DbManager.isH2DatabaseRefused(sqlState)) {
            return DbTargetCheck.NOT_FOUND;
        }
        return switch (sqlState.substring(0, 2)) {
            case "28" -> DbTargetCheck.CREDENTIALS;
            case "08" -> DbTargetCheck.UNREACHABLE;
            case "3D" -> DbTargetCheck.NOT_FOUND;
            default -> DbTargetCheck.FAILED;
        };
    }

    /** What kind of failure a SQLState reports, in words that repeat nothing the server sent. */
    public static String failureKind(String sqlState) {
        if (sqlState == null || sqlState.length() < 2) {
            return "Connection failed.";
        }
        if (DbManager.isH2DatabaseRefused(sqlState)) {
            return "Connection failed: database not found, and this H2 server does not create databases "
                    + "(create it, or start the server with -ifNotExists).";
        }
        return switch (sqlState.substring(0, 2)) {
            case "28" -> "Connection failed: authentication refused.";
            case "08" -> "Connection failed: server unreachable, or it refused the connection.";
            case "3D" -> "Connection failed: database not found.";
            default -> "Connection failed (SQLState " + sqlState + ").";
        };
    }

}
