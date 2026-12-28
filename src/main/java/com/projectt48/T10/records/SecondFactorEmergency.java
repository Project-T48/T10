package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * A renewal of a realm's second factors: each one set up before this moment is replaced at the next
 * login that uses it. One date rather than a mark on every account, as PasswordEmergency.
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 *
 * @param demandedAt epoch milliseconds
 */
public record SecondFactorEmergency(long demandedAt) implements Serializable {
}
