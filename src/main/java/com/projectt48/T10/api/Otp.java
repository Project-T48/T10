package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.models.UserUpdateAccount;

// =====================================================================
public final class Otp {
    private Otp() {
        // groupe statique, non instanciable
    }


    /**
     * Whether 2FA is active for idUser on this realm — read-only.
     */
    public static boolean isUseOtp(String realmId, String idUser) {
        return AppContext.get().getUserService().isUseOtp(realmId, idUser);
    }


    /**
     * Enables (non-null secret) or disables (null secret) 2FA for idUser on this realm.
     */
    public static boolean updateTwoFactorSecret(String realmId, String idUser, String twoFactorSecret) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setTwoFactorSecret(twoFactorSecret);
        return AppContext.get().getUserService().update2FaActivation(realmId, update);
    }


    // ===== 2FA — generation / temporary verification =====

    /**
     * Generates a new TOTP secret (not persisted — display/scan, then confirm via
     * verifyTemporaryOtp() before persisting with updateTwoFactorSecret()).
     */
    public static String generateNewOtpSecret() {
        return AppContext.get().getUserService().generateNew2FaSecret();
    }


    /**
     * Generates the 2FA pairing QR code PNG for this not-yet-persisted secret.
     */
    public static byte[] generateOtpQrCode(String realmId, String username, String secret) {
        return AppContext.get().getUserService().generateQrCodePng(realmId, username, secret);
    }


    /**
     * Verifies a TOTP code against a secret NOT YET PERSISTED (confirmation step before final
     * 2FA activation). Distinct from verifyOtp(realmId, code, session), which checks the
     * already-persisted secret of an account mid-authentication. No BruteForceGuard: the secret
     * isn't linked to a real account yet.
     */
    public static boolean verifyTemporaryOtp(String secret, String code) {
        return AppContext.get().getUserService().verifyTemporary2FaCode(secret, code);
    }
}
