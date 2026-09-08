package com.projectt48.T10.functions;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Standalone connectivity checks for every DatabaseType T10 supports — host/port/database/user/
 * password for the two remote types (PostgreSQL, H2 TCP server), a filesystem check for H2_LOCAL
 * — independent of AccountDbManager's HikariCP pool (a lightweight, one-shot DriverManager
 * connection with a short login timeout, not meant to be reused for real traffic). Meant for an
 * admin-facing "Test Connection" form, verifying parameters are correct BEFORE the host commits
 * to running on them (see AccountDbConfig#postgres/h2Remote/withH2Path).
 * <p>
 * Never touches the live AppContext#getDbManager() — that pool is built once at app startup and
 * is immutable afterward (see AppContext field javadoc); a successful test here does not
 * reconfigure the running application.
 */
public final class DbConnectivityTester {

    private static final int LOGIN_TIMEOUT_SECONDS = 5;

    private DbConnectivityTester() {
        // utility class
    }

    public record Result(boolean success, String message) {
    }

    /**
     * Attempts a real connection to a PostgreSQL server with the given parameters. Never throws
     * — connection/authentication/timeout failures are reported in the returned Result instead.
     */
    public static Result testPostgres(String host, int port, String database, String user, String password) {
        return testRemote("org.postgresql.Driver", "jdbc:postgresql://%s:%d/%s", host, port, database, user, password);
    }

    /**
     * Attempts a real connection to a remote H2 server (TCP mode, see
     * AccountDbConfig#h2Remote) with the given parameters. Never throws — connection/
     * authentication/timeout failures are reported in the returned Result instead.
     */
    public static Result testH2Remote(String host, int port, String database, String user, String password) {
        return testRemote("org.h2.Driver", "jdbc:h2:tcp://%s:%d/%s", host, port, database, user, password);
    }

    private static Result testRemote(String driverClassName, String urlFormat, String host, int port,
                                       String database, String user, String password) {
        if (host == null || host.isBlank()) {
            return new Result(false, "Host is required.");
        }
        if (port <= 0 || port > 65535) {
            return new Result(false, "Port must be between 1 and 65535.");
        }
        if (database == null || database.isBlank()) {
            return new Result(false, "Database name is required.");
        }

        try {
            Class.forName(driverClassName);
        } catch (ClassNotFoundException e) {
            return new Result(false, "Driver (" + driverClassName + ") not found on the classpath.");
        }

        String url = String.format(urlFormat, host, port, database);
        DriverManager.setLoginTimeout(LOGIN_TIMEOUT_SECONDS);
        try (Connection connection = DriverManager.getConnection(url, user, password)) {
            boolean valid = connection.isValid(LOGIN_TIMEOUT_SECONDS);
            return valid
                    ? new Result(true, "Connected successfully to " + host + ":" + port + "/" + database + ".")
                    : new Result(false, "Connection opened but failed validation (isValid() returned false).");
        } catch (SQLException e) {
            return new Result(false, "Connection failed: " + e.getMessage());
        }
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
