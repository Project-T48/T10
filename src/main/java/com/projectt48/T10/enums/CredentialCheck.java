package com.projectt48.T10.enums;

/** What another service said of the identifiers T10 was given for it, before they are kept. */
public enum CredentialCheck {

    ACCEPTED("T10CredentialAccepted"),
    /** Nothing to try: no identifier, or no secret. */
    MISSING("T10CredentialMissing"),
    REFUSED("T10CredentialRefused"),
    UNREACHABLE("T10CredentialUnreachable"),
    /** It answered something T10 does not understand. */
    UNREADABLE("T10CredentialUnreadable");

    private final String labelKey;

    CredentialCheck(String labelKey) {
        this.labelKey = labelKey;
    }

    public boolean isAccepted() {
        return this == ACCEPTED;
    }

    /** Translation key of what to say of it. */
    public String getLabelKey() {
        return labelKey;
    }
}
