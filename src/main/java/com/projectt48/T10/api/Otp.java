package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.models.UserUpdateAccount;

// =====================================================================
public final class Otp {
    private Otp() {
        // groupe statique, non instanciable
    }

    public static boolean isUseOtp(String realmId, String idUser) {
        return AppContext.get().getUserService().isUseOtp(realmId, idUser);
    }

    public static boolean updateTwoFactorSecret(String realmId, String idUser, String twoFactorSecret) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setTwoFactorSecret(twoFactorSecret);
        return AppContext.get().getUserService().update2FaActivation(realmId, update);
    }


    public static String generateNewOtpSecret() {
        return AppContext.get().getUserService().generateNew2FaSecret();
    }


    public static byte[] generateOtpQrCode(String realmId, String username, String secret) {
        return AppContext.get().getUserService().generateQrCodePng(realmId, username, secret);
    }

    public static boolean verifyTemporaryOtp(String secret, String code) {
        return AppContext.get().getUserService().verifyTemporary2FaCode(secret, code);
    }
}
