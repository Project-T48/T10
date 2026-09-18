package com.projectt48.T10.functions;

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
 * password for the two remote types (PostgreSQL, H2 TCP server), a filesystem check for H2_LOCAL
 * — independent of AccountDbManager's HikariCP pool (a lightweight, one-shot DriverManager
 * connection with a short login timeout, not meant to be reused for real traffic). Meant for an
 * admin-facing "Test Connection" form, verifying parameters are correct BEFORE the host commits
 * to running on them (see AccountDbConfig#update).
 * <p>
 * The connection parameters are part of what is tested: AccountDbManager hands the same ones to
 * the driver, and a test run without them validates a different connection — one that passes
 * without TLS, then fails at startup with sslmode=verify-full.
 * <p>
 * <b>The same rules as a saved target</b> (DbTargetRules): a test is a connection opened by the
 * server, so a host that is not a host, or a driver parameter outside the list, is refused before any
 * connection is attempted.
 * <p>
 * <b>A failure says what kind it is, not what the other end said.</b> The driver's message used to
 * reach the browser as it was — the banner and error of whatever answered at that address, which made
 * the form a way to probe the server's network. The full message is in the log.
 * <p>
 * Never touches the live AppContext#getDbManager() — that pool is built once at app startup and
 * is immutable afterward (see AppContext field javadoc); a successful test here does not
 * reconfigure the running application.
 */
public final class DbConnectivityTester {

    private static final int LOGIN_TIMEOUT_SECONDS = 5;
    private static final Pattern DATABASE_NAME = Pattern.compile("[A-Za-z0-9_]{1,63}");

    private DbConnectivityTester() {
        // utility class
    }

    public record Result(boolean success, String message) {
    }

    /**
     * Attempts a real connection to a PostgreSQL server with the given parameters. Never throws
     * — connection/authentication/timeout failures are reported in the returned Result instead.
     */
    public static Result testPostgres(String host, int port, String database, String user, String password,
                                      Map<String, String> parameters) {
        return testRemote("org.postgresql.Driver", "jdbc:postgresql://%s:%d/%s", DbTargetRules.POSTGRES_PARAMETERS,
                host, port, database, user, password, parameters);
    }

    /**
     * Attempts a real connection to a remote H2 server (TCP mode, see
     * AccountDbConfig#h2Remote) with the given parameters. Never throws — connection/
     * authentication/timeout failures are reported in the returned Result instead.
     */
    public static Result testH2Remote(String host, int port, String database, String user, String password,
                                      Map<String, String> parameters) {
        return testRemote("org.h2.Driver", "jdbc:h2:tcp://%s:%d/%s", DbTargetRules.H2_REMOTE_PARAMETERS,
                host, port, database, user, password, parameters);
    }

    private static Result testRemote(String driverClassName, String urlFormat, Set<String> allowedParameters,
                                     String host, int port, String database, String user, String password,
                                     Map<String, String> parameters) {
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
            return new Result(false, "Database name is required: letters, digits and underscores.");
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
            LogAPI.warn("DbConnectivityTester", "[T10] Test de connexion à " + host + ":" + port + "/" + database
                    + " en échec — SQLState " + e.getSQLState() + " : " + e.getMessage());
            return new Result(false, failureKind(e.getSQLState()));
        }
    }

    /** What kind of failure a SQLState reports, in words that repeat nothing the server sent. */
    static String failureKind(String sqlState) {
        if (sqlState == null || sqlState.length() < 2) {
            return "Connection failed.";
        }
        return switch (sqlState.substring(0, 2)) {
            case "28" -> "Connection failed: authentication refused.";
            case "08" -> "Connection failed: server unreachable, or it refused the connection.";
            case "3D" -> "Connection failed: database not found.";
            default -> "Connection failed (SQLState " + sqlState + ").";
        };
    }

    /**
     * Verifies a candidate H2 file directory: creatable (or already exists) and writable. No
     * network involved — H2 is local, there's nothing to "connect" to yet, only a filesystem
     * location to validate before AccountDbManager is pointed at it.
     */
    public static Result testH2Path(String path) {
        if (path == null || path.isBlank()) {
            return new Result(false, "Path is required.");
        }

        Path directory = Path.of(path);
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            return new Result(false, "Cannot create directory: " + e.getMessage());
        }

        File asFile = directory.toFile();
        if (!asFile.canWrite()) {
            return new Result(false, "Directory exists but is not writable: " + directory);
        }
        return new Result(true, "Directory is writable: " + directory.toAbsolutePath());
    }
}
