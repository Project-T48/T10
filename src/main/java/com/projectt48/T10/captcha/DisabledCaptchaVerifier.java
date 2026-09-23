package com.projectt48.T10.captcha;

import com.projectt48.T10.interfaces.CaptchaVerifier;

/** CaptchaProvider.NONE — always passes. */
public final class DisabledCaptchaVerifier implements CaptchaVerifier {

    @Override
    public boolean verify(String captchaToken, String clientIp) {
        return true;
    }
}
