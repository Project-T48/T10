package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * An emergency rotation of a realm's passwords: every password written before this moment has to go.
 * One date rather than a mark on every account, so an account nobody remembers anything about, or
 * one created in the same breath, is answered the same way.
 *
 * @param demandedAt epoch milliseconds
 */
public record PasswordEmergency(long demandedAt) implements Serializable {
}
