package com.projectt48.T10.records;

/**
 * A renewal token given to a client without a browser (api.SessionRenewals): shown once, kept by the
 * client in place of a password.
 *
 * @param token the token, "t10r_…": spent at its use, the session it opens is given the next
 * @param renewableUntil until when it may renew, on what its realm allows now, epoch milliseconds
 */
public record RenewalToken(String token, long renewableUntil) {

    @Override
    public String toString() {
        // Never the token itself in a log line.
        return "RenewalToken[renewableUntil=" + renewableUntil + "]";
    }
}
