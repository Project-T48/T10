-- LEVEL/TYPE_HASH used by PasswordHasher (globalEncrypt hashing, PBKDF2/SCrypt/BCrypt), now
-- chosen per call instead of fixed constants. Stored alongside the hash (self-describing on its
-- own, see PasswordHasher) for SQL-queryable auditing — same rationale as V2 for
-- twoFactorSecret.
ALTER TABLE confUserRealm ADD COLUMN IF NOT EXISTS passwordLevel VARCHAR(20);
ALTER TABLE confUserRealm ADD COLUMN IF NOT EXISTS passwordTypeHash VARCHAR(20);

ALTER TABLE userKey ADD COLUMN IF NOT EXISTS valueKeyLevel VARCHAR(20);
ALTER TABLE userKey ADD COLUMN IF NOT EXISTS valueKeyTypeHash VARCHAR(20);
