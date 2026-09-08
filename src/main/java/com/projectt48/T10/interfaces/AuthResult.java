package com.projectt48.T10.interfaces;

import com.projectt48.T10.api.Auth;

public sealed interface AuthResult {

    /**
     * Successful authentication (direct email/password, or OTP validated after AwaitingOtp).
     * deviceToken is the freshly rotated device-recognition token to hand back to the caller
     * (see DeviceTokenService) — null for loginWithPasskey()/handleOidcCallback(), which don't
     * participate in device recognition.
     */
    record Success(String idUser, String deviceToken) implements AuthResult {
    }

    /**
     * Email/password valid, but OTP must be verified before the session counts as
     * authenticated. Call
     * {@link Auth#verifyOtp(String, String, String, String, com.vaadin.flow.server.VaadinSession)} next.
     */
    record AwaitingOtp(String idUser) implements AuthResult {
    }

    /** Too many recent attempts (see BruteForceGuard/IpRateLimiter): retry after this delay. */
    record Locked(long retryAfterSeconds) implements AuthResult {
    }

    /** Account is blocked (see UserBlockService). unblockAtEpochMs == -1 means permanent. */
    record Blocked(long unblockAtEpochMs) implements AuthResult {
    }

    /**
     * Invalid email/password (or OTP code). Deliberately vague: doesn't distinguish "unknown
     * email" from "wrong password" to avoid account enumeration at the public API.
     */
    record InvalidCredentials() implements AuthResult {
    }

    /** Login is disabled on this realm (AppConfig.isLoginAllowed() == false). */
    record LoginDisabled() implements AuthResult {
    }

    /**
     * The whole installation has been switched off by its operator — see
     * {@link com.projectt48.T10.security.KillSwitch}. Distinct from {@link LoginDisabled}, which
     * is one realm's own configuration: this one means no realm will authenticate anybody until
     * the JVM flag is removed and the process restarted.
     * <p>
     * Carries no reason on purpose. The operator's reason names the flaw being waited out (a CVE,
     * a component); it belongs in the log and on the admin dashboard, not in a message handed to
     * whoever loads the login page.
     */
    record SystemDisabled() implements AuthResult {
    }
}
