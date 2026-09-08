package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.PublicUserInfo;

import java.util.Set;

/**
 * T10 integration callbacks — let a host project react to module events without modifying
 * T10 itself. Registered via Events.onUserRegistered/onLoginSuccess/onRoleChanged (global,
 * one set of callbacks for the whole app; filter by realmId on the host side if needed).
 * <p>
 * Observer model, not interceptor: a callback cannot cancel or modify the action (already
 * completed when invoked). Exceptions thrown by a callback are caught and logged by ApiSupport,
 * never propagated — a failing host callback must never prevent the T10 action from succeeding.
 * <p>
 * ASYNC EXECUTION: all callbacks run on a shared ExecutorService (see ApiSupport), not on the
 * caller's thread — a slow host callback must never slow down login()/registerAccount()/etc.
 * Especially important for LoginFailureListener/AccountLockedListener, which can fire at high
 * frequency under brute-force attack, on the critical login path for all legitimate users.
 */
public final class T10Callbacks {

    private T10Callbacks() {
        // groups interfaces, not instantiable
    }

    @FunctionalInterface
    public interface UserRegisteredListener {
        void onUserRegistered(String realmId, PublicUserInfo user);
    }

    @FunctionalInterface
    public interface LoginSuccessListener {
        void onLoginSuccess(String realmId, PublicUserInfo user);
    }

    @FunctionalInterface
    public interface RoleChangedListener {
        void onRoleChanged(String realmId, String idUser, Set<Role> previousRoles, Set<Role> newRoles);
    }

    /** Failed authentication attempt (invalid credentials or wrong OTP) — identifier is the
     * email for a login failure, the idUser for an OTP failure (no email available at that
     * point in the 2FA flow). Not fired when BruteForceGuard blocks the attempt before
     * evaluation (see AccountLockedListener, a separate event). */
    @FunctionalInterface
    public interface LoginFailureListener {
        void onLoginFailure(String realmId, String identifier);
    }

    /** Lockout triggered by BruteForceGuard (too many recent attempts) — same note on
     * identifier as LoginFailureListener. */
    @FunctionalInterface
    public interface AccountLockedListener {
        void onAccountLocked(String realmId, String identifier, long retryAfterSeconds);
    }
}
