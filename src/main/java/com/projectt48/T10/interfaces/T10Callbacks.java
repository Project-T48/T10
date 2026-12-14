package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.LoginAttempt;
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

    /**
     * The roles of an account changed on a realm. Roles are given by id — T10's shipped ones
     * ({@code t10.admin}…, Role#of gives their enum value) and the realm's own.
     */
    @FunctionalInterface
    public interface RoleChangedListener {
        void onRoleChanged(String realmId, String idUser, Set<String> previousRoleIds, Set<String> newRoleIds);
    }

    /**
     * Failed authentication attempt — wrong password, wrong code, unknown passkey, refused provider
     * return. The attempt names the account when T10 knows it, whatever the path (LoginAttempt).
     */
    @FunctionalInterface
    public interface LoginFailureListener {
        void onLoginFailure(String realmId, LoginAttempt attempt);
    }

    /** Lockout triggered by BruteForceGuard (too many recent attempts). */
    @FunctionalInterface
    public interface AccountLockedListener {
        void onAccountLocked(String realmId, LoginAttempt attempt, long retryAfterSeconds);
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
