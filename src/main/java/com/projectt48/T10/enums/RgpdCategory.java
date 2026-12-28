package com.projectt48.T10.enums;

import java.util.Set;

/** The categories a GDPR export can be narrowed to (see Rgpd#export). */
public enum RgpdCategory {

    /**
     * Email and whether it was confirmed, username, the provider identities (issuer, subject) that sign in to
     * the account, and the account requests kept for the address.
     */
    IDENTITY("T10RgpdCategoryIdentity"),

    /** How authentication is configured: password hash shape, whether 2FA is on, the passkeys' names and dates. */
    AUTHENTICATION("T10RgpdCategoryAuthentication"),

    /** Roles held on the realm. */
    ROLES("T10RgpdCategoryRoles"),

    /** How many rescue keys remain — a count, never the keys. */
    RESCUE_KEYS("T10RgpdCategoryRescueKeys"),

    /** API tokens: label, scope, and usage dates. */
    API_TOKENS("T10RgpdCategoryApiTokens"),

    /** Where the account is used from: its open connections, recognized devices, and blocks. */
    ACTIVITY("T10RgpdCategoryActivity"),

    /** Theme and language. */
    PREFERENCES("T10RgpdCategoryPreferences");

    private final String labelKey;

    RgpdCategory(String labelKey) {
        this.labelKey = labelKey;
    }

    public String getLabelKey() {
        return labelKey;
    }

    /**
     * Every category — what an unnarrowed export contains, and what the historical
     * {@code Rgpd.export} without a selection still produces.
     */
    public static Set<RgpdCategory> all() {
        return Set.of(values());
    }
}
