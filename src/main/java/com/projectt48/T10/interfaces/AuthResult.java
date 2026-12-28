package com.projectt48.T10.interfaces;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.enums.HandOffStep;

public sealed interface AuthResult {

    /**
     * Successful authentication (direct email/password, or OTP validated after AwaitingOtp), with
     * nothing owed: the account may be used at once. Anything owed gives {@link ArrivalRequired}
     * instead, never this.
     */
    record Success(String idUser, String deviceToken) implements AuthResult {

        /** Without the device's token: what is logged is read by others. */
        @Override
        public String toString() {
            return "Success[idUser=" + idUser + "]";
        }
    }

    /**
     * The account is who it says, but its login left something owed before it may be used: a
     * password to replace, rescue keys to note or another order to collect, a registration step to
     * answer. The session is signed in yet <em>not</em> authenticated — no door of the application
     * lets it through (Auth#isAuthenticated says no, ServletSecurityFilter refuses it) — until T10's
     * arrival pages are gone through (Arrival). Never grounds for issuing a token of the
     * application's own: that is what this result exists to prevent.
     *
     * @param step the first thing owed, the way a client without a browser is told of it
     * @param deviceToken as in {@link Success}: the device is recognised next time, whatever is owed
     */
    record ArrivalRequired(String idUser, HandOffStep step, String deviceToken) implements AuthResult {

        /** Without the device's token: what is logged is read by others. */
        @Override
        public String toString() {
            return "ArrivalRequired[idUser=" + idUser + ", step=" + step + "]";
        }
    }

    /**
     * Email/password valid, but OTP must be verified before the session counts as authenticated.
     */
    record AwaitingOtp(String idUser) implements AuthResult {
    }

    /** Too many recent attempts (see BruteForceGuard/IpRateLimiter): retry after this delay. */
    record Locked(long retryAfterSeconds) implements AuthResult {
    }

    /** Account is blocked (see UserBlockService). */
    record Blocked(long unblockAtEpochMs) implements AuthResult {
    }

    /** Invalid email/password (or OTP code). */
    record InvalidCredentials() implements AuthResult {
    }

    /**
     * No account yet: a registration on this address waits for its validation — by the owner of the
     * identity, or by the realm.
     */
    record AwaitingValidation() implements AuthResult {
    }

    /**
     * An identity provider signed in somebody whose address has an account on this realm, without
     * saying it verified that address: the account is not opened, its holder links the provider
     * from Mon compte, password in hand (see Oidc#startLinking).
     */
    record LinkRequired() implements AuthResult {
    }

    /** Login is disabled on this realm (AppConfig.isLoginAllowed() == false). */
    record LoginDisabled() implements AuthResult {
    }

    /**
     * This realm puts a captcha in front of its login, and the HTTP request calling has not solved
     * it (see com.projectt48.T10.security.CaptchaGuard).
     */
    record CaptchaRequired() implements AuthResult {
    }

    /**
     * The whole installation has been switched off by its operator — see
     * {@link com.projectt48.T10.security.KillSwitch}.
     */
    record SystemDisabled() implements AuthResult {
    }
}
