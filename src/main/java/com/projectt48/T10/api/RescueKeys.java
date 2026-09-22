package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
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

/**
 * The first of T10's two ways of proving that an account means what it asks — <b>proof by rescue
 * key</b>: a one-time key, spent now, for something that happens now.
 * <p>
 * This is what guards the decisions an account takes about itself in the session it is in: settling
 * a registration filed on its address, revoking a token, changing its identifier, adding or
 * removing a passkey. Each costs one key, and keys run out — which is the point, and which is why
 * running out has to be harmless.
 * <p>
 * <b>Getting a set is the other proof.</b> A screen may not mint keys here, because a session able
 * to mint and read a set is a session able to do everything those keys guard. Asking for keys is a
 * request paid for by the next connection ({@link Orders}), and that is also what lets an account
 * arriving through an identity provider have any at all: it has no password it has ever chosen, so
 * it could never have proved itself here.
 */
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
