package com.projectt48.T10.context;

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

    public static String getCurrentRealm() {
        String realm = CURRENT_REALM.get();
        return (realm != null) ? realm : "DEFAULT_REALM";
    }

    public static void clearCurrentRealm() {
        CURRENT_REALM.remove();
    }
}
