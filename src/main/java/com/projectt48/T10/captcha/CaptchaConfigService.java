package com.projectt48.T10.captcha;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.CaptchaConfigDataBase;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.util.List;
import java.util.Optional;

/**
 * Persistent, admin-editable CAPTCHA override registry (confCaptchaConfig) — lets an admin change a
 * realm's captcha provider/keys at runtime, taking precedence over the realm's static
 * AppConfig#withCaptcha() value (see AppContext#resolveCaptchaConfig/setCaptchaConfig).
 */
public class CaptchaConfigService {

    private final CaptchaConfigDataBase captchaConfigRepository;

    public CaptchaConfigService(AccountDbManager dbManager, AccountDbManager vault) {
        this.captchaConfigRepository = new CaptchaConfigDataBase(dbManager, vault);
    }

    /**
     * Upserts realmId's captcha override — updates the existing row if present, inserts otherwise.
     */
    public void setConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
        setConfig(realmId, provider, siteKey, secretKey, GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
    }

    public void setConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey,
                           enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        CaptchaConfig config = new CaptchaConfig(realmId, provider, siteKey, secretKey);
        if (captchaConfigRepository.get(realmId).isPresent()) {
            captchaConfigRepository.update(config, secretLevel, secretAlgo);
        } else {
            captchaConfigRepository.add(config, secretLevel, secretAlgo);
        }
    }

    /**
     * Removes realmId's override — the realm reverts to its static AppConfig#withCaptcha() value.
     */
    public void removeConfig(String realmId) {
        captchaConfigRepository.remove(realmId);
    }

    public Optional<CaptchaConfig> getConfig(String realmId) {
        return captchaConfigRepository.get(realmId);
    }

    public List<CaptchaConfig> getAllConfigs() {
        return captchaConfigRepository.getAll();
    }
}
