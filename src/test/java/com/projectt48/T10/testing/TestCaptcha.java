package com.projectt48.T10.testing;

import com.projectt48.T10.db.CaptchaConfigDataBase;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.T10.spi.CaptchaComponent;

import java.util.Optional;

/**
 * The captcha component of T10's own tests, found through ServiceLoader like T10-vaadin's: the
 * captcha rules apply, on the same table, without drawing anything.
 */
public final class TestCaptcha implements CaptchaComponent {

    /** The key a realm whose secret was lost is protected with — fixed, these are tests. */
    public static final String STAND_IN_KEY = "Test-stand-in-ALTCHA-key-0123456789-abcdefghij";

    @Override
    public Rules open(DbManager configuration, DbManager vault) {
        CaptchaConfigDataBase table = new CaptchaConfigDataBase(configuration, vault);
        return new Rules() {
            @Override
            public AppConfig effective(AppConfig config) {
                return table.get(config.getRealmId())
                        .map(stored -> stored.secretLost()
                                ? config.withCaptcha(CaptchaProvider.ALTCHA, null, STAND_IN_KEY)
                                : config.withCaptcha(stored.provider(), stored.siteKey(), stored.secretKey()))
                        .orElse(config);
            }

            @Override
            public Optional<CaptchaConfig> stored(String realmId) {
                return table.get(realmId);
            }

            @Override
            public void store(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
                CaptchaConfig config = new CaptchaConfig(realmId, provider, siteKey, secretKey);
                if (table.get(realmId).isPresent()) {
                    table.update(config, GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
                } else {
                    table.add(config, GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
                }
            }

            @Override
            public void reset(String realmId) {
                table.remove(realmId);
            }
        };
    }
}
