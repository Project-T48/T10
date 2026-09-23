-- Vaults: secrets kept apart from the rows that use them.
-- Every table here lives in the T10 account database (see V1): the separation is by table, so a row
-- read alone reveals nothing. Always delete the vault entry before the row that names it.

-- confEncryptKeyVault — encryption keys, one per encrypted value (TOTP secret, OIDC client secret,
-- captcha secret); the encrypted value stays in its own row.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confEncryptKeyVault (
    idTransaction VARCHAR(180) PRIMARY KEY,
    keySymmetric VARCHAR(500) NOT NULL
);

-- confHashValueVault — hashes (passwords, rescue keys, device tokens), referenced by idHash.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confHashValueVault (
    idHash VARCHAR(100) PRIMARY KEY,
    hashData VARCHAR(500) NOT NULL
);

-- confHashParameterVault — how each hash was made (salt, algorithm, level), so the level can be
-- raised without invalidating existing hashes, and how often it was checked since its last rehash.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confHashParameterVault (
    idHash VARCHAR(100) PRIMARY KEY,
    parametersJson VARCHAR(1000) NOT NULL,
    verifyCount BIGINT NOT NULL DEFAULT 0
);
