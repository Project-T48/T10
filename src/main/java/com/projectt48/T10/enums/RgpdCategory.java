package com.projectt48.T10.enums;

import java.util.Set;

/**
 * The categories a GDPR export can be narrowed to (see Rgpd#getDataRGPJ).
 * <p>
 * Selection exists because data minimisation is a GDPR principle in its own right: an export handed
 * to a third party has no reason to carry everything an export a person reads themselves would.
 * <p>
 * <b>What is selected is only half of it.</b> Every export states both the categories it contains
 * and the ones it leaves out — see {@link com.projectt48.T10.records.RGPD}. A partial export that
 * does not say it is partial is worse than no selection at all: it reads exactly like a complete
 * one, and whoever receives it has no way to tell.
 * <p>
 * The account's identity keys (idUser, realmId) are never a category — omitting them would leave a
 * document nobody can attribute to anyone, which serves no purpose here.
 * <p>
 * labelKey is a translation key (see Prefs#translate), not a display string — same convention as
 * DocPage and AdminPageDisplay, so the checkbox list is translated like everything else.
 */
public enum RgpdCategory {

    /** Email and username. */
    IDENTITY("T10RgpdCategoryIdentity"),

    /** How authentication is configured: password hash shape, and whether 2FA is on. Never a secret. */
    AUTHENTICATION("T10RgpdCategoryAuthentication"),

    /** Roles held on the realm. */
    ROLES("T10RgpdCategoryRoles"),

    /** How many rescue keys remain — a count, never the keys. */
    RESCUE_KEYS("T10RgpdCategoryRescueKeys"),

    /** API tokens: label, scope, and usage dates. Never a secret. */
    API_TOKENS("T10RgpdCategoryApiTokens"),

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
     * {@code getDataRGPJ} without a selection still produces.
     */
    public static Set<RgpdCategory> all() {
        return Set.of(values());
    }
}
