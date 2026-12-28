package com.projectt48.T10.internal;

import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.util.List;

/**
 * Where an account is used from on one realm, as a GDPR export says it (RgpdCategory#ACTIVITY). Dates are
 * epoch milliseconds.
 *
 * @param connections those this server knows open, and those a client may renew
 * @param recognizedDevices the browsers the account asked to be remembered on
 * @param knownDevices how many devices were told apart, so as to warn of a new one — digests, which name none
 * @param blocks those in force
 */
public record RgpdActivity(List<Connection> connections, List<Device> recognizedDevices, int knownDevices,
                           List<Block> blocks) implements Serializable {

    /** @param browser what the browser or the client said of itself, or null */
    public record Connection(long openedAt, long lastActivityAt, @Nullable String browser, @Nullable String channel)
            implements Serializable {
    }

    public record Device(long rememberedAt, long lastUsedAt) implements Serializable {
    }

    /**
     * @param everyRealm whether it holds on every realm
     * @param until null for one without an end
     */
    public record Block(boolean everyRealm, long since, @Nullable Long until) implements Serializable {
    }
}
