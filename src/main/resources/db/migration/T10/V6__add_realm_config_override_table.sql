-- SUPERSEDED: this table is no longer written to or read from (see
-- com.projectt48.T10.functions.RealmConfigOverrideStore) — realm config overrides now live in
-- local XML files instead of the database, since they're intrinsic to the realm and must survive
-- the application being pointed at a different database target. Kept here (not dropped) only so
-- Flyway's checksum validation doesn't break on a database that already applied this migration.
--
-- Persistent, admin-editable override for the non-captcha AppConfig values (confRealmConfigOverride),
-- one row per realmId — merged onto the host's static AppConfig at registration time (see
-- AppContext#registerAppConfig/mergeRealmOverride), taking priority over what the host's own
-- startup code passed. realmClass (identity) and captcha (own table, confCaptchaConfig) are
-- intentionally excluded.
CREATE TABLE IF NOT EXISTS confRealmConfigOverride (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    appName VARCHAR(255) NOT NULL,
    darkTheme BOOLEAN NOT NULL,
    allowSelfRegistration BOOLEAN NOT NULL,
    loginDisabled BOOLEAN NOT NULL,
    isDefaultRealm BOOLEAN NOT NULL,
    CONSTRAINT uk_realmconfigoverride_realm UNIQUE (realmId)
);
