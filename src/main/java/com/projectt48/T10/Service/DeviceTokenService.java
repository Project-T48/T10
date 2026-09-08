package com.projectt48.T10.Service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.DeviceTokenDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.policy.PasswordHasher;

/**
 * Thin wrapper over DeviceTokenDataBase (mirrors OidcProviderService's shape). Header-based
 * device recognition: a returning device presents its last-issued token via HEADER_NAME; if it
 * matches, IpRateLimiter is relaxed for that login attempt — this ONLY affects rate limiting,
 * it never skips 2FA/OTP. Rotation is single-use: every successful login/OTP verification issues
 * a brand-new token and invalidates the previously presented one.
 */
public class DeviceTokenService {

    /** Custom header T10 reads the presented token from and writes the new one back to. */
    public static final String HEADER_NAME = "X-T10-Device-Token";

    private final DeviceTokenDataBase repository;

    public DeviceTokenService(AccountDbManager dbManager) {
        this.repository = new DeviceTokenDataBase(dbManager);
    }

    /**
     * Read-only recognition check — does NOT consume/rotate presentedToken. Call before
     * IpRateLimiter.assertNotRateLimited() to decide strict vs relaxed; never call this as a
     * substitute for password/OTP verification.
     */
    public boolean isRecognized(String idUser, String idRealm, String presentedToken) {
        if (idUser == null || idRealm == null || presentedToken == null || presentedToken.isBlank()) {
            return false;
        }
        return repository.findMatchingId(idUser, idRealm, presentedToken).isPresent();
    }

    /**
     * Call only after a successful authentication step (password login without OTP, or OTP
     * verification). If presentedTokenOrNull matches an existing row for this device, that row
     * is deleted (single-use) before the new one is inserted; if it's null or matches nothing,
     * this is first-time issuance for this device — other devices' tokens are untouched either
     * way (several rows may exist per idUser/idRealm, one per remembered device).
     *
     * @return the new raw token — hand it back to the caller/browser immediately, it is never
     *         retrievable again (only its hash is persisted).
     */
    public String verifyAndRotate(String idUser, String idRealm, String presentedTokenOrNull) {
        if (presentedTokenOrNull != null && !presentedTokenOrNull.isBlank()) {
            repository.findMatchingId(idUser, idRealm, presentedTokenOrNull)
                    .ifPresent(id -> repository.delete(idUser, idRealm, id));
        }
        String raw = IdUtil.generateSecureRescueKey(Length.idLong);
        repository.insert(idUser, idRealm, raw, PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        return raw;
    }

    /** For GDPR account/realm deletion — see Rgpd#deleteRealm. */
    public void deleteAll(String idUser, String idRealm) {
        repository.deleteAll(idUser, idRealm);
    }
}
