-- Header-based device recognition token (relaxes IpRateLimiter only, never skips 2FA).
-- Single-use rotation: verified/consumed tokens are deleted and replaced on every successful
-- login/OTP verification (see DeviceTokenService#verifyAndRotate). Only the PasswordHasher hash
-- is ever stored — the raw token is handed back to the caller once and never persisted.
CREATE TABLE IF NOT EXISTS userDeviceToken (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    tokenHash VARCHAR(255) NOT NULL,
    tokenHashLevel VARCHAR(20),
    tokenHashTypeHash VARCHAR(20),
    createdAt BIGINT NOT NULL,
    lastUsedAt BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_deviceToken_idUser_idRealm ON userDeviceToken(idUser, idRealm);
