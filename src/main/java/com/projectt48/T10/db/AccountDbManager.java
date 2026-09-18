package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.logFacility.LogAPI;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.h2.tools.Server;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.projectt48.T10.enums.CommonDir.*;
import static com.projectt48.T10.functions.i18n.getPath;
import static com.projectt48.T10.functions.utilSave.generatePasswordBase;

/**
 * T10's database: a pool T10 builds from a description ({@link AccountDbConfig} — encrypted local
 * H2, H2 server, PostgreSQL), or a {@link DataSource} the application supplies
 * ({@link PrefInitialiseCommon#of(DataSource)}).
 * <p>
 * <b>Which of the two is decided at first use, not at construction</b> — see
 * {@link #decidedAtFirstUse}. Under Quarkus, T10 initialises on a PLATFORM_BEFORE StartupEvent,
 * before the application's own startup observer calls {@code commonPref(...)}. A manager that
 * fixed its target when it was built ran on the H2 default whatever the application asked for,
 * and said nothing. Nothing reads the database before the application registers its first realm —
 * T10's own realm owns no accounts — so deciding at first use sees the application's choice.
 */
public class AccountDbManager {

    private static final String H2_USER = "sa";
    private static final String CLOSED_MESSAGE = "[T10] AccountDbManager fermé (close() déjà appelé) : plus aucune connexion ne peut être obtenue.";
    private static final String MIGRATIONS = "classpath:db/migration/T10";
    private static final String DEFAULT_HISTORY_TABLE = "flyway_schema_history";
    /**
     * Flyway history table on a database the application supplies — see {@link #historyFor}.
     */
    static final String SUPPLIED_HISTORY_TABLE = "t10_schema_history";
    /**
     * PostgreSQL sslmode values that check the server's certificate — the others encrypt at best,
     * and an encrypted connection to an unverified server is still open to interception.
     */
    private static final Set<String> VERIFIED_SSL_MODES = Set.of("verify-ca", "verify-full");

    private static Server h2ConsoleServer;

    private final Supplier<PrefInitialiseCommon> target;
    private final String dbDir;
    private final String dbName;
    private final String h2Url;
    private final Object dataSourceLock = new Object();

    // Decided together, once, under dataSourceLock (see resolve()). dataSource is written last: it is
    // what marks the decision as made, so nothing reads the other fields half-set.
    private volatile DataSource dataSource;
    private volatile boolean ownsDataSource;
    private volatile AccountDbConfig describedConfig;
    private volatile boolean postgreSql;
    private volatile String engineDescription;
    private volatile boolean closed;

    /**
     * A database described up front — tests, the H2 console, callers who already know the target.
     */
    public AccountDbManager(AccountDbConfig config) {
        this(fixed(new PrefInitialiseCommon(config != null ? config : AccountDbConfig.h2Local())));
    }

    /**
     * A database the application supplies, known up front.
     */
    public AccountDbManager(DataSource dataSource) {
        this(fixed(PrefInitialiseCommon.of(dataSource)));
    }

    private AccountDbManager(Supplier<PrefInitialiseCommon> target) {
        this.target = target;
        this.dbDir =  getPath(dbConf, null);
        this.dbName = dataBaseConfName.getValue();
        this.h2Url = "jdbc:h2:" + dbDir + File.separator + dbName + ";CIPHER=AES256;DB_CLOSE_DELAY=-1;AUTO_SERVER=TRUE;";
        // printConnectionInfo() is no longer auto-called here: it leaked the full DB password
        // to console on every startup. Still available for manual diagnostics.
    }

    /**
     * The startup path: {@code target} is asked for the first time the database is used, not now
     * — see the class javadoc for why that matters under Quarkus.
     */
    public static AccountDbManager decidedAtFirstUse(Supplier<PrefInitialiseCommon> target) {
        return new AccountDbManager(target);
    }

    private static Supplier<PrefInitialiseCommon> fixed(PrefInitialiseCommon common) {
        return () -> common;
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

    /**
     * Whether the database has been opened — after which its target no longer changes.
     */
    public boolean isResolved() {
        return dataSource != null;
    }

    /**
     * Whether the application supplied the database (PrefInitialiseCommon#of). Opens it if needed.
     */
    public boolean isSuppliedByApplication() {
        resolve();
        return !ownsDataSource;
    }

    /**
     * The configuration T10 built its pool from — empty when the application supplied the
     * DataSource, since T10 then described nothing. Opens the database if needed.
     */
    public Optional<AccountDbConfig> describedConfig() {
        resolve();
        return Optional.ofNullable(describedConfig);
    }

    /**
     * Whether the database is PostgreSQL rather than H2 — the one dialect question T10's SQL asks.
     * Opens the database if needed.
     */
    public boolean isPostgreSql() {
        resolve();
        return postgreSql;
    }

    /**
     * The engine as its driver names it for a supplied database ("PostgreSQL 16.2"), the configured
     * type otherwise. Opens the database if needed.
     */
    public String engineDescription() {
        resolve();
        return engineDescription;
    }

    /**
     * Gets a connection — from T10's own pool, or from the application's.
     */
    public Connection getConnection() throws SQLException {
        return resolve().getConnection();
    }

    private DataSource resolve() {
        DataSource ds = dataSource;
        if (ds != null && !closed) {
            return ds;
        }
        synchronized (dataSourceLock) {
            if (closed) {
                throw new IllegalStateException(CLOSED_MESSAGE);
            }
            if (dataSource == null) {
                PrefInitialiseCommon common = target.get();
                if (common != null && common.dataSource() != null) {
                    useSupplied(common.dataSource());
                } else {
                    buildDescribed((common != null && common.dbConfig() != null) ? common.dbConfig() : AccountDbConfig.h2Local());
                }
            }
            return dataSource;
        }
    }

    private void useSupplied(DataSource supplied) {
        Engine engine = inspect(supplied);
        migrate(supplied, engine.postgreSql(), historyFor(supplied));
        this.postgreSql = engine.postgreSql();
        this.engineDescription = engine.description();
        this.describedConfig = null;
        this.ownsDataSource = false;
        this.dataSource = supplied;
        LogAPI.info("AccountDbManager", "[T10] Base fournie par l'application : " + engine.description() + ".");
    }

    private void buildDescribed(AccountDbConfig config) {
        warnIfUnverifiedTls(config);
        boolean isPostgres = config.type() == DatabaseType.POSTGRESQL_REMOTE;
        HikariDataSource built = buildDataSource(config);
        try {
            migrate(built, isPostgres, new History(DEFAULT_HISTORY_TABLE, "1"));
        } catch (RuntimeException e) {
            // A pool whose schema could not be brought up is never handed out — nor left open.
            built.close();
            throw e;
        }
        this.postgreSql = isPostgres;
        this.engineDescription = config.type().name();
        this.describedConfig = config;
        this.ownsDataSource = true;
        this.dataSource = built;
    }

    private HikariDataSource buildDataSource(AccountDbConfig config) {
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

        if (config.type() == DatabaseType.H2_LOCAL) {
            if (!config.parameters().isEmpty()) {
                LogAPI.warn("AccountDbManager", "[T10] Paramètres de connexion ignorés pour H2_LOCAL : "
                        + config.parameters().keySet() + ". Son URL porte le chiffrement du fichier, qu'un "
                        + "paramètre pourrait désactiver.");
            }
        } else {
            // Handed to the driver as connection properties — how sslmode=verify-full reaches PostgreSQL.
            config.parameters().forEach(hikariConfig::addDataSourceProperty);
        }

        // Pool size/timeouts configurable via AccountDbConfig#withPool(...).
        hikariConfig.setMinimumIdle(config.poolMinimumIdle());
        hikariConfig.setMaximumPoolSize(config.poolMaximumSize());
        hikariConfig.setConnectionTimeout(config.poolConnectionTimeoutMs());
        hikariConfig.setPoolName("T10-Pool-" + dbName);

        return new HikariDataSource(hikariConfig);
    }

    /**
     * PostgreSQL reached without checking the server's certificate: said at every start, not
     * refused. Refusing would stop, on upgrade, installations that run today against a server with
     * no TLS; a warning at each start is what keeps the exposure from being forgotten.
     */
    private static void warnIfUnverifiedTls(AccountDbConfig config) {
        if (config.type() != DatabaseType.POSTGRESQL_REMOTE) {
            return;
        }
        // Exact key: it is the one the driver reads, so a misspelt one is rightly warned about.
        String sslMode = config.parameters().get("sslmode");
        if (sslMode == null || !VERIFIED_SSL_MODES.contains(sslMode.trim().toLowerCase(Locale.ROOT))) {
            LogAPI.warn("AccountDbManager", "[T10] Connexion PostgreSQL sans vérification du certificat serveur (sslmode="
                    + (sslMode == null ? "absent" : sslMode) + ") : identifiants et données des comptes exposés à une "
                    + "interception. Ajoutez withParameter(\"sslmode\", \"verify-full\") à l'AccountDbConfig.");
        }
    }

    private record Engine(boolean postgreSql, String description) {
    }

    /**
     * What a supplied DataSource points at. H2 and PostgreSQL only: T10's migrations and queries are
     * written for those two, and another engine would fail somewhere in the middle of them — refused
     * here instead, before anything is written.
     */
    private static Engine inspect(DataSource supplied) {
        try (Connection connection = supplied.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            String product = metaData.getDatabaseProductName();
            String description = product + " " + metaData.getDatabaseProductVersion();
            if ("PostgreSQL".equalsIgnoreCase(product)) {
                return new Engine(true, description);
            }
            if ("H2".equalsIgnoreCase(product)) {
                return new Engine(false, description);
            }
            throw new IllegalStateException("[T10] Base fournie par l'application non prise en charge : " + description
                    + ". T10 fonctionne sur H2 ou PostgreSQL — son schéma et ses requêtes sont écrits pour ces deux moteurs.");
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Impossible d'ouvrir la base fournie par l'application : " + e.getMessage(), e);
        }
    }

    private record History(String table, String baselineVersion) {
    }

    /**
     * Where Flyway keeps T10's history on a supplied database.
     * <ul>
     *   <li><b>t10_schema_history</b> when it already exists, or when T10 has never been here. Not
     *       Flyway's default table: the application's database may already hold its own migrations
     *       there, and two version sequences in one table break each other. Baseline 0, so a
     *       database that already holds the application's tables still gets every T10
     *       migration.</li>
     *   <li><b>Flyway's default table</b> when T10's tables are already there — the database T10
     *       used to reach through a description, now handed over by the application. Its history
     *       lives in the default table, and moving it would replay every migration onto tables
     *       that exist. Baseline 1, exactly as for a described database.</li>
     * </ul>
     */
    private static History historyFor(DataSource supplied) {
        try (Connection connection = supplied.getConnection()) {
            if (tableExists(connection, SUPPLIED_HISTORY_TABLE)) {
                return new History(SUPPLIED_HISTORY_TABLE, "0");
            }
            if (tableExists(connection, "confUser")) {
                return new History(DEFAULT_HISTORY_TABLE, "1");
            }
            return new History(SUPPLIED_HISTORY_TABLE, "0");
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Lecture du schéma de la base fournie par l'application impossible : "
                    + e.getMessage(), e);
        }
    }

    /**
     * In the connection's current schema, whatever case the engine stored the name in — H2 folds
     * unquoted names to upper case, PostgreSQL to lower, and Flyway quotes its table as given.
     */
    private static boolean tableExists(Connection connection, String name) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        String escape = metaData.getSearchStringEscape();
        List<String> candidates = Stream.of(name, name.toUpperCase(Locale.ROOT), name.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
        for (String candidate : candidates) {
            // '_' is a wildcard in a metadata pattern: escaped, or "t10_schema_history" would also
            // match a table named t10xschema_history.
            String pattern = (escape == null || escape.isEmpty())
                    ? candidate
                    : candidate.replace("_", escape + "_").replace("%", escape + "%");
            try (ResultSet tables = metaData.getTables(connection.getCatalog(), connection.getSchema(), pattern, new String[]{"TABLE"})) {
                if (tables.next()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Applies Flyway migrations (src/main/resources/db/migration — a single dialect-agnostic
     * tree, not a per-vendor split) before any connection is handed out. The one genuine
     * H2/PostgreSQL syntax difference across every migration (auto-increment primary keys:
     * {@code INT AUTO_INCREMENT} vs {@code BIGSERIAL}) is resolved via the
     * {@code ${idColumnDefinition}} placeholder rather than duplicating each file per vendor — see
     * the migration files themselves. baselineOnMigrate: a database with no history is marked at
     * the baseline instead of refused — "1" for a database that already has the V1 tables from a
     * pre-Flyway T10 version, "0" for a supplied database that may hold the application's tables but
     * none of T10's (see historyFor).
     */
    private static void migrate(DataSource ds, boolean postgreSql, History history) {
        Flyway.configure()
                .dataSource(ds)
                .locations(MIGRATIONS)
                .table(history.table())
                .placeholders(Map.of("idColumnDefinition", postgreSql ? "BIGSERIAL PRIMARY KEY" : "INT AUTO_INCREMENT PRIMARY KEY"))
                .baselineOnMigrate(true)
                .baselineVersion(history.baselineVersion())
                .load()
                .migrate();
    }

    /**
     * Closes this instance's connection pool. Call on app shutdown. Terminal: getConnection()
     * afterward throws IllegalStateException instead of silently building a new pool.
     * <p>
     * A DataSource the application supplied is left open: it is the application's pool, and
     * closing it would pull it out from under everything else using it.
     */
    public void close() {
        synchronized (dataSourceLock) {
            closed = true;
            if (ownsDataSource && dataSource instanceof HikariDataSource pool) {
                pool.close();
            }
            dataSource = null;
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
