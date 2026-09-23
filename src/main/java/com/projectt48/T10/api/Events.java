package com.projectt48.T10.api;

import com.projectt48.T10.interfaces.T10Callbacks;

// =====================================================================
public final class Events {
    private Events() {
        // groupe statique, non instanciable
    }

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

    /**
     * An account has asked for its data — hand over what your own tables hold for that
     * {@code idUser}.
     */
    public static void onDataExportRequested(T10Callbacks.DataExportRequestedListener listener) {
        if (listener != null) ApiSupport.DATA_EXPORT_LISTENERS.add(listener);
    }

    /**
     * An account is being erased — erase what your own tables hold for that {@code idUser}, now.
     */
    public static void onAccountErasureRequested(T10Callbacks.AccountErasureRequestedListener listener) {
        if (listener != null) ApiSupport.ACCOUNT_ERASURE_LISTENERS.add(listener);
    }
}
