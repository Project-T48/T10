-- Persistent, admin-editable CAPTCHA override, one row per realmId (confCaptchaConfig) — lets
-- an admin change a realm's captcha provider/keys at runtime, taking precedence over the
-- realm's static AppConfig#withCaptcha() value (see AppContext#resolveCaptchaConfig, which
-- merges this on top when present). captchaSecretKey is encrypted at rest via
-- GlobalEncryptCipher, same treatment as confUserRealm.twoFactorSecret / confOidcProvider.clientSecret.
CREATE TABLE IF NOT EXISTS confCaptchaConfig (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    captchaProvider VARCHAR(20) NOT NULL,
    captchaSiteKey VARCHAR(500),
    captchaSecretKey VARCHAR(2000),
    captchaSecretKeyLevel VARCHAR(20),
    captchaSecretKeyAlgo VARCHAR(20),
    CONSTRAINT uk_captchaconfig_realm UNIQUE (realmId)
);
