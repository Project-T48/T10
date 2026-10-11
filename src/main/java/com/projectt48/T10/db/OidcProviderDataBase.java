package com.projectt48.T10.db;

import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.enums.SecretState;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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
                + "clientSecretLevel, clientSecretAlgo, authorizationEndpoint, tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, config.clientSecret(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Error saving the OIDC provider: " + config.providerId(),
                realmId, config.providerId(), config.displayName(), config.clientId(),
                encryptedSecret, encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.authorizationEndpoint(), config.tokenEndpoint(), config.jwksUri(), config.issuer(),
                serializeScopes(config.scopes()), config.userinfoEndpoint(), config.requireEmailVerified(), storedPrompt(config));
    }

    /**
     * level/algo (see GlobalEncryptCipher) are stored alongside the ciphertext for SQL-queryable
     * auditing, same as add().
     */
    public void update(String realmId, OidcProviderConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "UPDATE confOidcProvider SET displayName = ?, clientId = ?, clientSecret = ?, clientSecretLevel = ?, "
                + "clientSecretAlgo = ?, authorizationEndpoint = ?, tokenEndpoint = ?, jwksUri = ?, issuer = ?, scopes = ?, userinfoEndpoint = ?, requireEmailVerified = ?, prompt = ? "
                + "WHERE realmId = ? AND providerId = ?";
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, config.clientSecret(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Error updating the OIDC provider: " + config.providerId(),
                config.displayName(), config.clientId(), encryptedSecret,
                encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.authorizationEndpoint(), config.tokenEndpoint(), config.jwksUri(), config.issuer(),
                serializeScopes(config.scopes()), config.userinfoEndpoint(), config.requireEmailVerified(), storedPrompt(config), realmId, config.providerId());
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

    /**
     * This realm's providers whose client secret the vault lost: still listed, so an administrator
     * can enter it again, but none of them signs anybody in (ApiSupport#requireOidcProvider).
     */
    public Set<String> lostSecrets(String realmId) {
        List<String[]> rows = queryList(dbManager,
                "SELECT providerId, clientSecret FROM confOidcProvider WHERE realmId = ?",
                rs -> new String[]{rs.getString("providerId"), rs.getString("clientSecret")}, realmId);
        Set<String> lost = new HashSet<>();
        for (String[] row : rows) {
            if (GlobalEncryptCipher.read(vault, row[1]).state() == SecretState.LOST) {
                lost.add(row[0]);
            }
        }
        return lost;
    }

    private OidcProviderConfig mapRow(ResultSet rs) throws SQLException {
        // A secret the vault lost reads as none here, so one lost secret never takes the realm's
        // other providers down with it; that it may not be used is lostSecrets()'s to say.
        String decryptedSecret = GlobalEncryptCipher.read(vault, rs.getString("clientSecret")).value();
        return new OidcProviderConfig(
                rs.getString("providerId"), rs.getString("displayName"), rs.getString("clientId"), decryptedSecret,
                rs.getString("authorizationEndpoint"), rs.getString("tokenEndpoint"), rs.getString("jwksUri"),
                rs.getString("issuer"), parseScopes(rs.getString("scopes")), rs.getString("userinfoEndpoint"),
                rs.getBoolean("requireEmailVerified"), OidcPrompt.fromStoredName(rs.getString("prompt")));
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
