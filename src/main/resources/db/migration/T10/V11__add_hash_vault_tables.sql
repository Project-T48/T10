-- GlobalEncryptCore 3.0: password/secret hashing now returns a hashOutput split into
-- (idHash, hashData, salt, algorithm-specific params, level, typeHash) instead of one
-- self-describing string — verifyHashModel needs the full model, not just level+typeHash
-- alongside a hash string (parameterVerifyHash was removed). Mirrors GlobalEncryptCipher's
-- physical key/ciphertext separation (see EncryptKeyVaultDataBase): confHashValueVault holds
-- only the derived bytes, confHashParameterVault holds everything needed to reproduce the
-- derivation, both keyed by idHash — a leak of either table alone is insufficient. See
-- PasswordHasher/HashVaultDataBase.
--
-- Callers (confUserRealm.password, userKey.valueKey, userDeviceToken.tokenHash) now store only
-- the opaque idHash — their own *Level/*TypeHash columns move into confHashParameterVault and
-- are dropped here. Any hash stored before this migration is unreadable afterward (format
-- changed, not just relocated) — acceptable pre-v1, not a supported upgrade path.
CREATE TABLE IF NOT EXISTS confHashValueVault (
    idHash VARCHAR(100) PRIMARY KEY,
    hashData VARCHAR(500) NOT NULL
);

CREATE TABLE IF NOT EXISTS confHashParameterVault (
    idHash VARCHAR(100) PRIMARY KEY,
    -- salt/level/typeHash/algoParams (see HashParameters) as one JSON document via
    -- dataSerialiserUnity — same discipline as GlobalEncryptCipher's blob.
    parametersJson VARCHAR(1000) NOT NULL,
    -- Verifications since the last rehash (see PasswordHasher#REHASH_EVERY_N_VERIFICATIONS) —
    -- every Nth successful verify rehashes this entry in place (fresh salt/derivation, same
    -- idHash) and resets this counter to 0.
    verifyCount BIGINT NOT NULL DEFAULT 0
);

ALTER TABLE confUserRealm DROP COLUMN IF EXISTS passwordLevel;
ALTER TABLE confUserRealm DROP COLUMN IF EXISTS passwordTypeHash;
ALTER TABLE userKey DROP COLUMN IF EXISTS valueKeyLevel;
ALTER TABLE userKey DROP COLUMN IF EXISTS valueKeyTypeHash;
ALTER TABLE userDeviceToken DROP COLUMN IF EXISTS tokenHashLevel;
ALTER TABLE userDeviceToken DROP COLUMN IF EXISTS tokenHashTypeHash;
