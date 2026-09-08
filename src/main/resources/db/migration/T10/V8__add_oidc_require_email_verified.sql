-- Per-provider policy: whether a missing email_verified claim (as opposed to one explicitly
-- false) blocks login. Some conformant OIDC providers simply never emit this optional claim —
-- strict (default, TRUE) rejects those; an admin who explicitly trusts a given provider can flip
-- this to FALSE to accept an unverified-but-present email from it (see T10Api#handleOidcCallback).
ALTER TABLE confOidcProvider ADD COLUMN IF NOT EXISTS requireEmailVerified BOOLEAN NOT NULL DEFAULT TRUE;
