-- Identities, their accounts on each realm, and what restricts them.
--
-- Every table in this migration tree lives in the T10 account database: the embedded H2 database
-- in T10's data directory, or the DataSource the application supplies (H2 or PostgreSQL).
-- Dialect-agnostic SQL; ${idColumnDefinition} is the auto-increment primary key of the target.

-- confUser — one row per identity: the idUser every account of that person shares, and its address.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confUser (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    CONSTRAINT uk_user_iduser UNIQUE (idUser),
    CONSTRAINT uk_user_email UNIQUE (email)
);

-- confUserRealm — one row per account: an identity on a realm, with its username, a reference to
-- its password hash (confHashValueVault) and its encrypted second-factor secret, if any.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confUserRealm (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    username VARCHAR(255) NOT NULL,
    password VARCHAR(255) NOT NULL,
    twoFactorSecret VARCHAR(2000),
    twoFactorSecretLevel VARCHAR(20),
    twoFactorSecretAlgo VARCHAR(20),
    CONSTRAINT uk_realm_iduser UNIQUE (realmId, idUser),
    CONSTRAINT uk_realm_username UNIQUE (realmId, username)
);

-- confUserRole — the roles an account holds on a realm, as one list per account.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confUserRole (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    idRealm VARCHAR(255) NOT NULL,
    listRole VARCHAR(255) NOT NULL,
    CONSTRAINT uk_role_realm_user UNIQUE (idUser, idRealm)
);

-- confUserSetting — per-identity preferences (theme, language), shared by all its realms.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confUserSetting (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    settingKey VARCHAR(255) NOT NULL,
    settingValue VARCHAR(255),
    CONSTRAINT uk_realm_user_key UNIQUE (idUser, settingKey)
);

-- userBlock — blocks set by an administrator: on one realm, or on every realm when idRealm is null.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS userBlock (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100),
    idUserOrderBlock VARCHAR(100) NOT NULL,
    timestampStart BIGINT NOT NULL,
    timestampEnd BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_userBlock_idUser ON userBlock(idUser);
