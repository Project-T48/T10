package com.projectt48.T10.functions;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.AccountDbConfig;
import jakarta.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a database target saved from the panel may contain — for the DEV role, which saves it, not for
 * the application's own code, which configures what it likes (PrefInitialiseCommon).
 * <p>
 * <b>The host</b> is a host name or an IP address, nothing else. It is placed in a JDBC URL
 * ({@code jdbc:postgresql://host:port/db}), where a slash, a question mark or a semicolon starts a
 * path, driver options or H2 settings — one of which, INIT, runs SQL at connection time.
 * <p>
 * <b>The driver parameters</b> come from a fixed list. PostgreSQL's driver loads classes named in its
 * properties (socketFactory, sslfactory, sslhostnameverifier, sslpasswordcallback,
 * authenticationPluginClassName) and writes files (loggerFile): from a browser, that is code run and
 * files written on the server. The list keeps what a real deployment needs — TLS, timeouts,
 * identification. H2's server properties are its settings, INIT among them: none is allowed.
 */
public final class DbTargetRules {

    /** PostgreSQL driver properties a panel-saved target may carry: TLS, timeouts, identification. */
    public static final Set<String> POSTGRES_PARAMETERS = Set.of(
            "sslmode", "sslrootcert", "sslcert", "sslkey", "channelBinding", "gssEncMode",
            "connectTimeout", "socketTimeout", "loginTimeout", "cancelSignalTimeout", "tcpKeepAlive",
            "ApplicationName", "currentSchema", "targetServerType", "readOnly", "prepareThreshold");

    /** H2 server settings a panel-saved target may carry: none — INIT is one of them. */
    public static final Set<String> H2_REMOTE_PARAMETERS = Set.of();

    private static final Pattern HOST_NAME = Pattern.compile(
            "(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*");
    private static final Pattern IPV6_LITERAL = Pattern.compile("\\[[0-9A-Fa-f:.]{2,45}]");

    private DbTargetRules() {
        // utility class
    }

    /** Whether this is a host name, an IPv4 address or a bracketed IPv6 address — and nothing more. */
    public static boolean isValidHost(@Nullable String host) {
        return host != null && (HOST_NAME.matcher(host).matches() || IPV6_LITERAL.matcher(host).matches());
    }

    public static boolean isValidPort(int port) {
        return port >= 1 && port <= 65535;
    }

    /** The driver parameters this type of target may carry. */
    public static Set<String> allowedParameters(DatabaseType type) {
        return switch (type) {
            case POSTGRESQL_REMOTE -> POSTGRES_PARAMETERS;
            case H2_REMOTE -> H2_REMOTE_PARAMETERS;
            // Ignored for a local H2 (AccountDbManager): its URL carries the file encryption.
            case H2_LOCAL -> Set.of();
        };
    }

    /** The parameters, among these, this type of target may not carry — empty when all are allowed. */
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
     * @throws IllegalArgumentException naming what is refused, when a remote target has an invalid host or
     *                                  port, or a parameter outside the list
     */
    public static void requireAllowed(AccountDbConfig config) {
        if (config == null || config.type() == null || config.type() == DatabaseType.H2_LOCAL) {
            return;
        }
        if (!isValidHost(config.host())) {
            throw new IllegalArgumentException("[T10] Hôte de base refusé : [" + config.host()
                    + "] n'est ni un nom d'hôte ni une adresse IP.");
        }
        if (!isValidPort(config.port())) {
            throw new IllegalArgumentException("[T10] Port de base refusé : " + config.port() + ".");
        }
        Set<String> refused = refusedParameters(config.type(), config.parameters());
        if (!refused.isEmpty()) {
            throw new IllegalArgumentException("[T10] Paramètres de connexion refusés pour " + config.type() + " : "
                    + refused + ". Autorisés : " + allowedParameters(config.type()) + ".");
        }
    }
}
