package com.projectt48.T10.functions;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import jakarta.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a database target saved from the panel may contain — for the DEV role, which saves it, not
 * for the application's own code, which configures what it likes (DbTarget).
 */
public final class DbTargetRules {

    /**
     * PostgreSQL driver properties a panel-saved target may carry: TLS, timeouts, identification.
     */
    public static final Set<String> POSTGRES_PARAMETERS = Set.of(
            "sslmode", "sslrootcert", "sslcert", "sslkey", "channelBinding", "gssEncMode",
            "connectTimeout", "socketTimeout", "loginTimeout", "cancelSignalTimeout", "tcpKeepAlive",
            "ApplicationName", "targetServerType", "readOnly", "prepareThreshold");

    /** H2 server settings a panel-saved target may carry: none — INIT is one of them. */
    public static final Set<String> H2_REMOTE_PARAMETERS = Set.of();

    /**
     * The longest name: PostgreSQL keeps 63 characters of a name (NAMEDATALEN − 1) and would cut
     * the rest — two instances could then meet under one name. H2's names are held to it too.
     */
    public static final int NAME_MAX_LENGTH = 63;

    private static final Pattern HOST_NAME = Pattern.compile(
            "(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*");
    private static final Pattern IPV6_LITERAL = Pattern.compile("\\[[0-9A-Fa-f:.]{2,45}]");
    /** A database name T10 puts in a connection URL: nothing that could change the URL. */
    private static final Pattern DATABASE_NAME = Pattern.compile("[A-Za-z0-9_-]{1," + NAME_MAX_LENGTH + "}");
    /** A schema T10 creates and quotes: lower case on every engine. */
    private static final Pattern SCHEMA_NAME = Pattern.compile("[a-z][a-z0-9_]{0," + (NAME_MAX_LENGTH - 1) + "}");

    private DbTargetRules() {
        // utility class
    }

    /** What is left of {@link #NAME_MAX_LENGTH} after this instance's prefix — for the name typed. */
    public static int lengthAfterPrefix() {
        return NAME_MAX_LENGTH - T10Instance.prefix().length();
    }

    /** Whether this name is longer than {@link #NAME_MAX_LENGTH}, its prefix included. */
    public static boolean isTooLong(@Nullable String name) {
        return name != null && name.length() > NAME_MAX_LENGTH;
    }

    /**
     * Whether this is a host name, an IPv4 address or a bracketed IPv6 address — and nothing more.
     */
    public static boolean isValidHost(@Nullable String host) {
        return host != null && (HOST_NAME.matcher(host).matches() || IPV6_LITERAL.matcher(host).matches());
    }

    public static boolean isValidPort(int port) {
        return port >= 1 && port <= 65535;
    }

    /** Whether this may name a database in a connection URL — null or blank: T10's default. */
    public static boolean isValidDatabaseName(@Nullable String database) {
        return database == null || database.isBlank() || DATABASE_NAME.matcher(database).matches();
    }

    /**
     * Whether this may name a schema: lower case, digits and _, starting with a letter — null or
     * blank: T10's default, the name of the T10 database it holds.
     */
    public static boolean isValidSchema(@Nullable String schema) {
        return schema == null || schema.isBlank() || SCHEMA_NAME.matcher(schema).matches();
    }

    /** The driver parameters this type of target may carry. */
    public static Set<String> allowedParameters(DatabaseType type) {
        return switch (type) {
            case POSTGRESQL_REMOTE -> POSTGRES_PARAMETERS;
            case H2_REMOTE -> H2_REMOTE_PARAMETERS;
            // Ignored for a local H2 (DbManager): its URL carries the file encryption.
            case H2_LOCAL -> Set.of();
        };
    }

    /**
     * The parameters, among these, this type of target may not carry — empty when all are allowed.
     */
    public static Set<String> refusedParameters(DatabaseType type, @Nullable Map<String, String> parameters) {
        Set<String> refused = new LinkedHashSet<>();
        if (parameters != null && type != DatabaseType.H2_LOCAL) {
            for (String key : parameters.keySet()) {
                if (!allowedParameters(type).contains(key)) {
                    refused.add(key);
                }
            }
        }
        return refused;
    }

    /**
     * @throws IllegalArgumentException naming what is refused, when a remote target has an invalid
     * host or port, or a parameter outside the list
     */
    public static void requireAllowed(DbConfig config) {
        if (config == null || config.type() == null || config.type() == DatabaseType.H2_LOCAL) {
            return;
        }
        if (!isValidHost(config.host())) {
            throw new IllegalArgumentException("[T10] Database host refused: [" + config.host()
                    + "] is neither a host name nor an IP address.");
        }
        if (!isValidPort(config.port())) {
            throw new IllegalArgumentException("[T10] Database port refused: " + config.port() + ".");
        }
        for (String name : new String[] {config.database(), config.schema()}) {
            if (isTooLong(name)) {
                throw new IllegalArgumentException("[T10] Name refused: [" + name + "] is " + name.length()
                        + " characters long, at most " + NAME_MAX_LENGTH + " — the instance's prefix included.");
            }
        }
        if (!isValidDatabaseName(config.database())) {
            throw new IllegalArgumentException("[T10] Database name refused: [" + config.database()
                    + "]. Letters, digits, _ and -.");
        }
        if (!isValidSchema(config.schema())) {
            throw new IllegalArgumentException("[T10] Schema refused: [" + config.schema()
                    + "]. Lowercase letters, digits and _, starting with a letter.");
        }
        Set<String> refused = refusedParameters(config.type(), config.parameters());
        if (!refused.isEmpty()) {
            throw new IllegalArgumentException("[T10] Connection parameters refused for " + config.type() + ": "
                    + refused + ". Allowed: " + allowedParameters(config.type()) + ".");
        }
    }
}
