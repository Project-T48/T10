package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;
import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.security.CaptchaGuard;

import java.util.List;

// =====================================================================
public final class RescueKeys {
    private RescueKeys() {
        // groupe statique, non instanciable
    }

    /**
     * A fresh set of rescue keys, asking nothing of whoever calls.
     * <p>
     * For code that has just created the account, or for host code acting on its own authority. A
     * <b>screen</b> must not offer this: rescue keys are what the account's own decisions are gated
     * on, so a session able to mint and read a new set is a session able to do everything those keys
     * were meant to protect. A screen calls {@link #regenerateRescueKeys(String, String, String,
     * boolean, jakarta.servlet.http.HttpSession)}, which asks the account to prove itself again.
     */
    public static List<String> regenerateRescueKeys(String realmId, String idUser) {
        return regenerateRescueKeys(realmId, idUser, true);
    }


    /** See {@link #regenerateRescueKeys(String, String)} — same rule about who may call it. */
    public static List<String> regenerateRescueKeys(String realmId, String idUser, boolean removeOldKeys) {
        return AppContext.get().getKeyService().setKeys(idUser, realmId, removeOldKeys);
    }

    /**
     * A fresh set of rescue keys for the account this session holds — <b>after that account has
     * proved itself again</b>: its password, and its one-time code when it has a second factor.
     * <p>
     * This is the call a screen makes. Without it, every other use of a rescue key rests on nothing:
     * whoever sits at an open session mints a set, reads it off the screen, and holds what the keys
     * were guarding — an export, an erasure, an account created on this identity. Asking here closes
     * that, and it costs the account holder one password they know by heart.
     * <p>
     * The old keys are invalidated when {@code removeOldKeys}: that is the point of regenerating, and
     * it is also what makes running out of keys a non-event, since a fresh set is always one
     * re-authentication away.
     *
     * @param otpCode the current one-time code, or {@code null} for an account without a second factor
     * @throws IdentityProofRefusedException the password or the code is wrong
     * @throws TooManyAttemptsException      the progressive delay is running — one wrong password is
     *                                       enough to arm it, so a screen says so instead of
     *                                       reporting the next, correct one as wrong
     * @throws IllegalArgumentException      the session is not logged into this realm
     */
    public static List<String> regenerateRescueKeys(String realmId, String password, String otpCode,
                                                    boolean removeOldKeys, HttpSession session) {
        SecurityContext context = ApiSupport.securityContext(realmId, session);
        String idUser = context.getUserId();
        if (!context.isAuthenticated() || idUser == null) {
            throw new IllegalArgumentException("[T10] Régénération refusée : la session n'est pas connectée au realm "
                    + realmId + ".");
        }
        if (!ApiSupport.provesItsOwnAccount(realmId, idUser, password, otpCode)) {
            LogAPI.warn("RescueKeys", "[T10] Régénération des clés refusée sur " + realmId
                    + " : le compte connecté ne s'est pas prouvé à nouveau.");
            throw new IdentityProofRefusedException();
        }
        LogAPI.info("RescueKeys", "[T10] Clés de secours régénérées sur " + realmId
                + " pour l'identité " + idUser + ".");
        return regenerateRescueKeys(realmId, idUser, removeOldKeys);
    }

    /** VaadinSession overload of {@link #regenerateRescueKeys(String, String, String, boolean, HttpSession)}. */
    public static List<String> regenerateRescueKeys(String realmId, String password, String otpCode,
                                                    boolean removeOldKeys, VaadinSession session) {
        return regenerateRescueKeys(realmId, password, otpCode, removeOldKeys,
                VaadinSessionBridge.toHttpSession(session));
    }


    public static int countRemainingRescueKeys(String realmId, String idUser) {
        return AppContext.get().getKeyService().getCountKey(idUser, realmId);
    }


    public static int getRescueKeyLength() {
        return AppContext.get().getKeyService().getEnumLength().getValue();
    }


    public static boolean verifyRescueKey(String realmId, String idUser, String key, boolean removeKey) {
        if (CaptchaGuard.isRequiredForRecovery(realmId)) {
            throw new CaptchaRequiredException(realmId);
        }
        return AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, key, removeKey);
    }
}
