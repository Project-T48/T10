-- Credentials an account proves itself with, besides its password.
-- Every table here lives in the T10 account database (see V1).

-- userKey — rescue keys: one-time keys spent on decisions an account takes about itself.
-- valueKey is a reference to the hash (confHashValueVault), never the key.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS userKey (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    idKey VARCHAR(100) NOT NULL,
    valueKey VARCHAR(255) NOT NULL,
    CONSTRAINT uk_userkey_idkey UNIQUE (idKey)
);
CREATE INDEX IF NOT EXISTS idx_userKey_idUser ON userKey(idUser);

-- userWebAuthnCredential — passkeys registered by an account on a realm. A passkey is revoked, not
-- deleted: the authenticator keeps its key, T10 stops trusting it, and revokedAt says since when.
-- Only an erasure of the account removes the rows.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS userWebAuthnCredential (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    credentialId VARCHAR(500) NOT NULL,
    label VARCHAR(255),
    credentialJson VARCHAR(8000) NOT NULL,
    createdAtEpochMs BIGINT NOT NULL,
    revokedAt BIGINT,
    CONSTRAINT uk_webauthn_credential_id UNIQUE (credentialId)
);
CREATE INDEX IF NOT EXISTS idx_webauthn_idUser_idRealm ON userWebAuthnCredential(idUser, idRealm);

-- userDeviceToken — recognised devices, which relax rate limiting; tokenHash is a vault reference.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS userDeviceToken (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    tokenHash VARCHAR(255) NOT NULL,
    createdAt BIGINT NOT NULL,
    lastUsedAt BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_deviceToken_idUser_idRealm ON userDeviceToken(idUser, idRealm);

-- userApiToken — Bearer tokens for programs: a public id, the hash of the secret, and a role scope.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS userApiToken (
    id ${idColumnDefinition},
    publicId VARCHAR(100) NOT NULL,
    secretHash VARCHAR(255) NOT NULL,
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    label VARCHAR(200),
    roles VARCHAR(255),
    createdAt BIGINT NOT NULL,
    lastUsedAt BIGINT,
    expiresAt BIGINT,
    revokedAt BIGINT,
    CONSTRAINT uk_apitoken_publicid UNIQUE (publicId)
);
CREATE INDEX IF NOT EXISTS idx_apiToken_idUser_idRealm ON userApiToken(idUser, idRealm);
