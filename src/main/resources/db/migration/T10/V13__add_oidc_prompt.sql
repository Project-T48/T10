-- Per-provider OpenID Connect prompt parameter, as an OidcPrompt name: whether the provider is asked
-- for the credentials again (LOGIN), to let the visitor choose the account (SELECT_ACCOUNT), for
-- consent again (CONSENT), or nothing. NULL means nothing — the provider's own session decides, which
-- is what every provider registered before this migration keeps.
ALTER TABLE confOidcProvider ADD COLUMN IF NOT EXISTS prompt VARCHAR(32);
