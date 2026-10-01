package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.T10.records.SharedConfig;
import com.projectt48.logFacility.LogAPI;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.projectt48.T10.enums.CommonDir.*;
import static com.projectt48.T10.functions.I18n.getPath;
import static com.projectt48.T10.functions.LocalFiles.generatePasswordBase;

/**
 * One database of T10 ({@link DbStore} — which one, and the migrations that build it): a pool T10
 * builds from a description ({@link DbConfig} — encrypted local H2, H2 server, PostgreSQL), or a
 * {@link DataSource} the application supplies ({@link SharedConfig#of(DataSource)}).
 */
public class DbManager {

    private static final String H2_USER = "sa";
    private static final String CLOSED_MESSAGE = "[T10] DbManager fermé (close() déjà appelé) : plus aucune connexion ne peut être obtenue.";
    /** The PostgreSQL database every store of one server lives in, each with its own history. */
    public static final String POSTGRESQL_DATABASE = "t10";
    /**
     * PostgreSQL sslmode values that check the server's certificate — the others encrypt at best,
     * and an encrypted connection to an unverified server is still open to interception.
     */
    private static final Set<String> VERIFIED_SSL_MODES = Set.of("verify-ca", "verify-full");

    private final DbStore store;
    private final Supplier<SharedConfig> target;
    private final String dbDir;
    private final String dbName;
    private final String h2Url;
    private final Object dataSourceLock = new Object();

    // Decided together, once, under dataSourceLock (see resolve()).
    private volatile DataSource dataSource;
    private volatile boolean ownsDataSource;
    private volatile DbConfig describedConfig;
    private volatile boolean postgreSql;
    private volatile String engineDescription;
    private volatile boolean closed;

    /**
     * A database described up front — tests, the H2 console, callers who already know the target.
     */
    public DbManager(DbStore store, DbConfig config) {
        this(store, fixed(new SharedConfig(config != null ? config : DbConfig.h2Local())));
    }

    /** A database the application supplies, known up front. */
    public DbManager(DbStore store, DataSource dataSource) {
        this(store, fixed(SharedConfig.of(dataSource)));
    }

    private DbManager(DbStore store, Supplier<SharedConfig> target) {
        this.store = Objects.requireNonNull(store, "store");
        this.target = target;
        this.dbDir =  getPath(dbConf, null);
        this.dbName = store.name();
        this.h2Url = "jdbc:h2:" + dbDir + File.separator + dbName + ";CIPHER=AES256;DB_CLOSE_DELAY=-1;AUTO_SERVER=TRUE;";
    }

    /**
     * The startup path: {@code target} is asked for the first time the database is used, not now —
     * see the class javadoc for why that matters under Quarkus.
     */
    public static DbManager decidedAtFirstUse(DbStore store, Supplier<SharedConfig> target) {
        return new DbManager(store, target);
    }

    /** Which database this is. */
    public DbStore store() {
        return store;
    }

    private static Supplier<SharedConfig> fixed(SharedConfig common) {
        return () -> common;
    }

    /** Whether the database has been opened — after which its target no longer changes. */
    public boolean isResolved() {
        return dataSource != null;
    }

    /** Whether the application supplied the database (SharedConfig#of). */
    public boolean isSuppliedByApplication() {
        resolve();
        return !ownsDataSource;
    }

    /**
     * The configuration T10 built its pool from — empty when the application supplied the
     * DataSource, since T10 then described nothing.
     */
    public Optional<DbConfig> describedConfig() {
        resolve();
        return Optional.ofNullable(describedConfig);
    }

    /**
     * Whether the database is PostgreSQL rather than H2 — the one dialect question T10's SQL asks.
     */
    public boolean isPostgreSql() {
        resolve();
        return postgreSql;
    }

    /**
     * The engine as its driver names it for a supplied database ("PostgreSQL 16.2"), the configured
     * type otherwise.
     */
    public String engineDescription() {
        resolve();
        return engineDescription;
    }

    /** Gets a connection — from T10's own pool, or from the application's. */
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
                SharedConfig common = target.get();
                if (common != null && common.dataSource() != null) {
                    useSupplied(common.dataSource());
                } else {
                    buildDescribed((common != null && common.dbConfig() != null) ? common.dbConfig() : DbConfig.h2Local());
                }
            }
            return dataSource;
        }
    }

    private void useSupplied(DataSource supplied) {
        Engine engine = inspect(supplied);
        migrate(supplied, engine.postgreSql());
        this.postgreSql = engine.postgreSql();
        this.engineDescription = engine.description();
        this.describedConfig = null;
        this.ownsDataSource = false;
        this.dataSource = supplied;
        LogAPI.info("DbManager", "[T10] Base fournie par l'application : " + engine.description() + ".");
    }

    private void buildDescribed(DbConfig config) {
        warnIfUnverifiedTls(config);
        boolean isPostgres = config.type() == DatabaseType.POSTGRESQL_REMOTE;
        HikariDataSource built = buildDataSource(config);
        try {
            migrate(built, isPostgres);
        } catch (RuntimeException e) {
            // A pool whose schema could not be brought up is never handed out
            built.close();
            throw e;
        }
        this.postgreSql = isPostgres;
        this.engineDescription = config.type().name();
        this.describedConfig = config;
        this.ownsDataSource = true;
        this.dataSource = built;
    }

    private HikariDataSource buildDataSource(DbConfig config) {
        HikariConfig hikariConfig = new HikariConfig();

        if (config.type() == DatabaseType.POSTGRESQL_REMOTE) {
            try {
                Class.forName("org.postgresql.Driver");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Le driver PostgreSQL (org.postgresql.Driver) est introuvable dans le classpath.", e);
            }
            hikariConfig.setJdbcUrl(String.format("jdbc:postgresql://%s:%d/%s", config.host(), config.port(), POSTGRESQL_DATABASE));
            hikariConfig.setUsername(config.user());
            hikariConfig.setPassword(config.password());
        } else if (config.type() == DatabaseType.H2_REMOTE) {
            // H2 server mode (TCP)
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

            // Encrypted credentials generated/fetched once, at pool construction (not per
            // connection).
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
                LogAPI.warn("DbManager", "[T10] Paramètres de connexion ignorés pour H2_LOCAL : "
                        + config.parameters().keySet() + ". Son URL porte le chiffrement du fichier, qu'un "
                        + "paramètre pourrait désactiver.");
            }
        } else {
            // Handed to the driver as connection properties
            config.parameters().forEach(hikariConfig::addDataSourceProperty);
        }

        // Pool size/timeouts configurable via DbConfig#withPool(...).
        hikariConfig.setMinimumIdle(config.poolMinimumIdle());
        hikariConfig.setMaximumPoolSize(config.poolMaximumSize());
        hikariConfig.setConnectionTimeout(config.poolConnectionTimeoutMs());
        hikariConfig.setPoolName("T10-Pool-" + dbName);

        return new HikariDataSource(hikariConfig);
    }

    /**
     * PostgreSQL reached without checking the server's certificate: said at every start, not
     * refused.
     */
    private static void warnIfUnverifiedTls(DbConfig config) {
        if (config.type() != DatabaseType.POSTGRESQL_REMOTE) {
            return;
        }
        // Exact key: it is the one the driver reads, so a misspelt one is rightly warned about.
        String sslMode = config.parameters().get("sslmode");
        if (sslMode == null || !VERIFIED_SSL_MODES.contains(sslMode.trim().toLowerCase(Locale.ROOT))) {
            LogAPI.warn("DbManager", "[T10] Connexion PostgreSQL sans vérification du certificat serveur (sslmode="
                    + (sslMode == null ? "absent" : sslMode) + ") : identifiants et données des comptes exposés à une "
                    + "interception. Ajoutez withParameter(\"sslmode\", \"verify-full\") à l'DbConfig.");
        }
    }

    private record Engine(boolean postgreSql, String description) {
    }

    /** What a supplied DataSource points at. */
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

    /**
     * Refuses data this database would be opened over: its marker table there without its own
     * history — the single database T10 ran on before its three, or another installation's.
     */
    private void refuseForeignData(DataSource ds) {
        try (Connection connection = ds.getConnection()) {
            if (tableExists(connection, store.markerTable()) && !tableExists(connection, store.historyTable())) {
                throw new IllegalStateException("[T10] Base « " + store.name() + " » : la table " + store.markerTable()
                        + " est déjà là, sans l'historique " + store.historyTable() + ". Ce sont les données d'une "
                        + "ancienne base unique de T10 (avant ses trois bases) ou d'une autre installation : T10 ne "
                        + "s'ouvre pas par-dessus. Supprimez-les, ou donnez à cette base une cible vide.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Lecture du schéma de la base « " + store.name() + " » impossible : "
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
     * Applies this database's Flyway migrations (one dialect-agnostic tree per store) before any
     * connection is handed out. Its history is its own table, so several stores can share one
     * target until each has its own; the baseline at 0 lets a store's V1 run on a schema another
     * store already uses.
     */
    private void migrate(DataSource ds, boolean postgreSql) {
        refuseForeignData(ds);
        Flyway.configure()
                .dataSource(ds)
                .locations(store.migrations())
                .table(store.historyTable())
                .placeholders(Map.of("idColumnDefinition", postgreSql ? "BIGSERIAL PRIMARY KEY" : "INT AUTO_INCREMENT PRIMARY KEY"))
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load()
                .migrate();
    }

    /** Closes this instance's connection pool. */
    public void close() {
        synchronized (dataSourceLock) {
            closed = true;
            if (ownsDataSource && dataSource instanceof HikariDataSource pool) {
                pool.close();
            }
            dataSource = null;
        }
    }

}
