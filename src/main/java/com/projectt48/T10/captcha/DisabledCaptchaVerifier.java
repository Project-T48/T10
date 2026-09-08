package com.projectt48.T10.captcha;

import com.projectt48.T10.interfaces.CaptchaVerifier;

/**
 * CaptchaProvider.NONE — always passes. Used when a realm has no captcha configured, so calling
 * code never has to branch on "is a captcha configured" before calling verify().
 */
public final class DisabledCaptchaVerifier implements CaptchaVerifier {

    @Override
    public boolean verify(String captchaToken, String clientIp) {
        return true;
    }
}
