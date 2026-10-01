package com.projectt48.T10.service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.DeviceTokenDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.policy.PasswordHasher;

/** Thin wrapper over DeviceTokenDataBase (mirrors OidcProviderService's shape). */
public class DeviceTokenService {

    /** Custom header T10 reads the presented token from and writes the new one back to. */
    public static final String HEADER_NAME = "X-T10-Device-Token";

    /** Devices remembered per account and realm; past it, the oldest are forgotten. */
    static final int MAX_DEVICES = 10;

    private final DeviceTokenDataBase repository;
    private final int maxDevices;

    public DeviceTokenService(AccountDbManager dbManager, AccountDbManager vault) {
        this(dbManager, vault, MAX_DEVICES);
    }

    /** With another cap — for a test to reach it in a few issuances. */
    DeviceTokenService(AccountDbManager dbManager, AccountDbManager vault, int maxDevices) {
        this.repository = new DeviceTokenDataBase(dbManager, vault);
        this.maxDevices = maxDevices;
    }

    /** Read-only recognition check — does NOT consume/rotate presentedToken. */
    public boolean isRecognized(String idUser, String idRealm, String presentedToken) {
        if (idUser == null || idRealm == null || presentedToken == null || presentedToken.isBlank()) {
            return false;
        }
        return repository.findMatchingId(idUser, idRealm, presentedToken).isPresent();
    }

    /**
     * Call only after a successful authentication step (password login without OTP, or OTP
     * verification).
     *
     * @return the new raw token
     */
    public String verifyAndRotate(String idUser, String idRealm, String presentedTokenOrNull) {
        if (presentedTokenOrNull != null && !presentedTokenOrNull.isBlank()) {
            repository.findMatchingId(idUser, idRealm, presentedTokenOrNull)
                    .ifPresent(id -> repository.delete(idUser, idRealm, id));
        }
        String raw = RandomText.generateSecureRescueKey(Length.idLong);
        repository.insert(idUser, idRealm, raw, PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        repository.keepNewest(idUser, idRealm, maxDevices);
        return raw;
    }

    /** For GDPR account/realm deletion — see RgpdService#deleteRealm. */
    public void deleteAll(String idUser, String idRealm) {
        repository.deleteAll(idUser, idRealm);
    }
}
