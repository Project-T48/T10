package com.projectt48.T10.api;

import com.projectt48.T10.interfaces.T10Callbacks;

// =====================================================================
public final class Events {
    private Events() {
        // groupe statique, non instanciable
    }


    // ===== Integration callbacks — see T10Callbacks for the contract (observer pattern,
    // async execution via CALLBACK_EXECUTOR, exceptions never propagate to the T10 caller) =====

    public static void onUserRegistered(T10Callbacks.UserRegisteredListener listener) {
        if (listener != null) ApiSupport.USER_REGISTERED_LISTENERS.add(listener);
    }


    public static void onLoginSuccess(T10Callbacks.LoginSuccessListener listener) {
        if (listener != null) ApiSupport.LOGIN_SUCCESS_LISTENERS.add(listener);
    }


    public static void onRoleChanged(T10Callbacks.RoleChangedListener listener) {
        if (listener != null) ApiSupport.ROLE_CHANGED_LISTENERS.add(listener);
    }


    public static void onLoginFailure(T10Callbacks.LoginFailureListener listener) {
        if (listener != null) ApiSupport.LOGIN_FAILURE_LISTENERS.add(listener);
    }


    public static void onAccountLocked(T10Callbacks.AccountLockedListener listener) {
        if (listener != null) ApiSupport.ACCOUNT_LOCKED_LISTENERS.add(listener);
    }
}
