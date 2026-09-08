-- Persistent OIDC provider registry (confOidcProvider), replacing AppContext's former
-- in-memory-only Map<String, OidcProviderConfig> (see OidcProviderDataBase/OidcProviderService).
-- clientSecret is encrypted at rest via GlobalEncryptCipher — same treatment as
-- confUserRealm.twoFactorSecret (see V2) — hence the clientSecretLevel/clientSecretAlgo audit
-- columns alongside it.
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
    CONSTRAINT uk_oidcprovider_realm_provider UNIQUE (realmId, providerId)
);
