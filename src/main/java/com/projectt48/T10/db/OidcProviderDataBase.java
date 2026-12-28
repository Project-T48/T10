package com.projectt48.T10.db;

import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.OidcDiscovery;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Persistent OIDC provider registry, one row per (realmId, providerId) — replaces AppContext's
 * former in-memory-only Map<String, OidcProviderConfig>.
 */
public class OidcProviderDataBase {

    private final DbManager dbManager;
    // The vault: the hashes and encryption keys this table's rows name by opaque id
    private final DbManager vault;

    public OidcProviderDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    public void add(String realmId, OidcProviderConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "INSERT INTO confOidcProvider (realmId, providerId, displayName, clientId, clientSecret, "
                + "clientSecretLevel, clientSecretAlgo, authorizationEndpoint, tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt, "
                + "tokenEndpointAuthMethod, idTokenSigningAlgs, endSessionEndpoint, logoutAtProvider) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, config.clientSecret(), secretLevel, secretAlgo);
        OidcDiscovery discovery = config.discovery();
        executeUpdate(dbManager, sql, "Error saving the OIDC provider: " + config.providerId(),
                realmId, config.providerId(), config.displayName(), config.clientId(),
                encryptedSecret, encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.authorizationEndpoint(), config.tokenEndpoint(), config.jwksUri(), config.issuer(),
                serializeScopes(config.scopes()), config.userinfoEndpoint(), config.requireEmailVerified(), storedPrompt(config),
                discovery != null ? discovery.tokenEndpointAuthMethod() : null,
                discovery != null ? String.join(",", discovery.idTokenSigningAlgorithms()) : null,
                discovery != null ? discovery.endSessionEndpoint() : null, config.logoutAtProvider());
    }

    /**
     * level/algo (see GlobalEncryptCipher) are stored alongside the ciphertext for SQL-queryable
     * auditing, same as add().
     */
    public void update(String realmId, OidcProviderConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "UPDATE confOidcProvider SET displayName = ?, clientId = ?, clientSecret = ?, clientSecretLevel = ?, "
                + "clientSecretAlgo = ?, authorizationEndpoint = ?, tokenEndpoint = ?, jwksUri = ?, issuer = ?, scopes = ?, userinfoEndpoint = ?, requireEmailVerified = ?, prompt = ?, "
                + "tokenEndpointAuthMethod = ?, idTokenSigningAlgs = ?, endSessionEndpoint = ?, logoutAtProvider = ? "
                + "WHERE realmId = ? AND providerId = ?";
        if (config.clientSecret() == null
                && find(realmId, config.providerId()).filter(Stored::secretUnavailable).isPresent()) {
            // Read as none for now: written back, it would be erased.
            throw GlobalEncryptCipher.unavailable("The client secret of provider " + config.providerId());
        }
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, config.clientSecret(), secretLevel, secretAlgo);
        OidcDiscovery discovery = config.discovery();
        executeUpdate(dbManager, sql, "Error updating the OIDC provider: " + config.providerId(),
                config.displayName(), config.clientId(), encryptedSecret,
                encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.authorizationEndpoint(), config.tokenEndpoint(), config.jwksUri(), config.issuer(),
                serializeScopes(config.scopes()), config.userinfoEndpoint(), config.requireEmailVerified(), storedPrompt(config),
                discovery != null ? discovery.tokenEndpointAuthMethod() : null,
                discovery != null ? String.join(",", discovery.idTokenSigningAlgorithms()) : null,
                discovery != null ? discovery.endSessionEndpoint() : null, config.logoutAtProvider(),
                realmId, config.providerId());
    }

    /**
     * Stores what discovery said beyond the endpoints, and nothing else: the client secret and its
     * vault key are left as they are.
     */
    public void updateDiscovery(String realmId, String providerId, OidcDiscovery discovery) {
        String sql = "UPDATE confOidcProvider SET tokenEndpointAuthMethod = ?, idTokenSigningAlgs = ?, "
                + "endSessionEndpoint = ? WHERE realmId = ? AND providerId = ?";
        executeUpdate(dbManager, sql, "Error saving the discovery of the OIDC provider: " + providerId,
                discovery.tokenEndpointAuthMethod(), String.join(",", discovery.idTokenSigningAlgorithms()),
                discovery.endSessionEndpoint(), realmId, providerId);
    }

    /**
     * The encrypted clientSecret is read first — the reference to its key lives only inside it —
     * then the row goes, then the key in the vault: a failure between the two leaves an orphan key,
     * which VaultOrphanSweep removes, never a row naming a key that is gone.
     */
    public void remove(String realmId, String providerId) {
        String selectSecretSql = "SELECT clientSecret FROM confOidcProvider WHERE realmId = ? AND providerId = ?";
        Optional<String> rawSecret = querySingle(dbManager, selectSecretSql, rs -> rs.getString("clientSecret"),
                realmId, providerId);

        String deleteSql = "DELETE FROM confOidcProvider WHERE realmId = ? AND providerId = ?";
        executeUpdate(dbManager, deleteSql, "Error deleting the OIDC provider: " + providerId,
                realmId, providerId);
        rawSecret.ifPresent(secret -> GlobalEncryptCipher.deleteVaultEntry(vault, secret));
    }

    /**
     * A provider as stored, and whether the vault lost its client secret, or cannot open it for now
     * (read as null in both cases).
     */
    public record Stored(OidcProviderConfig config, boolean secretLost, boolean secretUnavailable) {

        /** Whether it may sign somebody in. */
        public boolean usable() {
            return !secretLost && !secretUnavailable;
        }
    }

    private static final String COLUMNS = "SELECT providerId, displayName, clientId, clientSecret, authorizationEndpoint, "
            + "tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt, "
            + "tokenEndpointAuthMethod, idTokenSigningAlgs, endSessionEndpoint, logoutAtProvider FROM confOidcProvider";

    public Optional<OidcProviderConfig> get(String realmId, String providerId) {
        return find(realmId, providerId).map(Stored::config);
    }

    /** One provider with the state of its secret, read once. */
    public Optional<Stored> find(String realmId, String providerId) {
        return querySingle(dbManager, COLUMNS + " WHERE realmId = ? AND providerId = ?", this::mapRow, realmId,
                providerId);
    }

    /**
     * All providers registered for this realm — used by login/admin screens to list them (see
     * Oidc#listOidcProviders).
     */
    public List<OidcProviderConfig> getAllForRealm(String realmId) {
        return listForRealm(realmId).stream().map(Stored::config).toList();
    }

    /** This realm's providers with the state of each secret, read once (one query). */
    public List<Stored> listForRealm(String realmId) {
        return queryList(dbManager, COLUMNS + " WHERE realmId = ?", this::mapRow, realmId);
    }

    /**
     * This realm's providers whose client secret the vault lost: still listed, so an administrator
     * can enter it again, but none of them signs anybody in (ApiSupport#requireOidcProvider).
     */
    public Set<String> lostSecrets(String realmId) {
        return listForRealm(realmId).stream().filter(Stored::secretLost).map(stored -> stored.config().providerId())
                .collect(Collectors.toSet());
    }

    private Stored mapRow(ResultSet rs) throws SQLException {
        // A secret the vault lost reads as none here, so one lost secret never takes the realm's
        // other providers down with it; that it may not be used is carried beside it.
        GlobalEncryptCipher.Read secret = GlobalEncryptCipher.read(vault, rs.getString("clientSecret"));
        String decryptedSecret = secret.value();
        return new Stored(new OidcProviderConfig(
                rs.getString("providerId"), rs.getString("displayName"), rs.getString("clientId"), decryptedSecret,
                rs.getString("authorizationEndpoint"), rs.getString("tokenEndpoint"), rs.getString("jwksUri"),
                rs.getString("issuer"), parseScopes(rs.getString("scopes")), rs.getString("userinfoEndpoint"),
                rs.getBoolean("requireEmailVerified"), OidcPrompt.fromStoredName(rs.getString("prompt")),
                null, null, null, storedDiscovery(rs), rs.getBoolean("logoutAtProvider")),
                secret.state() == SecretState.LOST, secret.state() == SecretState.UNAVAILABLE);
    }

    /** Null for a provider registered before these columns: it is discovered again at first use. */
    private static OidcDiscovery storedDiscovery(ResultSet rs) throws SQLException {
        String method = rs.getString("tokenEndpointAuthMethod");
        if (method == null) {
            return null;
        }
        return new OidcDiscovery(method, parseScopes(rs.getString("idTokenSigningAlgs")),
                rs.getString("endSessionEndpoint"));
    }

    /**
     * DEFAULT is stored as NULL — what every provider registered before the column existed holds.
     */
    private static String storedPrompt(OidcProviderConfig config) {
        return config.prompt() == OidcPrompt.DEFAULT ? null : config.prompt().name();
    }

    private static String serializeScopes(List<String> scopes) {
        return (scopes == null || scopes.isEmpty()) ? "" : String.join(",", scopes);
    }

    private static List<String> parseScopes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return List.of(raw.split(","));
    }
}
