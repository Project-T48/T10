package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.security.CaptchaGuard;

import java.util.List;

// =====================================================================
public final class RescueKeys {
    private RescueKeys() {
        // groupe statique, non instanciable
    }

    public static List<String> regenerateRescueKeys(String realmId, String idUser) {
        return regenerateRescueKeys(realmId, idUser, true);
    }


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
