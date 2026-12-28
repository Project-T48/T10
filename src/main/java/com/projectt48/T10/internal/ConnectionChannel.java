package com.projectt48.T10.internal;

import jakarta.annotation.Nullable;

import java.io.Serializable;

/**
 * How a session reaches T10 when it is not a browser's — set on the session by the front that holds
 * it (T10-rest) before its login, read when the connection is listed (Mon compte → Connexions).
 *
 * @param name what Connexions shows the connection as ("REST")
 * @param client the client as it described itself — "T10RestCli/1.0 · fr-FR" — or null
 */
public record ConnectionChannel(String name, @Nullable String client) implements Serializable {

    /** The session attribute holding it. */
    public static final String ATTRIBUTE = "T10_CONNECTION_CHANNEL";
}
