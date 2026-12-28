package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.exceptions.IdentityProofRefusedException;
import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;
import com.projectt48.T10.exceptions.CaptchaRequiredException;
import com.projectt48.T10.security.CaptchaGuard;

import java.util.List;

/**
 * The first of T10's two ways of proving that an account means what it asks — proof by rescue key:
 * a one-time key, spent now, for something that happens now.
 */
public final class RescueKeys {
    private RescueKeys() {
    }

    /**
     * A fresh set of rescue keys, the old ones good no longer. For the application's own code: nobody is
     * asked anything — see {@link Orders#ask} for the holder of the account.
     *
     * @return the new keys in clear, this once
     */
    public static List<String> regenerateRescueKeysWithoutProof(String realmId, String idUser) {
        return regenerateRescueKeysWithoutProof(realmId, idUser, true);
    }

    /**
     * The same, or with {@code removeOldKeys} false only what is missing from a full set.
     *
     * @return the new keys in clear, this once — empty when the set was already full
     */
    public static List<String> regenerateRescueKeysWithoutProof(String realmId, String idUser, boolean removeOldKeys) {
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
