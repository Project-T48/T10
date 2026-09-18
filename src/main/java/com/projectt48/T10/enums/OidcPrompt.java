package com.projectt48.T10.enums;

/**
 * What an OIDC provider is asked to do when T10 sends a visitor to it: the OpenID Connect
 * {@code prompt} parameter, chosen per provider (see OidcProviderConfig).
 * <p>
 * Without one, a provider that still holds a session of its own signs the visitor straight back in
 * with the same account, without showing anything. That is ordinary single sign-on, and it is why
 * logging out of T10 and in again through the provider seemed to reuse the account.
 * <p>
 * labelKey is a translation key (see Prefs#translate), not a display string.
 */
public enum OidcPrompt {

    /** No prompt sent: the provider's own session decides — the usual single sign-on. */
    DEFAULT(null, "T10OidcPromptDefault"),
    /** {@code prompt=login}: the provider asks for the credentials again, whatever session it holds. */
    LOGIN("login", "T10OidcPromptLogin"),
    /** {@code prompt=select_account}: the provider offers to choose the account; not all support it. */
    SELECT_ACCOUNT("select_account", "T10OidcPromptSelectAccount"),
    /** {@code prompt=consent}: the provider asks again for consent to share the account. */
    CONSENT("consent", "T10OidcPromptConsent");

    private final String parameter;
    private final String labelKey;

    OidcPrompt(String parameter, String labelKey) {
        this.parameter = parameter;
        this.labelKey = labelKey;
    }

    /** The value of the {@code prompt} parameter, or null when none is sent. */
    public String getParameter() {
        return parameter;
    }

    public String getLabelKey() {
        return labelKey;
    }

    /** The constant stored under this name — DEFAULT for null, or for a name this version does not know. */
    public static OidcPrompt fromStoredName(String name) {
        if (name == null) {
            return DEFAULT;
        }
        for (OidcPrompt prompt : values()) {
            if (prompt.name().equals(name)) {
                return prompt;
            }
        }
        return DEFAULT;
    }
}
