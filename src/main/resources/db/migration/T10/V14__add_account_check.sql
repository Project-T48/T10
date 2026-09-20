-- Accounts waiting for their validation (see AccountVerifiedService). A registration no longer
-- writes into confUser/confUserRealm straight away: it files a request here, and the account is
-- created only when the request is validated — by the host after its own e-mail confirmation, by
-- an administrator of the realm, or by the owner of the identity the address already belongs to.
--
-- blobAccount holds everything needed to build that account later, as one sealed document (see
-- PendingAccount / SecretCipher#seal). No password in it, ever: the password was hashed at
-- request time exactly as a real account's would be, and the blob carries only the opaque idHash
-- the vault answers to (see PasswordHasher). Emptied — set to NULL — the moment the account is
-- created, so a validated request keeps its trace without keeping anything usable.
--
-- Rows are purged on their realm's retention (AutomaticDeleteVerifiedAccount, see
-- AccountRequestPurge): a request nobody validates disappears with its vault entries.
CREATE TABLE IF NOT EXISTS confAccountBlobVerif (
    id ${idColumnDefinition},
    idRequest VARCHAR(100) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    statusRequest VARCHAR(50) NOT NULL,
    blobAccount VARCHAR(8000),
    createdAt BIGINT NOT NULL,
    lastModif BIGINT,
    CONSTRAINT uk_account_verif_request UNIQUE (idRequest, email)
);
CREATE INDEX IF NOT EXISTS idx_account_verif_email ON confAccountBlobVerif(email);
CREATE INDEX IF NOT EXISTS idx_account_verif_realm_created ON confAccountBlobVerif(realmId, createdAt);
