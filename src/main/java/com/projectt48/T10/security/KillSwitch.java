package com.projectt48.T10.security;

import com.projectt48.T10.functions.T10Version;
import com.projectt48.logFacility.LogAPI;

/**
 * Operator kill switch: makes this T10 refuse to authenticate anybody, without taking the host
 * application down with it.
 */
public final class KillSwitch {

    /** JVM flag that engages it; its value is the operator's reason, kept server-side. */
    public static final String PROPERTY = "t10.disabled";

    private static final String RAW = System.getProperty(PROPERTY);
    private static final boolean ENGAGED = isEngagedValue(RAW);
    private static final String REASON = ENGAGED ? reasonOf(RAW) : null;

    private KillSwitch() {
        // utility class
    }

    /** Absent means off. */
    // Package-private, not private: the parsing table is what a test can exercise without a second
    // JVM, since the switch itself resolves once at class initialization by design.
    static boolean isEngagedValue(String raw) {
        if (raw == null) {
            return false;
        }
        String normalized = raw.trim();
        return !normalized.equalsIgnoreCase("false") && !normalized.equalsIgnoreCase("off")
                && !normalized.equalsIgnoreCase("no");
    }

    static String reasonOf(String raw) {
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? "aucune raison fournie" : trimmed;
    }

    /** True when this installation must refuse every authentication. */
    public static boolean isEngaged() {
        return ENGAGED;
    }

    /** The operator's stated reason, or null when the switch is off. */
    public static String reason() {
        return REASON;
    }

    /**
     * Announces the switch at startup, loudly and on stdout as well as the log — an installation
     * that refuses every login must not look like an unexplained outage to whoever restarted it.
     */
    public static void announceIfEngaged() {
        if (!ENGAGED) {
            return;
        }
        String banner = "T10 " + T10Version.version() + " DÉSACTIVÉ par -D" + PROPERTY
                + " : " + REASON + ". Aucune authentification ne sera acceptée "
                + "(les routes publiques restent servies). Retirez le flag et redémarrez pour lever.";
        LogAPI.error("KillSwitch", "[T10] " + banner);
        System.out.println("\n========================================================");
        System.out.println("   " + banner);
        System.out.println("========================================================\n");
    }
}
