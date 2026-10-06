package com.projectt48.T10.functions;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.PostgresDatabases;
import com.projectt48.logFacility.LogAPI;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

    public record Result(boolean success, String message) {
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
            return new Result(false, "Host is required.");
        }
        if (!DbTargetRules.isValidHost(host)) {
            return new Result(false, "Invalid host: a host name or an IP address, without port or path.");
        }
        if (!DbTargetRules.isValidPort(port)) {
            return new Result(false, "Port must be between 1 and 65535.");
        }
        if (database == null || !DATABASE_NAME.matcher(database).matches()) {
            return new Result(false, "Database name is required: letters, digits, _ and -.");
        }
        if (parameters != null && !allowedParameters.containsAll(parameters.keySet())) {
            return new Result(false, "Connection parameters not allowed: " + parameters.keySet().stream()
                    .filter(key -> !allowedParameters.contains(key)).toList() + ".");
        }

        try {
            Class.forName(driverClassName);
        } catch (ClassNotFoundException e) {
            return new Result(false, "Driver (" + driverClassName + ") not found on the classpath.");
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
        DriverManager.setLoginTimeout(LOGIN_TIMEOUT_SECONDS);
        try (Connection connection = DriverManager.getConnection(url, properties)) {
            boolean valid = connection.isValid(LOGIN_TIMEOUT_SECONDS);
            return valid
                    ? new Result(true, "Connected successfully to " + host + ":" + port + "/" + database + ".")
                    : new Result(false, "Connection opened but failed validation (isValid() returned false).");
        } catch (SQLException e) {
            if (postgres && PostgresDatabases.isMissing(e)) {
                return missingDatabase(host, port, database, properties);
            }
            LogAPI.warn("DbConnectivityTester", "[T10] Connection test to " + host + ":" + port + "/" + database
                    + " failed — SQLState " + e.getSQLState() + ": " + e.getMessage());
            return new Result(false, failureKind(e.getSQLState()));
        }
    }

    /**
     * The server answers but has no database of that name: T10 creates it at the next start, if the
     * account may — which is asked here, nothing being created by a test.
     */
    private static Result missingDatabase(String host, int port, String database, Properties properties) {
        String why = PostgresDatabases.whyNotCreatable(host, port, properties);
        if (why == null) {
            return new Result(true, "Connected to " + host + ":" + port + ". Database '" + database
                    + "' does not exist yet: T10 will create it at the next start, this account being allowed to.");
        }
        return new Result(false, "Database '" + database + "' not found, and " + why
                + " Create it, or give the account the CREATEDB right.");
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
