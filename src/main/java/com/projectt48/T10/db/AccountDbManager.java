package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.logFacility.LogAPI;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.h2.tools.Server;

import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

import static com.projectt48.T10.enums.CommonDir.*;
import static com.projectt48.T10.functions.i18n.getPath;
import static com.projectt48.T10.functions.utilSave.generatePasswordBase;

public class AccountDbManager {

    private static final String H2_USER = "sa";
    private static Server h2ConsoleServer;
    private final AccountDbConfig config;
    private final String dbDir;
    private final String dbName;
    private final String h2Url;
    private final Object dataSourceLock = new Object();
    // Lazily built on first getConnection(), once per instance: avoids replaying the AES
    // handshake (H2) or TCP/TLS handshake (Postgres) on every query. HikariCP pools reuse
    // open connections and resolve credentials only once, at pool construction.
    private volatile HikariDataSource dataSource;
    private volatile boolean closed;

    public AccountDbManager(AccountDbConfig config) {
        this.config = (config != null) ? config : AccountDbConfig.h2Local();
        this.dbDir =  getPath(dbConf, null);
        this.dbName = dataBaseConfName.getValue();
        this.h2Url = "jdbc:h2:" + dbDir + File.separator + dbName + ";CIPHER=AES256;DB_CLOSE_DELAY=-1;AUTO_SERVER=TRUE;";
        // printConnectionInfo() is no longer auto-called here: it leaked the full DB password
        // to console on every startup. Still available for manual diagnostics.
    }

    /**
     * H2 Console (known CVE surface, e.g. CVE-2021-42392) and printConnectionInfo() leak
     * sensitive info if enabled by accident. Require explicit opt-in via
     * -DT10_ALLOW_H2_CONSOLE=true (local dev only).
     */
    private static boolean isH2ConsoleAllowed() {
        return !Boolean.getBoolean("T10_ALLOW_H2_CONSOLE");
    }

    /**
     * Starts the H2 console (call at app startup, dev mode only).
     */
    public static synchronized void startH2Console() {
        if (isH2ConsoleAllowed()) {
            LogAPI.warn("AccountDbManager", "[H2 Console] Désactivée : définir -DT10_ALLOW_H2_CONSOLE=true pour l'activer explicitement (développement local uniquement, jamais en production).");
            return;
        }
        if (h2ConsoleServer != null && h2ConsoleServer.isRunning(true)) {
            LogAPI.info("AccountDbManager", "[H2 Console] Déjà en cours d'exécution.");
            return;
        }
        try {
            // "-webAllowOthers" is optional; remove it to restrict to localhost only.
            h2ConsoleServer = Server.createWebServer("-webPort", "8082", "-webAllowOthers").start();
            LogAPI.info("AccountDbManager", "[H2 Console] Démarrée avec succès ! URL d'accès : " + h2ConsoleServer.getURL());
            new AccountDbManager(AccountDbConfig.h2Local()).startH2Console();
        } catch (SQLException e) {
            LogAPI.error("AccountDbManager", "[H2 Console] Impossible de démarrer le serveur de console", e);
        }
    }

    /**
     * Stops the H2 console (call on app shutdown).
     */
    public static synchronized void stopH2Console() {
        if (h2ConsoleServer != null && h2ConsoleServer.isRunning(true)) {
            h2ConsoleServer.stop();
            System.out.println("[H2 Console] Arrêtée.");
        }
    }

    public AccountDbConfig getConfig() {
        return config;
    }

    /**
     * Gets a connection from this instance's pool (H2 AES256 or PostgreSQL), built lazily
     * on first call.
     */
    public Connection getConnection() throws SQLException {
        return getDataSource().getConnection();
    }

    private HikariDataSource getDataSource() {
        if (closed) {
            throw new IllegalStateException("[T10] AccountDbManager fermé (close() déjà appelé) : plus aucune connexion ne peut être obtenue.");
        }
        HikariDataSource ds = dataSource;
        if (ds == null) {
            synchronized (dataSourceLock) {
                if (closed) {
                    throw new IllegalStateException("[T10] AccountDbManager fermé (close() déjà appelé) : plus aucune connexion ne peut être obtenue.");
                }
                ds = dataSource;
                if (ds == null) {
                    ds = buildDataSource();
                    dataSource = ds;
                }
            }
        }
        return ds;
    }

    private HikariDataSource buildDataSource() {
        HikariConfig hikariConfig = new HikariConfig();

        if (config.type() == DatabaseType.POSTGRESQL_REMOTE) {
            try {
                Class.forName("org.postgresql.Driver");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Le driver PostgreSQL (org.postgresql.Driver) est introuvable dans le classpath.", e);
            }
            hikariConfig.setJdbcUrl(String.format("jdbc:postgresql://%s:%d/%s", config.host(), config.port(), dbName));
            hikariConfig.setUsername(config.user());
            hikariConfig.setPassword(config.password());
        } else if (config.type() == DatabaseType.H2_REMOTE) {
            // H2 server mode (TCP) — same SQL dialect/migrations as H2_LOCAL, but no local file,
            // no AES file encryption/generated credentials: a real username/password pair
            // against a remote H2 server, same shape as PostgreSQL above.
            try {
                Class.forName("org.h2.Driver");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Le driver H2 (org.h2.Driver) est introuvable dans le classpath.", e);
            }
            hikariConfig.setJdbcUrl(String.format("jdbc:h2:tcp://%s:%d/%s", config.host(), config.port(), dbName));
            hikariConfig.setUsername(config.user());
            hikariConfig.setPassword(config.password());
        } else {
            File directory = new File(dbDir);
            if (!directory.exists()) {
                directory.mkdirs();
            }

            // Encrypted credentials generated/fetched once, at pool construction (not per connection).
            DbCredentials credentials = generatePasswordBase(configurationT10, dbName,config);

            try {
                Class.forName("org.h2.Driver");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Le driver H2 (org.h2.Driver) est introuvable dans le classpath.", e);
            }

            hikariConfig.setJdbcUrl(h2Url);
            hikariConfig.setUsername(H2_USER);
            hikariConfig.setPassword(credentials.filePasswordHex() + " " + credentials.userPassword());
        }

        // Pool size/timeouts configurable via AccountDbConfig#withPool(...).
        hikariConfig.setMinimumIdle(config.poolMinimumIdle());
        hikariConfig.setMaximumPoolSize(config.poolMaximumSize());
        hikariConfig.setConnectionTimeout(config.poolConnectionTimeoutMs());
        hikariConfig.setPoolName("T10-Pool-" + dbName);

        HikariDataSource ds = new HikariDataSource(hikariConfig);
        runMigrations(ds);
        return ds;
    }

    /**
     * Applies Flyway migrations (src/main/resources/db/migration — a single dialect-agnostic
     * tree, not a per-vendor split) before any connection from this pool is handed out. The one
     * genuine H2/PostgreSQL syntax difference across every migration (auto-increment primary
     * keys: {@code INT AUTO_INCREMENT} vs {@code BIGSERIAL}) is resolved via the
     * {@code ${idColumnDefinition}} placeholder rather than duplicating each file per vendor —
     * see the migration files themselves. baselineOnMigrate + baselineVersion("1"): a database
     * that already has the V1 tables (created by a pre-Flyway T10 version) is marked as already
     * being at version 1 instead of re-running V1's CREATE TABLE statements; a truly empty
     * database just runs every migration from V1 as normal.
     */
    private void runMigrations(HikariDataSource ds) {
        boolean isPostgres = config.type() == DatabaseType.POSTGRESQL_REMOTE;
        Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration/T10")
                .placeholders(Map.of("idColumnDefinition", isPostgres ? "BIGSERIAL PRIMARY KEY" : "INT AUTO_INCREMENT PRIMARY KEY"))
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load()
                .migrate();
    }

    /**
     * Closes this instance's connection pool. Call on app shutdown. Terminal: getConnection()
     * afterward throws IllegalStateException instead of silently building a new pool.
     */
    public void close() {
        synchronized (dataSourceLock) {
            closed = true;
            if (dataSource != null) {
                dataSource.close();
                dataSource = null;
            }
        }
    }

    public void printConnectionInfo() {
        if (isH2ConsoleAllowed()) {
            System.err.println("[H2 Info] Désactivé : définir -DT10_ALLOW_H2_CONSOLE=true pour autoriser l'affichage des informations de connexion (expose le mot de passe de la base en clair).");
            return;
        }
        try {
            // Same credential retrieval as getConnection().
            DbCredentials credentials = generatePasswordBase(configurationT10, dbName,null);
            String fullPassword = credentials.filePasswordHex() + " " + credentials.userPassword();

            System.out.println("\n========================================================");
            System.out.println("   INFORMATIONS DE CONNEXION À LA CONSOLE H2");
            System.out.println("========================================================");
            System.out.println("🌐 URL Web      : http://localhost:8082");
            System.out.println("⚙️  Driver Class : org.h2.Driver");
            System.out.println("🔗 JDBC URL     : " + this.h2Url);
            System.out.println("👤 User Name    : ");
            System.out.println("🔑 Password     : " + fullPassword);
            System.out.println("========================================================\n");

        } catch (Exception e) {
            LogAPI.error("AccountDbManager", "[H2 Info] Impossible de générer les informations de connexion", e);
        }
    }
}