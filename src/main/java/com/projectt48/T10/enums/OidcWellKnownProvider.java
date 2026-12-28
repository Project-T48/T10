package com.projectt48.T10.enums;

/**
 * Issuer URL presets for the generic OIDC connector (see service/OidcService#discoverProvider) —
 * picking one of these skips typing the issuer by hand.
 */
public enum OidcWellKnownProvider {
    GOOGLE("https://accounts.google.com", "Google"),
    /** Its issuer names the tenant that signs people in: {@link #issuerUrl(String)}. */
    MICROSOFT("https://login.microsoftonline.com/{tenant}/v2.0", "Microsoft"),
    CUSTOM(null, "Custom");

    private static final String TENANT = "{tenant}";

    private final String issuerUrl;
    private final String displayName;

    OidcWellKnownProvider(String issuerUrl, String displayName) {
        this.issuerUrl = issuerUrl;
        this.displayName = displayName;
    }

    /** Whether its issuer depends on the organisation using it (Microsoft Entra). */
    public boolean needsTenant() {
        return issuerUrl != null && issuerUrl.contains(TENANT);
    }

    /**
     * The issuer for this tenant: its identifier (a UUID) — not {@code common}, which signs nobody in
     * under its own name.
     *
     * @throws IllegalArgumentException a tenant that is not one
     */
    public String issuerUrl(String tenant) {
        if (!needsTenant()) {
            return issuerUrl;
        }
        if (tenant == null || !tenant.trim().matches("[A-Za-z0-9.-]{1,100}")) {
            throw new IllegalArgumentException("[T10] Tenant identifier refused for " + displayName + ".");
        }
        return issuerUrl.replace(TENANT, tenant.trim());
    }

    public String getIssuerUrl() {
        return issuerUrl;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
