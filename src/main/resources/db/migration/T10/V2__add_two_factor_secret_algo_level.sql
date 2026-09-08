-- LEVEL/ALGO used to encrypt confUserRealm.twoFactorSecret via GlobalEncryptCipher, now
-- chosen per call instead of fixed constants. Stored alongside the ciphertext (which already
-- embeds them internally, self-describing for decrypt) so rows can be queried/audited in SQL
-- without deserializing the encrypted blob — e.g. to find rows still on an old algorithm after
-- GlobalEncryptCipher's defaults change, and re-encrypt them.
ALTER TABLE confUserRealm ADD COLUMN IF NOT EXISTS twoFactorSecretLevel VARCHAR(20);
ALTER TABLE confUserRealm ADD COLUMN IF NOT EXISTS twoFactorSecretAlgo VARCHAR(20);
