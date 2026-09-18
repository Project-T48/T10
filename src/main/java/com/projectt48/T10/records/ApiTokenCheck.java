package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

/**
 * What a presented API token stands for — see {@link com.projectt48.T10.api.Tokens#check}.
 *
 * @param status           usable, the account behind it blocked, or nothing
 * @param info             the token, for VALID (roles already narrowed to the account's current ones) and
 *                         for BLOCKED (to tell which realm it belongs to); null for INVALID, which names
 *                         nothing
 * @param unblockAtEpochMs for BLOCKED, when the block ends — -1 for a block with no end; -1 otherwise
 */
public record ApiTokenCheck(Status status, @Nullable ApiTokenInfo info, long unblockAtEpochMs) {

    public enum Status {
        /** The token is genuine, usable, and its account may use it. */
        VALID,
        /** The account is blocked on the token's realm — told whatever the secret, see Tokens#check. */
        BLOCKED,
        /** Malformed, unknown, revoked, expired, or a wrong secret: one answer for all of them. */
        INVALID
    }

    public static ApiTokenCheck valid(ApiTokenInfo info) {
        return new ApiTokenCheck(Status.VALID, info, -1);
    }

    public static ApiTokenCheck blocked(ApiTokenInfo info, long unblockAtEpochMs) {
        return new ApiTokenCheck(Status.BLOCKED, info, unblockAtEpochMs);
    }

    public static ApiTokenCheck invalid() {
        return new ApiTokenCheck(Status.INVALID, null, -1);
    }
}
