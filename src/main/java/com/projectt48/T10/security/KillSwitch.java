package com.projectt48.T10.security;

import com.projectt48.T10.functions.T10Version;
import com.projectt48.logFacility.LogAPI;

/**
 * Operator kill switch: makes this T10 refuse to authenticate anybody, without taking the host
 * application down with it.
 * <p>
 * The case it exists for: an advisory lands against the version you are running and you cannot
 * patch today. The choice then is between authenticating with a known flaw and not authenticating
 * at all, and this makes the second option available as a single JVM flag rather than a scramble.
 * Engaged with:
 * <pre>-Dt10.disabled="CVE-2026-1234, correctif attendu vendredi"</pre>
 * <p>
 * <b>Deliberately a system property and nothing else.</b> Not a remote list T10 phones home for —
 * that would make every installation depend on a reachable endpoint, turn an outage or an expired
 * certificate into a total authentication failure everywhere, and hand whoever controls that
 * endpoint the ability to disable every deployment in existence. Not a file either, and not a
 * button in the admin panel: both can be flipped by something that has already reached the machine
 * or the panel, which is exactly the situation the switch is meant to survive. A JVM flag can only
 * be changed by whoever can restart the process — the same person who could patch.
 * <p>
 * Read once at class initialization: engaging or lifting it requires a restart, by construction.
 * That is a feature — a switch that could be lifted at runtime is a switch an attacker can lift.
 * <p>
 * What "refuse to authenticate" covers: every credential path (password, OTP, passkey, OIDC) and
 * account creation return {@link com.projectt48.T10.interfaces.AuthResult.SystemDisabled}, and any
 * session already authenticated is logged out on its next request (SessionRules, applied by
 * ServletSecurityFilter).
 * Public routes keep serving, so the host's own pages stay up and the operator gets a server that
 * answers and says why, rather than a dead process to diagnose.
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

    /**
     * Absent means off. Present means on — including {@code -Dt10.disabled} with no value at all,
     * which an operator in a hurry will write and must not silently do nothing. The only values
     * that count as "off" are the explicit ones, so that a deployment template carrying
     * {@code -Dt10.disabled=false} behaves the way it reads.
     */
    // Package-private, not private: the parsing table is what a test can exercise without a
    // second JVM, since the switch itself resolves once at class initialization by design.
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

    /**
     * The operator's stated reason, or null when the switch is off.
     * <p>
     * Server-side only: it is logged and shown on the admin dashboard, never returned to an
     * anonymous browser. An operator writes things like a CVE number or "faille OIDC" in there,
     * and handing that to whoever hits the login page would describe the flaw to them.
     */
    public static String reason() {
        return REASON;
    }

    /**
     * Announces the switch at startup, loudly and on stdout as well as the log — an installation
     * that refuses every login must not look like an unexplained outage to whoever restarted it.
     * Called once from AppLifecycleObserver; a no-op when the switch is off.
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
