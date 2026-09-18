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
 * <p>
 * <b>A client asks for one by sending the header</b> — any value, blank included, to enrol. Auth
 * issues nothing to a login that did not send it (Auth#login), and never keeps more than
 * {@link #MAX_DEVICES} per account and realm.
 */
public class DeviceTokenService {

    /** Custom header T10 reads the presented token from and writes the new one back to. */
    public static final String HEADER_NAME = "X-T10-Device-Token";

    /**
     * Devices remembered per account and realm; past it, the oldest are forgotten. Each one costs a
     * hash comparison at every login presenting a token — the scan runs over all of them.
     */
    static final int MAX_DEVICES = 10;

    private final DeviceTokenDataBase repository;
    private final int maxDevices;

    public DeviceTokenService(AccountDbManager dbManager) {
        this(dbManager, MAX_DEVICES);
    }

    /** With another cap — for a test to reach it in a few issuances. */
    DeviceTokenService(AccountDbManager dbManager, int maxDevices) {
        this.repository = new DeviceTokenDataBase(dbManager);
        this.maxDevices = maxDevices;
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
     * <p>
     * Past {@link #MAX_DEVICES}, the oldest tokens are deleted with their hashes: a client logging in
     * over and over without keeping its token no longer piles up rows, nor makes every later
     * recognition scan longer.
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
        repository.keepNewest(idUser, idRealm, maxDevices);
        return raw;
    }

    /** For GDPR account/realm deletion — see Rgpd#deleteRealm. */
    public void deleteAll(String idUser, String idRealm) {
        repository.deleteAll(idUser, idRealm);
    }
}
