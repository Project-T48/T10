package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * A realm this session signed in to through a provider: what the login page offers to continue
 * with (« Continuer en tant que … »), and what a sign-out at the provider names.
 *
 * @param accountLabel what the provider called the person — the address, else the name — shown to
 * the same browser only
 * @param idToken the ID token of that sign-in, sent as a hint when the provider's session is ended;
 * null once T10's own session is closed
 */
public record OidcSignIn(String realmId, String providerId, String accountLabel, String idToken)
        implements Serializable {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "OidcSignIn[realmId=" + realmId + ", providerId=" + providerId + ", accountLabel=" + accountLabel + ", idToken=" + (idToken == null ? "null" : "******") + "]";
    }

    /** The same, without the token: what a browser keeps after signing out. */
    public OidcSignIn withoutToken() {
        return new OidcSignIn(realmId, providerId, accountLabel, null);
    }
}
