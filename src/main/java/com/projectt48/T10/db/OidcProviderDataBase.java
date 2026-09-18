package com.projectt48.T10.db;

import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Persistent OIDC provider registry, one row per (realmId, providerId) — replaces AppContext's
 * former in-memory-only Map<String, OidcProviderConfig>. clientSecret is encrypted at rest via
 * GlobalEncryptCipher, same treatment as confUserRealm.twoFactorSecret (see UserDataBase):
 * level/algo are chosen per call and stored alongside the ciphertext for SQL-queryable auditing.
 * <p>
 * add/update/remove are literal single-purpose operations (no upsert) — a caller needing
 * idempotent registration across restarts (see AppContext#registerOidcProvider) must check
 * get() first and choose add() or update() itself.
 */
public class OidcProviderDataBase {

    private final AccountDbManager dbManager;

    public OidcProviderDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    public void add(String realmId, OidcProviderConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "INSERT INTO confOidcProvider (realmId, providerId, displayName, clientId, clientSecret, "
                + "clientSecretLevel, clientSecretAlgo, authorizationEndpoint, tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String encryptedSecret = GlobalEncryptCipher.encrypt(dbManager, config.clientSecret(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Erreur lors de l'enregistrement du fournisseur OIDC : " + config.providerId(),
                realmId, config.providerId(), config.displayName(), config.clientId(),
                encryptedSecret, encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.authorizationEndpoint(), config.tokenEndpoint(), config.jwksUri(), config.issuer(),
                serializeScopes(config.scopes()), config.userinfoEndpoint(), config.requireEmailVerified(), storedPrompt(config));
    }

    /**
     * level/algo (see GlobalEncryptCipher) are stored alongside the ciphertext for SQL-queryable
     * auditing, same as add(). ATTENTION storeKey: this re-encrypts clientSecret unconditionally,
     * creating a fresh vault entry each call — the previous vault entry (if any) is orphaned, not
     * deleted, matching UserDataBase#updateTwoFactorSecret's existing behavior for consistency.
     */
    public void update(String realmId, OidcProviderConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "UPDATE confOidcProvider SET displayName = ?, clientId = ?, clientSecret = ?, clientSecretLevel = ?, "
                + "clientSecretAlgo = ?, authorizationEndpoint = ?, tokenEndpoint = ?, jwksUri = ?, issuer = ?, scopes = ?, userinfoEndpoint = ?, requireEmailVerified = ?, prompt = ? "
                + "WHERE realmId = ? AND providerId = ?";
        String encryptedSecret = GlobalEncryptCipher.encrypt(dbManager, config.clientSecret(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Erreur lors de la mise à jour du fournisseur OIDC : " + config.providerId(),
                config.displayName(), config.clientId(), encryptedSecret,
                encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.authorizationEndpoint(), config.tokenEndpoint(), config.jwksUri(), config.issuer(),
                serializeScopes(config.scopes()), config.userinfoEndpoint(), config.requireEmailVerified(), storedPrompt(config), realmId, config.providerId());
    }

    /**
     * ATTENTION storeKey: the raw encrypted clientSecret blob is read and its vault entry
     * deleted via GlobalEncryptCipher.deleteVaultEntry() BEFORE the row itself is deleted —
     * same ordering requirement as UserDataBase#deleteRealmLink and for the same reason
     * (idTransactionCallEncrypt lives only inside the blob, not in the vault).
     */
    public void remove(String realmId, String providerId) {
        String selectSecretSql = "SELECT clientSecret FROM confOidcProvider WHERE realmId = ? AND providerId = ?";
        querySingle(dbManager, selectSecretSql, rs -> rs.getString("clientSecret"), realmId, providerId)
                .ifPresent(rawSecret -> GlobalEncryptCipher.deleteVaultEntry(dbManager, rawSecret));

        String deleteSql = "DELETE FROM confOidcProvider WHERE realmId = ? AND providerId = ?";
        executeUpdate(dbManager, deleteSql, "Erreur lors de la suppression du fournisseur OIDC : " + providerId,
                realmId, providerId);
    }

    public Optional<OidcProviderConfig> get(String realmId, String providerId) {
        String sql = "SELECT providerId, displayName, clientId, clientSecret, authorizationEndpoint, tokenEndpoint, "
                + "jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt FROM confOidcProvider WHERE realmId = ? AND providerId = ?";
        return querySingle(dbManager, sql, this::mapRow, realmId, providerId);
    }

    /**
     * All providers registered for this realm — used by login/admin screens to list them (see
     * Oidc#listOidcProviders).
     */
    public List<OidcProviderConfig> getAllForRealm(String realmId) {
        String sql = "SELECT providerId, displayName, clientId, clientSecret, authorizationEndpoint, tokenEndpoint, "
                + "jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt FROM confOidcProvider WHERE realmId = ?";
        return queryList(dbManager, sql, this::mapRow, realmId);
    }

    private OidcProviderConfig mapRow(ResultSet rs) throws SQLException {
        String decryptedSecret = GlobalEncryptCipher.decrypt(dbManager, rs.getString("clientSecret"));
        return new OidcProviderConfig(
                rs.getString("providerId"), rs.getString("displayName"), rs.getString("clientId"), decryptedSecret,
                rs.getString("authorizationEndpoint"), rs.getString("tokenEndpoint"), rs.getString("jwksUri"),
                rs.getString("issuer"), parseScopes(rs.getString("scopes")), rs.getString("userinfoEndpoint"),
                rs.getBoolean("requireEmailVerified"), OidcPrompt.fromStoredName(rs.getString("prompt")));
    }

    /** DEFAULT is stored as NULL — what every provider registered before the column existed holds. */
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
