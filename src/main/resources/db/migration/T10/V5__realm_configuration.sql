-- What administrators change about a realm at runtime, on top of what the application declares.
-- Every table here lives in the T10 account database (see V1).

-- confRealmConfigOverride — realm settings edited from the admin panel, overriding the declared ones.
-- Database: T10 account database.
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

-- confOidcProvider — identity providers declared on a realm. clientSecret is encrypted, its key in
-- confEncryptKeyVault.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confOidcProvider (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    providerId VARCHAR(255) NOT NULL,
    displayName VARCHAR(255),
    clientId VARCHAR(500) NOT NULL,
    clientSecret VARCHAR(2000),
    clientSecretLevel VARCHAR(20),
    clientSecretAlgo VARCHAR(20),
    authorizationEndpoint VARCHAR(1000) NOT NULL,
    tokenEndpoint VARCHAR(1000) NOT NULL,
    jwksUri VARCHAR(1000) NOT NULL,
    issuer VARCHAR(500) NOT NULL,
    scopes VARCHAR(1000),
    userinfoEndpoint VARCHAR(1000),
    requireEmailVerified BOOLEAN NOT NULL DEFAULT TRUE,
    prompt VARCHAR(32),
    CONSTRAINT uk_oidcprovider_realm_provider UNIQUE (realmId, providerId)
);

-- confCaptchaConfig — the captcha a realm uses, set from the admin panel. captchaSecretKey is
-- encrypted, its key in confEncryptKeyVault.
-- Database: T10 account database.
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
