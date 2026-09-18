package com.projectt48.T10.captcha;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where the Altcha widget comes from. Its rendering needs a browser; what is pinned here is the
 * address: loaded unversioned, it followed Altcha 3 onto a path that no longer existed.
 */
class CaptchaWidgetTest {

    @Test
    @DisplayName("The Altcha widget is loaded at an exact version 3, with its integrity hash")
    void altchaWidgetIsPinned() {
        assertTrue(Pattern.matches("https://cdn\\.jsdelivr\\.net/npm/altcha@3\\.\\d+\\.\\d+/dist/main/altcha\\.min\\.js",
                CaptchaWidget.ALTCHA_SCRIPT_URL), CaptchaWidget.ALTCHA_SCRIPT_URL);
        assertTrue(Pattern.matches("sha384-[A-Za-z0-9+/]{64}", CaptchaWidget.ALTCHA_SCRIPT_INTEGRITY),
                CaptchaWidget.ALTCHA_SCRIPT_INTEGRITY);
    }
}
