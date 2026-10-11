package com.projectt48.T10.captcha;

import com.projectt48.T10.functions.RandomText;
import com.projectt48.logFacility.LogAPI;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The ALTCHA key that protects a realm whose captcha secret was lost from the vault: drawn by T10,
 * under the realm's password rule, kept in memory for the life of the JVM. ALTCHA needs nobody's
 * account and its challenges live a few minutes, so a key of T10's own is enough — and the browser
 * solves it alone: the administrator who has nothing but the web can always sign in to enter the
 * real key again, which a captcha left failing would forbid.
 */
public final class AltchaStandIn {

    /** Longer than any realm minimum: a key nobody types. */
    public static final int LENGTH = 48;

    private static final Map<String, String> KEYS = new ConcurrentHashMap<>();

    private AltchaStandIn() {
        // utility class
    }

    /** realmId's stand-in key — the same for as long as this JVM runs. */
    public static String keyFor(String realmId) {
        return KEYS.computeIfAbsent(realmId, id -> {
            LogAPI.warn("AltchaStandIn", "[T10] Captcha secret of realm [" + id + "] lost from the vault: the realm "
                    + "is protected by ALTCHA with a key of T10's own until an administrator enters the secret again.");
            return RandomText.password(id, LENGTH);
        });
    }
}
