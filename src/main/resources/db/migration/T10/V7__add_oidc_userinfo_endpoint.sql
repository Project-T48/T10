-- userinfo_endpoint from the discovery document — needed as a fallback when the provider omits
-- email/email_verified from the ID token itself (common: Keycloak-style providers only expose
-- them via /userinfo unless explicitly configured). Nullable: providers registered before this
-- migration simply have no fallback available, same as if discovery hadn't returned one.
ALTER TABLE confOidcProvider ADD COLUMN IF NOT EXISTS userinfoEndpoint VARCHAR(1000);
