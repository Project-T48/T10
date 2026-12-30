package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.functions.DbCredentialFile;
import com.projectt48.T10.functions.DbTargetRules;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.projectfiles.AccessRights;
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
import java.nio.file.Path;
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
import static com.projectt48.T10.functions.T10Instance.getPath;

/**
 * One database of T10 ({@link DbStore} — which one, and the migrations that build it): a pool T10
 * builds from a description ({@link DbConfig} — encrypted local H2, H2 server, PostgreSQL), or a
 * {@link DataSource} the application supplies ({@link DbTarget#of(DataSource)}).
 */
public class DbManager {
    private static final String H2_BIND_ADDRESS = "h2.bindAddress";

    private static final String CLOSED_MESSAGE = "[T10] DbManager closed (close() already called): no connection can be obtained any more.";
    /** The PostgreSQL database T10 uses on a server when its target names none. */
    public static final String POSTGRESQL_DATABASE = "t10";
    /**
     * SQLStates an H2 server answers for a database it does not have and may not create: 90149 when
     * it was not started with -ifNotExists, 90146 when the URL forbids creating it.
     */
    private static final Set<String> H2_DATABASE_NOT_FOUND = Set.of("90149", "90146");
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
    // The vault's alone: what seals its entries, one per open database.
    private final VaultProtection vaultProtection = new VaultProtection(this);

    // The last opening that failed as an outage, and when (System.nanoTime)
    private @Nullable DatabaseAccessException lastOutage;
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

    /** What seals the entries of the vault, when this database is the vault. */
    VaultProtection vaultProtection() {
        return vaultProtection;
    }

    static {
        // A local H2 file is shared between the processes of this machine (AUTO_SERVER), over a port H2
        // opens — on every network card unless told otherwise. Read by H2 when it is first used; a value
        // the operator gave (-Dh2.bindAddress) is kept.
        if (System.getProperty(H2_BIND_ADDRESS) == null) {
            System.setProperty(H2_BIND_ADDRESS, "127.0.0.1");
        }
    }

    private DbManager(DbStore store, Supplier<DbTarget> target, @Nullable DbSeparation separation) {
        this.store = Objects.requireNonNull(store, "store");
        this.target = target;
        this.separation = separation;
        this.dbDir =  getPath(dbConf, null);
        this.dbName = store.id();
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
     * Whether this database's target has been decided — after which it no longer changes until the
     * restart, opened or not yet.
     */
    public boolean isResolved() {
        return decided != null;
    }

    /**
     * Whether the application supplied the database (DbTarget#of) — answered without opening it.
     */
    public boolean isSuppliedByApplication() {
        return decide().dataSource() != null;
    }

    /**
     * The configuration T10 builds its pool from — empty when the application supplied the
     * DataSource, since T10 then described nothing.
     */
    public Optional<DbConfig> describedConfig() {
        DbTarget chosen = decide();
        return chosen.dataSource() != null ? Optional.empty() : Optional.of(chosen.dbConfig());
    }

    /**
     * Where this database is and who reaches it (DbSeparation) — empty for T10's local file. A
     * supplied pool says it through its driver, and opens a connection to.
     */
    public Optional<DbIdentity> identity() {
        DbTarget chosen = decide();
        if (chosen.dataSource() != null) {
            return Optional.of(identityOf(store, chosen.dataSource()));
        }
        DbConfig config = chosen.dbConfig();
        return config.type() == DatabaseType.H2_LOCAL ? Optional.empty() : Optional.of(identityOf(store, config));
    }

    /**
     * Whether the database is PostgreSQL rather than H2 — the one dialect question T10's SQL asks.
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
     * @throws DatabaseAccessException the database could not be
     * opened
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
                } catch (DatabaseAccessException outage) {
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
        DatabaseAccessException last = lastOutage;
        if (last != null && System.nanoTime() - lastOutageAt < TimeUnit.MILLISECONDS.toNanos(outageRestMillis)) {
            throw new DatabaseAccessException(last.getMessage(), last.getCause());
        }
    }

    private void useSupplied(DataSource supplied) {
        Engine engine = inspect(store, supplied);
        DbIdentity identity = identityOf(store, supplied);
        String prefix = suppliedPrefixProblem(store, identity.schema());
        if (prefix != null) {
            throw new IllegalStateException("[T10] Database '" + store.id() + "' refused: " + prefix);
        }
        checkSeparation(identity);
        // The application's pool keeps the schema it chose: T10 migrates into it.
        migrate(supplied, engine.postgreSql(), null);
        this.postgreSql = engine.postgreSql();
        this.engineDescription = engine.description();
        this.ownsDataSource = false;
        this.dataSource = supplied;
        LogAPI.infoFor("T10", "DbManager", "[T10] Database supplied by the application: " + engine.description() + ".");
    }

    private void buildDescribed(DbConfig config) {
        String prefix = prefixProblem(store, config);
        if (prefix != null) {
            throw new IllegalStateException("[T10] Database '" + store.id() + "' refused: " + prefix);
        }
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
        if (config.type() == DatabaseType.H2_LOCAL) {
            warnIfH2LosesWrites(built);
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
                    return "server unreachable";
                }
                if (state.startsWith("28")) {
                    return "connection refused for the account";
                }
                if (state.equals("3D000")) {
                    return "database not found on the server";
                }
                if (state.startsWith("57P")) {
                    return "server shutting down";
                }
                if (state.startsWith("53")) {
                    return "server resources exhausted";
                }
                return "SQL state " + state;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return "server unreachable";
    }

    /**
     * The database could not be opened: said as an outage (DatabaseAccessException) — answered 503
     * by the HTTP filter, "service unavailable" by a screen — and tried again at the next call.
     */
    private static DatabaseAccessException unreachable(DbStore store, Throwable failure) {
        String message = "[T10] Database '" + store.id() + "' unreachable (" + outageKind(failure) + "): "
                + failure.getMessage() + " Retrying in a few seconds.";
        LogAPI.errorFor("T10", "DbManager", message, failure);
        return new DatabaseAccessException(message, failure);
    }

    /**
     * The database a described server target opens: the one it names, or T10's default — "t10" on
     * PostgreSQL, the store's own name on an H2 server.
     */
    private String databaseOf(DbConfig config) {
        return databaseOf(store, config);
    }

    /**
     * The target with its name prefixed by this instance (docs/PLAN-STRUCTURE-BASES.md, decision 47):
     * on a PostgreSQL server the schema, on an H2 server the database — {@code <instance>_<name>}, the
     * prefix added when the name lacks it, the store's own name when none is given. Written so into
     * the structure, at the first start and by the screen. A local H2 file needs none: it lives in the
     * instance's folder.
     */
    public static DbConfig withInstanceNames(DbStore store, DbConfig config) {
        return switch (config.type()) {
            case H2_LOCAL -> config;
            case POSTGRESQL_REMOTE -> config.withSchema(T10Instance.prefixed(
                    config.schema() == null || config.schema().isBlank() ? store.id() : config.schema()));
            case H2_REMOTE -> config.withDatabase(T10Instance.prefixed(
                    config.database() == null || config.database().isBlank() ? store.id() : config.database()));
        };
    }

    /**
     * The name of this server target that has to begin with the instance's prefix and does not — null
     * when it does, or when the target is T10's local file (decision 47).
     */
    public static @Nullable String nameWithoutPrefix(DbStore store, DbConfig config) {
        String name = switch (config.type()) {
            case H2_LOCAL -> null;
            case POSTGRESQL_REMOTE -> schemaOf(store, config);
            case H2_REMOTE -> databaseOf(store, config);
        };
        return name == null || T10Instance.isPrefixed(name) ? null : name;
    }

    /** Why this server target is refused for its name — null when its name begins with the prefix. */
    public static @Nullable String prefixProblem(DbStore store, DbConfig config) {
        String name = nameWithoutPrefix(store, config);
        if (name == null) {
            return null;
        }
        return "its " + (config.type() == DatabaseType.POSTGRESQL_REMOTE ? "schema " : "database ") + name
                + " does not begin with this instance's prefix " + T10Instance.prefix() + " (for example "
                + T10Instance.prefix() + store.id() + "): on a server, only the name keeps two instances apart.";
    }

    /** Why this pool of the application is refused for its schema — null when it begins with the prefix. */
    static @Nullable String suppliedPrefixProblem(DbStore store, @Nullable String schema) {
        if (T10Instance.isPrefixed(schema)) {
            return null;
        }
        if (schema == null || schema.isBlank()) {
            // What the driver answers when the schema the pool names does not exist (PostgreSQL's
            // search_path, currentSchema) — or when it names none: never "schema null".
            return "the application's pool works in no schema: the schema it names (currentSchema, search_path) "
                    + "does not exist on the server, or it names none. Create a schema of this instance (for example "
                    + T10Instance.prefix() + store.id() + ") and give it to the pool — on a server, only the name "
                    + "keeps two instances apart.";
        }
        return "the application's pool works in schema " + schema + ", which does not begin with this instance's "
                + "prefix " + T10Instance.prefix() + ": give the pool a schema of this instance (for example "
                + T10Instance.prefix() + store.id() + ") — on a server, only the name keeps two instances apart.";
    }

    /**
     * The target with the names T10 opens written in, its defaults applied — what the screen shows of
     * a target recorded with blank names (docs/PLAN-STRUCTURE-BASES.md, decision 46).
     */
    public static DbConfig withEffectiveNames(DbStore store, DbConfig config) {
        if (config.type() == DatabaseType.H2_LOCAL) {
            return config;
        }
        return config.withDatabase(databaseOf(store, config)).withSchema(schemaOf(store, config));
    }

    public static String databaseOf(DbStore store, DbConfig config) {
        if (config.database() != null && !config.database().isBlank()) {
            return config.database();
        }
        return config.type() == DatabaseType.POSTGRESQL_REMOTE ? POSTGRESQL_DATABASE : store.id();
    }

    /**
     * The schema a described server target works in: the one it names, or the store's own name — a
     * local H2 file is its store's alone and needs none.
     */
    private @Nullable String schemaOf(DbConfig config) {
        return schemaOf(store, config);
    }

    public static @Nullable String schemaOf(DbStore store, DbConfig config) {
        if (config.type() == DatabaseType.H2_LOCAL) {
            return null;
        }
        String schema = (config.schema() != null && !config.schema().isBlank()) ? config.schema() : store.id();
        // Lower case only: PostgreSQL folds unquoted names down, H2 up
        if (!DbTargetRules.isValidSchema(schema)) {
            throw new IllegalArgumentException("[T10] Schema refused for database '" + store.id() + "': [" + schema
                    + "]. Lowercase letters, digits and _, starting with a letter.");
        }
        return schema;
    }

    /**
     * Where a server target described for this database is, and who reaches it — T10's defaults
     * applied, as the pool will see them (DbSeparation).
     */
    public static DbIdentity identityOf(DbStore store, DbConfig config) {
        if (config.type() == DatabaseType.H2_LOCAL) {
            throw new IllegalArgumentException("[T10] A local H2 database has no described identity: T10 generates its own account.");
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
    static DbIdentity identityOf(DbStore store, DataSource supplied) {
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
     * Creates the schema before the pool is built on it — a connection set on a schema that does
     * not exist fails on H2.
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
        try (Connection connection = connectCreatingDatabase(pool, config, properties)) {
            // Looked for first: PostgreSQL checks the right to create a schema before IF NOT
            // EXISTS, and a login given its own schema, without that right on the database, would
            // be refused.
            if (schemaExists(connection, schema)) {
                return;
            }
            try (Statement statement = connection.createStatement()) {
                // The name is checked (DbTargetRules#isValidSchema): never text that could end the
                // statement.
                statement.execute("CREATE SCHEMA IF NOT EXISTS \"" + schema + "\"");
            }
        } catch (SQLException e) {
            if (isOutage(e)) {
                // The server, not the schema: saying "create it" would send the reader the wrong
                // way.
                throw unreachable(store, e);
            }
            throw new IllegalStateException("[T10] Schema '" + schema + "' cannot be created: "
                    + e.getMessage() + " Create it, or give this account the right to do so.", e);
        }
    }

    /**
     * The first connection to a server target. A PostgreSQL server with no database of that name gets
     * it created (PostgresDatabases), then the connection is tried again; an H2 server that does not
     * create databases is told as what it is, not as a schema that cannot be created.
     */
    private Connection connectCreatingDatabase(HikariConfig pool, DbConfig config, Properties properties)
            throws SQLException {
        try {
            return DriverManager.getConnection(pool.getJdbcUrl(), properties);
        } catch (SQLException failure) {
            if (config.type() == DatabaseType.POSTGRESQL_REMOTE && PostgresDatabases.isMissing(failure)) {
                PostgresDatabases.create(config.host(), config.port(), databaseOf(config), properties);
                return DriverManager.getConnection(pool.getJdbcUrl(), properties);
            }
            if (config.type() == DatabaseType.H2_REMOTE && isH2DatabaseRefused(failure.getSQLState())) {
                throw new IllegalStateException("[T10] Database '" + databaseOf(config) + "' not found on the H2 "
                        + "server, which does not create databases. Create it, or start the server with "
                        + "-ifNotExists.", failure);
            }
            throw failure;
        }
    }

    /** Whether this SQLState is an H2 server saying it has no such database and will not create it. */
    public static boolean isH2DatabaseRefused(@Nullable String sqlState) {
        return sqlState != null && H2_DATABASE_NOT_FOUND.contains(sqlState);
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
                throw new IllegalStateException("The PostgreSQL driver (org.postgresql.Driver) was not found on the classpath.", e);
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
                throw new IllegalStateException("The H2 driver (org.h2.Driver) was not found on the classpath.", e);
            }
            hikariConfig.setJdbcUrl(String.format("jdbc:h2:tcp://%s:%d/%s", config.host(), config.port(), databaseOf(config)));
            hikariConfig.setUsername(config.user());
            hikariConfig.setPassword(config.password());
            checkSeparation(identityOf(store, config));
        } else {
            AccessRights.createFolder(Path.of(dbDir));

            // Encrypted credentials generated/fetched once, at pool construction (not per
            // connection).
            DbCredentials credentials = DbCredentialFile.ensure(configurationT10, dbName, config);

            try {
                Class.forName("org.h2.Driver");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("The H2 driver (org.h2.Driver) was not found on the classpath.", e);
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
                LogAPI.warnFor("T10", "DbManager", "[T10] Connection parameters ignored for H2_LOCAL: "
                        + config.parameters().keySet() + ". Its URL carries the file encryption, which a "
                        + "parameter could disable.");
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
            // Hikari opens a first connection as it builds the pool, and says so with its own
            // exception.
            if (isOutage(e) || e instanceof com.zaxxer.hikari.pool.HikariPool.PoolInitializationException) {
                throw unreachable(store, e);
            }
            throw e;
        }
    }

    /**
     * H2 2.5 forgets the last committed write when the process is killed after a quiet moment (seen with
     * 2.5.250 and 2.5.252, neither before nor from 2.6.260): the application supplies H2, so it is told.
     */
    private void warnIfH2LosesWrites(DataSource local) {
        try (Connection connection = local.getConnection()) {
            String version = connection.getMetaData().getDatabaseProductVersion();
            if (losesWrites(version)) {
                LogAPI.errorFor("T10", "DbManager", "[T10] Database '" + store.id() + "': H2 " + version + " can lose the last "
                        + "committed writes when the application is killed. Move the application to H2 2.6.260 or later.");
            }
        } catch (SQLException unreadable) {
            LogAPI.warnFor("T10", "DbManager", "[T10] H2 version unreadable: " + unreadable.getMessage());
        }
    }

    static boolean losesWrites(@Nullable String h2Version) {
        return h2Version != null && h2Version.startsWith("2.5.");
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
            LogAPI.warnFor("T10", "DbManager", "[T10] PostgreSQL connection without server certificate verification (sslmode="
                    + (sslMode == null ? "absent" : sslMode) + "): account credentials and data exposed to "
                    + "interception. Add withParameter(\"sslmode\", \"verify-full\") to the DbConfig.");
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
            throw new IllegalStateException("[T10] Database supplied by the application not supported: " + description
                    + ". T10 runs on H2 or PostgreSQL — its schema and queries are written for these two engines.");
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
                throw new IllegalStateException("[T10] Database '" + store.id() + "': table " + store.markerTable()
                        + " is already there, without the history " + store.historyTable() + ". It is the data of a "
                        + "former single T10 database (before its three databases) or of another installation: T10 does not "
                        + "open on top of it. Delete them, or give this database an empty target.");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Reading the schema of database '" + store.id() + "' failed: "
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
     * connection is handed out, in its own schema when its target has one.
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

    /**
     * One connection to what {@code config} describes for this database, without a pool and without
     * migrating — how a target is looked at before it is used (InstallationIdentity#peek). Empty when
     * there is nothing there yet: no local file, no database of that name on the server.
     *
     * @param inUse whether this JVM has the local file open as this database right now — then it is
     * reached exactly as its pool reaches it, sharing the open database
     * @throws SQLException if the server or the file refuses the connection
     */
    static Optional<Connection> peekConnection(DbStore store, DbConfig config, boolean inUse) throws SQLException {
        String schema = schemaOf(store, config);
        Properties properties = new Properties();
        Connection connection;
        if (config.type() == DatabaseType.H2_LOCAL) {
            String dir = getPath(dbConf, null);
            if (!new File(dir, store.id() + ".mv.db").isFile()) {
                return Optional.empty();
            }
            DbCredentials credentials = DbCredentialFile.ensure(configurationT10, store.id(), config);
            properties.setProperty("user", "t10_" + store.id());
            properties.setProperty("password", credentials.filePasswordHex() + " " + credentials.userPassword());
            // Not left open in this JVM after a look, unless it is open anyway.
            String url = "jdbc:h2:" + dir + File.separator + store.id() + ";CIPHER=AES256;IFEXISTS=TRUE;"
                    + (inUse ? "DB_CLOSE_DELAY=-1;AUTO_SERVER=TRUE;" : "AUTO_SERVER=TRUE;");
            connection = DriverManager.getConnection(url, properties);
        } else {
            config.parameters().forEach(properties::setProperty);
            if (config.user() != null) {
                properties.setProperty("user", config.user());
            }
            if (config.password() != null) {
                properties.setProperty("password", config.password());
            }
            String url = config.type() == DatabaseType.POSTGRESQL_REMOTE
                    ? String.format("jdbc:postgresql://%s:%d/%s", config.host(), config.port(), databaseOf(store, config))
                    : String.format("jdbc:h2:tcp://%s:%d/%s;IFEXISTS=TRUE", config.host(), config.port(), databaseOf(store, config));
            try {
                connection = DriverManager.getConnection(url, properties);
            } catch (SQLException failure) {
                if ((config.type() == DatabaseType.POSTGRESQL_REMOTE && PostgresDatabases.isMissing(failure))
                        || (config.type() == DatabaseType.H2_REMOTE && isH2DatabaseRefused(failure.getSQLState()))) {
                    return Optional.empty();
                }
                throw failure;
            }
        }
        try {
            if (schema != null) {
                if (!schemaExists(connection, schema)) {
                    connection.close();
                    return Optional.empty();
                }
                connection.setSchema(schema);
            }
            return Optional.of(connection);
        } catch (SQLException | RuntimeException failure) {
            // Nobody has it to close it.
            connection.close();
            throw failure;
        }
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
