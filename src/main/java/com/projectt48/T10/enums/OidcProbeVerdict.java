package com.projectt48.T10.enums;

/** What a real sign-in would have done with what the provider answered (Oidc#handleOidcProbe). */
public enum OidcProbeVerdict {

    WOULD_SIGN_IN("T10OidcVerdictWouldSignIn"),
    /** Nothing under the names the address is looked up by. */
    NO_ADDRESS("T10OidcVerdictNoAddress"),
    ADDRESS_NOT_VERIFIED("T10OidcVerdictNotVerified"),
    /** The return does not belong to the request that left from here. */
    STATE_MISMATCH("T10OidcVerdictState"),
    /** Removed, or its secret lost, between the launch and the return. */
    PROVIDER_GONE("T10OidcVerdictGone"),
    TOKEN_REFUSED("T10OidcVerdictToken"),
    EXCHANGE_FAILED("T10OidcVerdictExchange");

    private final String labelKey;

    OidcProbeVerdict(String labelKey) {
        this.labelKey = labelKey;
    }

    /** Translation key of the sentence. */
    public String getLabelKey() {
        return labelKey;
    }
}
