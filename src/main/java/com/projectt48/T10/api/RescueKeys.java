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
 * The first of T10's two ways of proving that an account means what it asks — proof by rescue key:
 * a one-time key, spent now, for something that happens now.
 */
public final class RescueKeys {
    private RescueKeys() {
        // groupe statique, non instanciable
    }

    /** A fresh set of rescue keys, asking nothing of whoever calls. */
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
