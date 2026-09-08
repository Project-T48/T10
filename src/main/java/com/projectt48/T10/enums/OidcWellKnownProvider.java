package com.projectt48.T10.enums;

/**
 * Issuer URL presets for the generic OIDC connector (see Service/OidcService#discoverProvider) —
 * picking one of these skips typing the issuer by hand. CUSTOM (issuerUrl null) means the caller
 * supplies their own issuer URL, for any OIDC-compliant provider not listed here.
 */
public enum OidcWellKnownProvider {
    GOOGLE("https://accounts.google.com", "Google"),
    MICROSOFT("https://login.microsoftonline.com/common/v2.0", "Microsoft"),
    CUSTOM(null, "Custom");

    private final String issuerUrl;
    private final String displayName;

    OidcWellKnownProvider(String issuerUrl, String displayName) {
        this.issuerUrl = issuerUrl;
        this.displayName = displayName;
    }

    public String getIssuerUrl() {
        return issuerUrl;
    }

    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
