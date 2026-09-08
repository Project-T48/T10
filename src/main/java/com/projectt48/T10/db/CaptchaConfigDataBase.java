package com.projectt48.T10.db;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Persistent, admin-editable CAPTCHA override, one row per realmId — lets an admin change a
 * realm's captcha provider/keys at runtime without redeploying the host's static
 * AppConfig#withCaptcha() value (see AppContext#resolveCaptchaConfig, which merges this on top
 * when present). captchaSecretKey is encrypted at rest via GlobalEncryptCipher, same treatment
 * as confUserRealm.twoFactorSecret / confOidcProvider.clientSecret.
 */
public class CaptchaConfigDataBase {

    private final AccountDbManager dbManager;

    public CaptchaConfigDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    public void add(CaptchaConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "INSERT INTO confCaptchaConfig (realmId, captchaProvider, captchaSiteKey, captchaSecretKey, "
                + "captchaSecretKeyLevel, captchaSecretKeyAlgo) VALUES (?, ?, ?, ?, ?, ?)";
        String encryptedSecret = GlobalEncryptCipher.encrypt(dbManager, config.secretKey(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Erreur lors de l'enregistrement de la config captcha pour le realm : " + config.realmId(),
                config.realmId(), config.provider().name(), config.siteKey(),
                encryptedSecret, encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null);
    }

    /**
     * level/algo (see GlobalEncryptCipher) are stored alongside the ciphertext for SQL-queryable
     * auditing, same as add(). ATTENTION storeKey: this re-encrypts unconditionally, orphaning
     * the previous vault entry (if any) — same accepted behavior as OidcProviderDataBase#update /
     * UserDataBase#updateTwoFactorSecret.
     */
    public void update(CaptchaConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "UPDATE confCaptchaConfig SET captchaProvider = ?, captchaSiteKey = ?, captchaSecretKey = ?, "
                + "captchaSecretKeyLevel = ?, captchaSecretKeyAlgo = ? WHERE realmId = ?";
        String encryptedSecret = GlobalEncryptCipher.encrypt(dbManager, config.secretKey(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Erreur lors de la mise à jour de la config captcha pour le realm : " + config.realmId(),
                config.provider().name(), config.siteKey(), encryptedSecret,
                encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.realmId());
    }

    /**
     * ATTENTION storeKey: the raw encrypted secret is read and its vault entry deleted via
     * GlobalEncryptCipher.deleteVaultEntry() BEFORE the row itself is deleted — same ordering
     * requirement as OidcProviderDataBase#remove / UserDataBase#deleteRealmLink.
     */
    public void remove(String realmId) {
        String selectSecretSql = "SELECT captchaSecretKey FROM confCaptchaConfig WHERE realmId = ?";
        querySingle(dbManager, selectSecretSql, rs -> rs.getString("captchaSecretKey"), realmId)
                .ifPresent(rawSecret -> GlobalEncryptCipher.deleteVaultEntry(dbManager, rawSecret));

        String deleteSql = "DELETE FROM confCaptchaConfig WHERE realmId = ?";
        executeUpdateQuiet(dbManager, deleteSql, "Erreur lors de la suppression de la config captcha pour le realm : " + realmId, realmId);
    }

    public Optional<CaptchaConfig> get(String realmId) {
        String sql = "SELECT realmId, captchaProvider, captchaSiteKey, captchaSecretKey FROM confCaptchaConfig WHERE realmId = ?";
        return querySingle(dbManager, sql, this::mapRow, realmId);
    }

    /**
     * All persisted overrides — used by AppContext#resolveCaptchaConfig's allRealm=true fallback
     * scan (first realm with TURNSTILE, then first with ALTCHA).
     */
    public List<CaptchaConfig> getAll() {
        String sql = "SELECT realmId, captchaProvider, captchaSiteKey, captchaSecretKey FROM confCaptchaConfig";
        return queryList(dbManager, sql, this::mapRow);
    }

    private CaptchaConfig mapRow(ResultSet rs) throws SQLException {
        String decryptedSecret = GlobalEncryptCipher.decrypt(dbManager, rs.getString("captchaSecretKey"));
        return new CaptchaConfig(rs.getString("realmId"), CaptchaProvider.valueOf(rs.getString("captchaProvider")),
                rs.getString("captchaSiteKey"), decryptedSecret);
    }
}
