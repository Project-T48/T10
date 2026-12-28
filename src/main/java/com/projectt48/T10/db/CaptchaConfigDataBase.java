package com.projectt48.T10.db;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.internal.SecretState;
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
 * Persistent, admin-editable CAPTCHA override, one row per realmId — lets an admin change a realm's
 * captcha provider/keys at runtime without redeploying the host's static RealmSettingsSupport#captcha()
 * value (see AppContext#resolveCaptchaConfig, which merges this on top when present).
 */
public class CaptchaConfigDataBase {

    private final DbManager dbManager;
    // The vault: the hashes and encryption keys this table's rows name by opaque id
    private final DbManager vault;

    public CaptchaConfigDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    public void add(CaptchaConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "INSERT INTO confCaptchaConfig (realmId, captchaProvider, captchaSiteKey, captchaSecretKey, "
                + "captchaSecretKeyLevel, captchaSecretKeyAlgo) VALUES (?, ?, ?, ?, ?, ?)";
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, config.secretKey(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Error saving the captcha config for realm: " + config.realmId(),
                config.realmId(), config.provider().name(), config.siteKey(),
                encryptedSecret, encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null);
    }

    /**
     * level/algo (see GlobalEncryptCipher) are stored alongside the ciphertext for SQL-queryable
     * auditing, same as add().
     */
    public void update(CaptchaConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "UPDATE confCaptchaConfig SET captchaProvider = ?, captchaSiteKey = ?, captchaSecretKey = ?, "
                + "captchaSecretKeyLevel = ?, captchaSecretKeyAlgo = ? WHERE realmId = ?";
        if (config.secretKey() == null && get(config.realmId()).filter(CaptchaConfig::secretUnavailable).isPresent()) {
            // Read as none for now: written back, it would be erased.
            throw GlobalEncryptCipher.unavailable("The captcha secret of realm " + config.realmId());
        }
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, config.secretKey(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Error updating the captcha config for realm: " + config.realmId(),
                config.provider().name(), config.siteKey(), encryptedSecret,
                encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null,
                config.realmId());
    }

    /**
     * The encrypted secret is read first — the reference to its key lives only inside it — then the
     * row goes, then the key in the vault: a failure between the two leaves an orphan key, which
     * says nothing by itself and VaultOrphanSweep removes, never a row naming a key that is gone.
     */
    public void remove(String realmId) {
        String selectSecretSql = "SELECT captchaSecretKey FROM confCaptchaConfig WHERE realmId = ?";
        Optional<String> rawSecret = querySingle(dbManager, selectSecretSql, rs -> rs.getString("captchaSecretKey"), realmId);

        String deleteSql = "DELETE FROM confCaptchaConfig WHERE realmId = ?";
        executeUpdate(dbManager, deleteSql, "Error deleting the captcha config for realm: " + realmId, realmId);

        rawSecret.ifPresent(secret -> GlobalEncryptCipher.deleteVaultEntry(vault, secret));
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

    /**
     * A secret the vault lost is read as such, not as an exception: getAll() serves every realm's
     * fallback, and one lost key must not take the others down with it.
     */
    private CaptchaConfig mapRow(ResultSet rs) throws SQLException {
        GlobalEncryptCipher.Read secret = GlobalEncryptCipher.read(vault, rs.getString("captchaSecretKey"));
        return new CaptchaConfig(rs.getString("realmId"), CaptchaProvider.valueOf(rs.getString("captchaProvider")),
                rs.getString("captchaSiteKey"), secret.value(), secret.state() == SecretState.LOST,
                secret.state() == SecretState.UNAVAILABLE);
    }
}
