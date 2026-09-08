-- T10 initial schema. Dialect-agnostic since ${idColumnDefinition} is a Flyway placeholder
-- (see AccountDbManager#runMigrations) — resolved per DatabaseType at migrate() time, no more
-- separate h2/postgresql migration trees. Mirrors the tables previously created ad hoc by each
-- *DataBase.java repository's createTableIfNotExist(). On an existing database that already has
-- these tables, Flyway baselines at this version instead of re-running it (baselineOnMigrate/
-- baselineVersion("1")).

CREATE TABLE IF NOT EXISTS confUser (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    CONSTRAINT uk_user_iduser UNIQUE (idUser),
    CONSTRAINT uk_user_email UNIQUE (email)
);

CREATE TABLE IF NOT EXISTS confUserRealm (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    username VARCHAR(255) NOT NULL,
    password VARCHAR(255) NOT NULL,
    twoFactorSecret VARCHAR(2000),
    CONSTRAINT uk_realm_iduser UNIQUE (realmId, idUser),
    CONSTRAINT uk_realm_username UNIQUE (realmId, username)
);

CREATE TABLE IF NOT EXISTS confUserRole (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    idRealm VARCHAR(255) NOT NULL,
    listRole VARCHAR(255) NOT NULL,
    CONSTRAINT uk_role_realm_user UNIQUE (idUser, idRealm)
);

CREATE TABLE IF NOT EXISTS confUserSetting (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    settingKey VARCHAR(255) NOT NULL,
    settingValue VARCHAR(255),
    CONSTRAINT uk_realm_user_key UNIQUE (idUser, settingKey)
);

CREATE TABLE IF NOT EXISTS userKey (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    idKey VARCHAR(100) NOT NULL,
    valueKey VARCHAR(255) NOT NULL,
    CONSTRAINT uk_userkey_idkey UNIQUE (idKey)
);
CREATE INDEX IF NOT EXISTS idx_userKey_idUser ON userKey(idUser);

CREATE TABLE IF NOT EXISTS userWebAuthnCredential (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    credentialId VARCHAR(500) NOT NULL,
    label VARCHAR(255),
    credentialJson VARCHAR(8000) NOT NULL,
    createdAtEpochMs BIGINT NOT NULL,
    CONSTRAINT uk_webauthn_credential_id UNIQUE (credentialId)
);
CREATE INDEX IF NOT EXISTS idx_webauthn_idUser_idRealm ON userWebAuthnCredential(idUser, idRealm);

CREATE TABLE IF NOT EXISTS confEncryptKeyVault (
    idTransaction VARCHAR(180) PRIMARY KEY,
    keySymmetric VARCHAR(500) NOT NULL
);
