package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.DbTargetRules;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.T10.records.DbTarget;
import com.projectt48.logFacility.LogAPI;
import com.zaxxer.hikari.HikariConfig;
import jakarta.annotation.Nullable;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.projectt48.T10.enums.CommonDir.*;
import static com.projectt48.T10.functions.I18n.getPath;
import static com.projectt48.T10.functions.LocalFiles.generatePasswordBase;

/**
 * One database of T10 ({@link DbStore} — which one, and the migrations that build it): a pool T10
 * builds from a description ({@link DbConfig} — encrypted local H2, H2 server, PostgreSQL), or a
 * {@link DataSource} the application supplies ({@link DbTarget#of(DataSource)}).
 */
public class DbManager {

    private static final String CLOSED_MESSAGE = "[T10] DbManager fermé (close() déjà appelé) : plus aucune connexion ne peut être obtenue.";
    /** The PostgreSQL database T10 uses on a server when its target names none. */
    public static final String POSTGRESQL_DATABASE = "t10";
    /**
     * PostgreSQL sslmode values that check the server's certificate — the others encrypt at best,
     * and an encrypted connection to an unverified server is still open to interception.
     */
    private static final Set<String> VERIFIED_SSL_MODES = Set.of("verify-ca", "verify-full");
    /**
     * How long, after an opening failed as an outage, the next calls are told so without trying
     * again: a server that does not answer costs each try its whole connection timeout, and the
     * tries wait for one another.
     */
    static final long OUTAGE_REST_MILLIS = 3_000;

    private final DbStore store;
    private final Supplier<DbTarget> target;
    // Checked before the database is opened, when it belongs to a set kept apart (T10Databases)
    private final @Nullable DbSeparation separation;
    private final String dbDir;
    private final String dbName;
    private final String h2Url;
    private final Object dataSourceLock = new Object();

    // The target, decided the first time it is asked for and kept until the restart: an opening
    // that failed is retried on it, never on a target saved meanwhile (see decide()).
    private volatile DbTarget decided;

    // Set together, once the database is open, under dataSourceLock (see resolve()).
    private volatile DataSource dataSource;
    private volatile boolean ownsDataSource;
    private volatile boolean postgreSql;
    private volatile String engineDescription;
    private volatile boolean closed;

    // The last opening that failed as an outage, and when (System.nanoTime) — under dataSourceLock.
    private @Nullable com.projectt48.T10.interfaces.DatabaseAccessException lastOutage;
    private long lastOutageAt;
    private volatile long outageRestMillis = OUTAGE_REST_MILLIS;

    /**
     * A database described up front — tests, the H2 console, callers who already know the target.
     */
    public DbManager(DbStore store, DbConfig config) {
        this(store, fixed(new DbTarget(config != null ? config : DbConfig.h2Local())), null);
    }

    /** A database the application supplies, known up front. */
    public DbManager(DbStore store, DataSource dataSource) {
        this(store, fixed(DbTarget.of(dataSource)), null);
    }

    private DbManager(DbStore store, Supplier<DbTarget> target, @Nullable DbSeparation separation) {
        this.store = Objects.requireNonNull(store, "store");
        this.target = target;
        this.separation = separation;
        this.dbDir =  getPath(dbConf, null);
        this.dbName = store.name();
        this.h2Url = "jdbc:h2:" + dbDir + File.separator + dbName + ";CIPHER=AES256;DB_CLOSE_DELAY=-1;AUTO_SERVER=TRUE;";
    }

    /**
     * The startup path: {@code target} is asked for the first time the database is used, not now —
     * see the class javadoc for why that matters under Quarkus.
     */
    public static DbManager decidedAtFirstUse(DbStore store, Supplier<DbTarget> target) {
        return new DbManager(store, target, null);
    }

    /**
     * The same, checked against the other databases of {@code separation} before it is opened —
     * refused if it shares their place, their login or their password.
     */
    public static DbManager decidedAtFirstUse(DbStore store, Supplier<DbTarget> target, DbSeparation separation) {
        return new DbManager(store, target, Objects.requireNonNull(separation, "separation"));
    }

    /** The same, described up front and kept apart from the others of {@code separation}. */
    public static DbManager described(DbStore store, DbConfig config, DbSeparation separation) {
        return new DbManager(store, fixed(new DbTarget(config)), Objects.requireNonNull(separation, "separation"));
    }

    /** Which database this is. */
    public DbStore store() {
        return store;
    }

    private static Supplier<DbTarget> fixed(DbTarget common) {
        return () -> common;
    }

    /**
     * Whether this database's target has been decided — after which it no longer changes until
     * the restart, opened or not yet.
     */
    public boolean isResolved() {
        return decided != null;
    }

    /** Whether the application supplied the database (DbTarget#of) — answered without opening it. */
    public boolean isSuppliedByApplication() {
        return decide().dataSource() != null;
    }

    /**
     * The configuration T10 builds its pool from — empty when the application supplied the
     * DataSource, since T10 then described nothing. Answered without opening the database: the
     * screen that changes a target must work while that target does not.
     */
    public Optional<DbConfig> describedConfig() {
        DbTarget chosen = decide();
        return chosen.dataSource() != null ? Optional.empty() : Optional.of(chosen.dbConfig());
    }

    /**
     * Whether the database is PostgreSQL rather than H2 — the one dialect question T10's SQL asks.
     * A supplied database is opened to answer; a described one is not.
     */
    public boolean isPostgreSql() {
        DbTarget chosen = decide();
        if (chosen.dataSource() == null) {
            return chosen.dbConfig().type() == DatabaseType.POSTGRESQL_REMOTE;
        }
        resolve();
        return postgreSql;
    }

    /**
     * The engine as its driver names it for a supplied database ("PostgreSQL 16.2"), the configured
     * type otherwise.
     */
    public String engineDescription() {
        DbTarget chosen = decide();
        if (chosen.dataSource() == null) {
            return chosen.dbConfig().type().name();
        }
        resolve();
        return engineDescription;
    }

    /**
     * Gets a connection — from T10's own pool, or from the application's.
     *
     * @throws com.projectt48.T10.interfaces.DatabaseAccessException the database could not be
     * opened — unreachable, login refused: the next call tries again
     */
    public Connection getConnection() throws SQLException {
        return resolve().getConnection();
    }

    /** The target, asked for once (see the field), the local H2 file when none is given. */
    private DbTarget decide() {
        DbTarget chosen = decided;
        if (chosen != null) {
            return chosen;
        }
        synchronized (dataSourceLock) {
            if (decided == null) {
                DbTarget given = target.get();
                decided = (given != null && (given.dataSource() != null || given.dbConfig() != null))
                        ? given : new DbTarget(DbConfig.h2Local());
            }
            return decided;
        }
    }

    private DataSource resolve() {
        DataSource ds = dataSource;
        if (ds != null && !closed) {
            return ds;
        }
        DbTarget chosen = decide();
        synchronized (dataSourceLock) {
            if (closed) {
                throw new IllegalStateException(CLOSED_MESSAGE);
            }
            if (dataSource == null) {
                restAfterOutage();
                try {
                    if (chosen.dataSource() != null) {
                        useSupplied(chosen.dataSource());
                    } else {
                        buildDescribed(chosen.dbConfig());
                    }
                } catch (com.projectt48.T10.interfaces.DatabaseAccessException outage) {
                    lastOutage = outage;
                    lastOutageAt = System.nanoTime();
                    throw outage;
                }
                lastOutage = null;
            }
            return dataSource;
        }
    }

    /** Shortens (or ends, with 0) the rest after an outage — for a test that cannot wait for it. */
    void setOutageRestMillis(long millis) {
        this.outageRestMillis = millis;
    }

    /** Tells the last outage again, as long as it is recent — under dataSourceLock. */
    private void restAfterOutage() {
        com.projectt48.T10.interfaces.DatabaseAccessException last = lastOutage;
        if (last != null && System.nanoTime() - lastOutageAt < TimeUnit.MILLISECONDS.toNanos(outageRestMillis)) {
            throw new com.projectt48.T10.interfaces.DatabaseAccessException(last.getMessage(), last.getCause());
        }
    }

    private void useSupplied(DataSource supplied) {
        Engine engine = inspect(store, supplied);
        checkSeparation(identityOf(store, supplied));
        // The application's pool keeps the schema it chose: T10 migrates into it.
        migrate(supplied, engine.postgreSql(), null);
        this.postgreSql = engine.postgreSql();
        this.engineDescription = engine.description();
        this.ownsDataSource = false;
        this.dataSource = supplied;
        LogAPI.info("DbManager", "[T10] Base fournie par l'application : " + engine.description() + ".");
    }

    private void buildDescribed(DbConfig config) {
        warnIfUnverifiedTls(config);
        boolean isPostgres = config.type() == DatabaseType.POSTGRESQL_REMOTE;
        HikariDataSource built = buildDataSource(config);
        try {
            migrate(built, isPostgres, schemaOf(config));
        } catch (RuntimeException e) {
            // A pool whose schema could not be brought up is never handed out
            built.close();
            throw e;
        }
        this.postgreSql = isPostgres;
        this.engineDescription = config.type().name();
        this.ownsDataSource = true;
        this.dataSource = built;
    }

    /**
     * Whether this failure says the database is out of reach — rather than refusing something T10
     * asked for: the server does not answer, the login is refused, the database is missing or
     * stopping.
     */
    static boolean isOutage(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof java.net.ConnectException || current instanceof java.net.UnknownHostException
                    || current instanceof java.net.NoRouteToHostException || current instanceof java.net.SocketTimeoutException) {
                return true;
            }
            if (current instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (state.startsWith("08") || state.startsWith("28") || state.equals("3D000")
                        || state.startsWith("57P") || state.startsWith("53")) {
                    return true;
                }
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    /** What the log says of an outage: its kind, from the SQL state. */
    private static String outageKind(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (state.startsWith("08")) {
                    return "serveur injoignable";
                }
                if (state.startsWith("28")) {
                    return "connexion refusée au compte";
                }
                if (state.equals("3D000")) {
                    return "base introuvable sur le serveur";
                }
                if (state.startsWith("57P")) {
                    return "serveur en arrêt";
                }
                if (state.startsWith("53")) {
                    return "ressources du serveur épuisées";
                }
                return "état SQL " + state;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return "serveur injoignable";
    }

    /**
     * The database could not be opened: said as an outage (DatabaseAccessException) — answered
     * 500 by the HTTP filter, "service unavailable" by a screen — and tried again at the next call.
     */
    private static com.projectt48.T10.interfaces.DatabaseAccessException unreachable(DbStore store, Throwable failure) {
        String message = "[T10] Base « " + store.name() + " » injoignable (" + outageKind(failure) + ") : "
                + failure.getMessage() + " Nouvel essai dans quelques secondes.";
        LogAPI.error("DbManager", message, failure);
        return new com.projectt48.T10.interfaces.DatabaseAccessException(message, failure);
    }

    /**
     * The database a described server target opens: the one it names, or T10's default — "t10" on
     * PostgreSQL, the store's own name on an H2 server.
     */
    private String databaseOf(DbConfig config) {
        return databaseOf(store, config);
    }

    public static String databaseOf(DbStore store, DbConfig config) {
        if (config.database() != null && !config.database().isBlank()) {
            return config.database();
        }
        return config.type() == DatabaseType.POSTGRESQL_REMOTE ? POSTGRESQL_DATABASE : store.name();
    }

    /**
     * The schema a described server target works in: the one it names, or the store's own name —
     * a local H2 file is its store's alone and needs none.
     */
    private @Nullable String schemaOf(DbConfig config) {
        return schemaOf(store, config);
    }

    private static @Nullable String schemaOf(DbStore store, DbConfig config) {
        if (config.type() == DatabaseType.H2_LOCAL) {
            return null;
        }
        String schema = (config.schema() != null && !config.schema().isBlank()) ? config.schema() : store.name();
        // Lower case only: PostgreSQL folds unquoted names down, H2 up — one rule keeps both exact.
        if (!DbTargetRules.isValidSchema(schema)) {
            throw new IllegalArgumentException("[T10] Schéma refusé pour la base « " + store.name() + " » : [" + schema
                    + "]. Lettres minuscules, chiffres et _, commençant par une lettre.");
        }
        return schema;
    }

    /**
     * Where a server target described for this database is, and who reaches it — T10's defaults
     * applied, as the pool will see them (DbSeparation). Not for a local H2 file, whose login T10
     * generates.
     */
    public static DbIdentity identityOf(DbStore store, DbConfig config) {
        if (config.type() == DatabaseType.H2_LOCAL) {
            throw new IllegalArgumentException("[T10] Une base H2 locale n'a pas d'identité décrite : T10 génère son compte.");
        }
        return new DbIdentity(config.host() + ":" + config.port(), databaseOf(store, config), schemaOf(store, config),
                String.valueOf(config.user()), config.password());
    }

    /** Checked against the other databases of its set, when it has one (DbSeparation). */
    private void checkSeparation(DbIdentity identity) {
        if (separation != null) {
            separation.check(store, identity);
        }
    }

    /** What a supplied pool is connected to, as its driver says it. */
    private static DbIdentity identityOf(DbStore store, DataSource supplied) {
        try (Connection connection = supplied.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = connection.getCatalog();
            return new DbIdentity(String.valueOf(metaData.getURL()), catalog != null ? catalog : "",
                    connection.getSchema(), String.valueOf(metaData.getUserName()), null);
        } catch (SQLException e) {
            throw unreachable(store, e);
        }
    }

    /**
     * Creates the schema before the pool is built on it — a connection set on a schema that does not
     * exist fails on H2. The login needs the right to create it, or the schema must already be there.
     */
    private void createSchemaIfAbsent(HikariConfig pool, DbConfig config, String schema) {
        Properties properties = new Properties();
        config.parameters().forEach(properties::setProperty);
        if (pool.getUsername() != null) {
            properties.setProperty("user", pool.getUsername());
        }
        if (pool.getPassword() != null) {
            properties.setProperty("password", pool.getPassword());
        }
        try (Connection connection = DriverManager.getConnection(pool.getJdbcUrl(), properties)) {
            // Looked for first: PostgreSQL checks the right to create a schema before IF NOT EXISTS,
            // and a login given its own schema, without that right on the database, would be refused.
            if (schemaExists(connection, schema)) {
                return;
            }
            try (Statement statement = connection.createStatement()) {
                // The name is checked (DbTargetRules#isValidSchema): never text that could end the statement.
                statement.execute("CREATE SCHEMA IF NOT EXISTS \"" + schema + "\"");
            }
        } catch (SQLException e) {
            if (isOutage(e)) {
                // The server, not the schema: saying "create it" would send the reader the wrong way.
                throw unreachable(store, e);
            }
            throw new IllegalStateException("[T10] Schéma « " + schema + " » impossible à créer : "
                    + e.getMessage() + " Créez-le, ou donnez à ce compte le droit de le faire.", e);
        }
    }

    /** As created: quoted, so exactly this name — lower case on both engines (DbTargetRules). */
    static boolean schemaExists(Connection connection, String schema) throws SQLException {
        try (ResultSet schemas = connection.getMetaData().getSchemas(null, schema)) {
            while (schemas.next()) {
                if (schema.equals(schemas.getString("TABLE_SCHEM"))) {
                    return true;
                }
            }
            return false;
        }
    }

    private HikariDataSource buildDataSource(DbConfig config) {
        HikariConfig hikariConfig = new HikariConfig();
        String schema = schemaOf(config);

        if (config.type() == DatabaseType.POSTGRESQL_REMOTE) {
            try {
                Class.forName("org.postgresql.Driver");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Le driver PostgreSQL (org.postgresql.Driver) est introuvable dans le classpath.", e);
            }
            hikariConfig.setJdbcUrl(String.format("jdbc:postgresql://%s:%d/%s", config.host(), config.port(), databaseOf(config)));
            hikariConfig.setUsername(config.user());
            hikariConfig.setPassword(config.password());
            checkSeparation(identityOf(store, config));
        } else if (config.type() == DatabaseType.H2_REMOTE) {
            // H2 server mode (TCP)
            try {
                Class.forName("org.h2.Driver");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Le driver H2 (org.h2.Driver) est introuvable dans le classpath.", e);
            }
            hikariConfig.setJdbcUrl(String.format("jdbc:h2:tcp://%s:%d/%s", config.host(), config.port(), databaseOf(config)));
            hikariConfig.setUsername(config.user());
            hikariConfig.setPassword(config.password());
            checkSeparation(identityOf(store, config));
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

            // Its own login per file: the three local databases share neither a file, nor a user,
            // nor a password (DbSeparation).
            String h2User = "t10_" + dbName;
            hikariConfig.setJdbcUrl(h2Url);
            hikariConfig.setUsername(h2User);
            hikariConfig.setPassword(credentials.filePasswordHex() + " " + credentials.userPassword());
            checkSeparation(new DbIdentity("local:" + dbDir, dbName, null, h2User, credentials.userPassword()));
        }

        if (schema != null) {
            createSchemaIfAbsent(hikariConfig, config, schema);
            hikariConfig.setSchema(schema);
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

        try {
            return new HikariDataSource(hikariConfig);
        } catch (RuntimeException e) {
            // Hikari opens a first connection as it builds the pool, and says so with its own exception.
            if (isOutage(e) || e instanceof com.zaxxer.hikari.pool.HikariPool.PoolInitializationException) {
                throw unreachable(store, e);
            }
            throw e;
        }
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
    private static Engine inspect(DbStore store, DataSource supplied) {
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
            throw unreachable(store, e);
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
     * connection is handed out, in its own schema when its target has one. Its history is its own
     * table; the baseline at 0 lets its V1 run in a schema the application's own tables already use
     * (a supplied pool).
     */
    private void migrate(DataSource ds, boolean postgreSql, @Nullable String schema) {
        refuseForeignData(ds);
        var flyway = Flyway.configure()
                .dataSource(ds)
                .locations(store.migrations())
                .table(store.historyTable())
                .placeholders(Map.of("idColumnDefinition", postgreSql ? "BIGSERIAL PRIMARY KEY" : "INT AUTO_INCREMENT PRIMARY KEY"))
                .baselineOnMigrate(true)
                .baselineVersion("0");
        if (schema != null) {
            flyway = flyway.schemas(schema).defaultSchema(schema);
        }
        flyway.load().migrate();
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
