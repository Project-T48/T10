package com.projectt48.T10.enums;

/** How linking a provider from Mon compte ended (see Oidc#handleOidcLink). */
public enum OidcLinkResult {

    /** The identity now signs in to the account. */
    LINKED("T10OidcLinkDone"),

    /** It already did. */
    ALREADY_LINKED("T10OidcLinkAlready"),

    /** It signs in to another account of this realm, which keeps it. */
    LINKED_ELSEWHERE("T10OidcLinkElsewhere"),

    /** The return could not be verified, or did not come back to the account that asked. */
    FAILED("T10OidcLinkFailed");

    private final String messageKey;

    OidcLinkResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String getMessageKey() {
        return messageKey;
    }

    public boolean succeeded() {
        return this == LINKED || this == ALREADY_LINKED;
    }
}
