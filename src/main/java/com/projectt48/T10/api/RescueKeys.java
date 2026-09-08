package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;

import java.util.List;

// =====================================================================
public final class RescueKeys {
    private RescueKeys() {
        // groupe statique, non instanciable
    }


    // ===== Rescue keys =====

    /**
     * Generates a new set of rescue keys for idUser on this realm, invalidating previous ones.
     * Returned keys are PLAINTEXT and single-use: display/transmit immediately, never store
     * them caller-side (only the hashed form is persisted, see KeyDataBase).
     */
    public static List<String> regenerateRescueKeys(String realmId, String idUser) {
        return regenerateRescueKeys(realmId, idUser, true);
    }


    /**
     * Variant exposing removeOldKeys explicitly: false lets you top up an incomplete key set
     * (e.g. right after registration) without invalidating already-issued keys — see
     * Key.setKeys, which only regenerates up to getEnumLength() and removes nothing when false.
     */
    public static List<String> regenerateRescueKeys(String realmId, String idUser, boolean removeOldKeys) {
        return AppContext.get().getKeyService().setKeys(idUser, realmId, removeOldKeys);
    }


    public static int countRemainingRescueKeys(String realmId, String idUser) {
        return AppContext.get().getKeyService().getCountKey(idUser, realmId);
    }


    /**
     * Target length of a rescue key set (useful for sizing UI display).
     */
    public static int getRescueKeyLength() {
        return AppContext.get().getKeyService().getEnumLength().getValue();
    }


    /**
     * Verifies and consumes a rescue key (single-use — see Key.verifyRescueKey).
     */
    public static boolean verifyRescueKey(String realmId, String idUser, String key, boolean removeKey) {
        return AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, key, removeKey);
    }
}
