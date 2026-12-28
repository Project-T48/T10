package com.projectt48.T10.exceptions;

/** A realm asked for by a name no realm bears: a slip in the caller's code, never answered with another realm. */
public class UnknownRealmException extends IllegalArgumentException {

    public UnknownRealmException(String realmId) {
        super("[T10] Unknown realm: '" + realmId + "'.");
    }
}
