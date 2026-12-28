package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * What T10 remembers about an account beyond its columns, sealed in confUserRealm.blobAccount: one
 * document, so that remembering something more is a new component here, not a new column. A
 * component a document written before it does not carry reads as its empty value.
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 *
 * @param passwordChangedAt when the password was last written, epoch milliseconds;
 * {@link #UNKNOWN} for an account older than this memory
 * @param passwordChangeDemandedAt when an administrator last demanded a new password, epoch
 * milliseconds, {@link #UNKNOWN} when none did: a password older than that has to go
 * @param confirmedAddress the address this account proved to be its own, by a code sent to it — null
 * when it never did; the identity's address changed since, it proves nothing any more
 * @param knownDevices digests of what the account signed in with, the latest last — null for an account
 * nothing was recorded of yet, whose first one is not news
 * @param secondFactorSetAt when the second factor was last set up, epoch milliseconds, {@link #UNKNOWN}
 * for one older than this memory
 * @param secondFactorDemandedAt when a new second factor was last demanded of this account, epoch
 * milliseconds, {@link #UNKNOWN} when it never was: one set up before that is to be replaced
 */
public record AccountBlob(long passwordChangedAt, long passwordChangeDemandedAt, @Nullable String confirmedAddress,
                          @Nullable List<String> knownDevices, long secondFactorSetAt,
                          long secondFactorDemandedAt) implements Serializable {

    /** A date nothing was recorded for. */
    public static final long UNKNOWN = 0L;

    /** Devices remembered per account and realm; past it, the oldest are forgotten. */
    private static final int MAX_DEVICES = 20;

    /** An account nothing is remembered about yet. */
    public static final AccountBlob EMPTY = new AccountBlob(UNKNOWN, UNKNOWN, null, null, UNKNOWN, UNKNOWN);

    public AccountBlob {
        passwordChangedAt = Math.max(passwordChangedAt, UNKNOWN);
        passwordChangeDemandedAt = Math.max(passwordChangeDemandedAt, UNKNOWN);
        knownDevices = knownDevices == null ? null : List.copyOf(knownDevices);
        secondFactorSetAt = Math.max(secondFactorSetAt, UNKNOWN);
        secondFactorDemandedAt = Math.max(secondFactorDemandedAt, UNKNOWN);
    }

    public boolean knowsPasswordAge() {
        return passwordChangedAt != UNKNOWN;
    }

    public AccountBlob withPasswordChangedAt(long at) {
        return new AccountBlob(at, passwordChangeDemandedAt, confirmedAddress, knownDevices, secondFactorSetAt,
                secondFactorDemandedAt);
    }

    public AccountBlob withPasswordChangeDemandedAt(long at) {
        return new AccountBlob(passwordChangedAt, at, confirmedAddress, knownDevices, secondFactorSetAt,
                secondFactorDemandedAt);
    }

    public AccountBlob withConfirmedAddress(@Nullable String address) {
        return new AccountBlob(passwordChangedAt, passwordChangeDemandedAt, address, knownDevices, secondFactorSetAt,
                secondFactorDemandedAt);
    }

    /** Whether this address is the one the account proved to be its own. */
    public boolean hasConfirmed(@Nullable String address) {
        return address != null && address.equalsIgnoreCase(confirmedAddress);
    }

    public int deviceCount() {
        return knownDevices == null ? 0 : knownDevices.size();
    }

    public boolean knowsDevice(String digest) {
        return knownDevices != null && knownDevices.contains(digest);
    }

    public AccountBlob withDevice(String digest) {
        List<String> devices = new ArrayList<>(knownDevices == null ? List.of() : knownDevices);
        devices.remove(digest);
        devices.add(digest);
        return new AccountBlob(passwordChangedAt, passwordChangeDemandedAt, confirmedAddress,
                devices.subList(Math.max(0, devices.size() - MAX_DEVICES), devices.size()), secondFactorSetAt,
                secondFactorDemandedAt);
    }

    public AccountBlob withSecondFactorSetAt(long at) {
        return new AccountBlob(passwordChangedAt, passwordChangeDemandedAt, confirmedAddress, knownDevices, at,
                secondFactorDemandedAt);
    }

    public AccountBlob withSecondFactorDemandedAt(long at) {
        return new AccountBlob(passwordChangedAt, passwordChangeDemandedAt, confirmedAddress, knownDevices,
                secondFactorSetAt, at);
    }
}
