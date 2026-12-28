package com.projectt48.T10.internal;

/** What the trial of a database's place found (functions.DbConnectivityTester). */
public enum DbTargetCheck {

    ACCEPTED("T10DbTargetAccepted"),
    HOST("T10DbTargetHost"),
    PORT("T10DbTargetPort"),
    NAME("T10DbTargetName"),
    PARAMETERS("T10DbTargetParameters"),
    /** The driver of this kind of database is not in the application. */
    DRIVER("T10DbTargetDriver"),
    /** The server answers, has no such database, and T10 may not or cannot create it. */
    NOT_FOUND("T10DbTargetNotFound"),
    CREDENTIALS("T10DbTargetCredentials"),
    UNREACHABLE("T10DbTargetUnreachable"),
    FAILED("T10DbTargetFailed");

    private final String labelKey;

    DbTargetCheck(String labelKey) {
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
