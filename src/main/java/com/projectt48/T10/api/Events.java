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
     * <p>
     * <b>Not like the listeners above.</b> Those are notifications, fired and forgotten. This one
     * runs while the person waits, and <b>returning without throwing tells T10 the work is done</b>.
     * Throw, and the request stays for the next connection.
     */
    public static void onDataExportRequested(T10Callbacks.DataExportRequestedListener listener) {
        if (listener != null) ApiSupport.DATA_EXPORT_LISTENERS.add(listener);
    }

    /**
     * An account is being erased — erase what your own tables hold for that {@code idUser}, now.
     * <p>
     * You are called <b>before</b> T10 erases anything, and <b>returning without throwing is what
     * lets it go ahead</b>. Throw, and nothing is erased on either side: the account stays whole and
     * you are asked again at the next connection. The order is deliberate — were T10 to go first, a
     * failure here would leave you holding personal data keyed on an identity that no longer exists.
     */
    public static void onAccountErasureRequested(T10Callbacks.AccountErasureRequestedListener listener) {
        if (listener != null) ApiSupport.ACCOUNT_ERASURE_LISTENERS.add(listener);
    }
}
