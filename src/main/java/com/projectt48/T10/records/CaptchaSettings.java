package com.projectt48.T10.records;

import com.projectt48.T10.enums.CaptchaProvider;

/**
 * The captcha a realm starts with (RealmSettingsSupport#captcha): the provider and its two keys.
 * Read the keys from the environment or the application's configuration, never write them in code.
 */
public record CaptchaSettings(CaptchaProvider provider, String siteKey, String secretKey) {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "CaptchaSettings[provider=" + provider + ", siteKey=" + siteKey + ", secretKey=" + (secretKey == null ? "null" : "******") + "]";
    }
}
