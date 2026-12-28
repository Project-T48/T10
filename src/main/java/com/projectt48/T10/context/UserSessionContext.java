package com.projectt48.T10.context;

import jakarta.annotation.Nullable;
/**
 * LOW-LEVEL ENGINE — migrated to HttpSession (deliberate breaking change, no more VaadinSession
 * param; see SecurityContext / TargetUrlCache).
 */
public class UserSessionContext {

    private static final ThreadLocal<String> CURRENT_REALM = new ThreadLocal<>();

    // --- Realm context (set by @AccountRealm or navigation) ---
    // Valid for the current request only: ServletSecurityFilter clears it at the start and end of
    // each one.

    public static void setCurrentRealm(String realmId) {
        CURRENT_REALM.set(realmId);
    }

    /** The realm this request's page was granted in — null when none was. */
    public static @Nullable String getCurrentRealm() {
        return CURRENT_REALM.get();
    }

    public static void clearCurrentRealm() {
        CURRENT_REALM.remove();
    }
}
