package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.PublicUserInfo;

import java.util.Set;

/**
 * T10 integration callbacks — let a host project react to module events without modifying T10
 * itself.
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

    /**
     * Failed authentication attempt (invalid credentials or wrong OTP) — identifier is the email
     * for a login failure, the idUser for an OTP failure (no email available at that point in the
     * 2FA flow).
     */
    @FunctionalInterface
    public interface LoginFailureListener {
        void onLoginFailure(String realmId, String identifier);
    }

    /**
     * Lockout triggered by BruteForceGuard (too many recent attempts) — same note on identifier as
     * LoginFailureListener.
     */
    @FunctionalInterface
    public interface AccountLockedListener {
        void onAccountLocked(String realmId, String identifier, long retryAfterSeconds);
    }

    /** This account has asked for its data, and the application holds some of it. */
    @FunctionalInterface
    public interface DataExportRequestedListener {
        void onDataExportRequested(String realmId, String idUser);
    }

    /**
     * This account is being erased, and the application must erase its own data for it — now, and
     * before T10 erases anything.
     */
    @FunctionalInterface
    public interface AccountErasureRequestedListener {
        void onAccountErasureRequested(String realmId, String idUser);
    }
}
