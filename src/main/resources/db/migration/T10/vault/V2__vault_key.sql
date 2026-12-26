-- confVaultKey: the keys that seal confEncryptKeyVault.keySymmetric once a key server protects the
-- vault (docs/PLAN-PRISM.md). Each is kept sealed twice, never in clear: by the key server, and by
-- the recovery code shown once. No row: the vault is not protected, its keys are stored as before.
--
-- state: ACTIVE, the one that seals (one at most); RETIRED, one that sealed before it and still opens
-- what has not been sealed again.
CREATE TABLE IF NOT EXISTS confVaultKey (
    keyId VARCHAR(64) PRIMARY KEY,
    state VARCHAR(20) NOT NULL,
    sealedByServer VARCHAR(8000) NOT NULL,
    sealedByCode VARCHAR(1000) NOT NULL,
    createdAt BIGINT NOT NULL,
    stateAt BIGINT NOT NULL,
    sealedAt BIGINT NOT NULL
);
