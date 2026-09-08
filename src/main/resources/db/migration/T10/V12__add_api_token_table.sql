-- Opaque API tokens for machine clients (see ApiTokenService).
--
-- The token handed to the caller is "t10_<publicId>_<secret>". publicId is stored in the clear and
-- uniquely indexed; only the secret is hashed (PasswordHasher, same vault as passwords and rescue
-- keys). That split is the whole point: verification is one indexed lookup plus one hash
-- comparison, whatever the number of tokens. Storing only a hash — as userDeviceToken does — would
-- force a scan of every row of the bearer with a PBKDF2 derivation each, on every request.
--
-- roles is a subset of the bearer's own roles, chosen at creation. A token can do LESS than its
-- owner, never more: the roles recorded here are intersected with the account's current roles at
-- verification, so revoking someone's ADMIN role also disarms the ADMIN tokens they issued.
--
-- expiresAt and revokedAt are both nullable and both mean "no": null expiresAt is a token without
-- a term, null revokedAt is a token still live. Revocation is a timestamp rather than a deletion
-- so a leaked token's history survives its own revocation.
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
