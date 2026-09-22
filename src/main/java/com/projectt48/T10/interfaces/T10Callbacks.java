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

    /**
     * This account has asked for its data, and the application holds some of it.
     * <p>
     * T10 only ever knew its own half. An application keying its tables on {@code idUser} — which is
     * what T10 tells it to do — had no way of learning that an export was asked for.
     * <p>
     * <b>Unlike the listeners above, this one is not fire-and-forget.</b> It runs while the person
     * is waiting, and <b>returning without throwing is the acknowledgement</b>: T10 then considers
     * the order done and forgets it. Throw, and the order stays — the next connection asks again.
     * An application that registers nothing is taken to have nothing to add.
     */
    @FunctionalInterface
    public interface DataExportRequestedListener {
        void onDataExportRequested(String realmId, String idUser);
    }

    /**
     * This account is being erased, and the application must erase its own data for it — <b>now, and
     * before T10 erases anything</b>.
     * <p>
     * That order is deliberate. Were T10 to go first, an application that then failed would be left
     * holding personal data keyed on an identity that no longer exists: unreachable, and unerasable.
     * <p>
     * <b>Returning without throwing is the acknowledgement</b>, and only then does T10 erase its own
     * side. Throw, and nothing is erased at all — the account stays whole and the next connection
     * tries again. An application that registers nothing is taken to have nothing to erase.
     */
    @FunctionalInterface
    public interface AccountErasureRequestedListener {
        void onAccountErasureRequested(String realmId, String idUser);
    }
}
