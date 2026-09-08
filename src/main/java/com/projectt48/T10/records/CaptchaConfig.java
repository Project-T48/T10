package com.projectt48.T10.records;

import com.projectt48.T10.enums.CaptchaProvider;

import java.io.Serializable;

/**
 * Persisted, admin-editable CAPTCHA override for one realm (see CaptchaConfigService) — takes
 * precedence over the realm's static AppConfig#withCaptcha() value when present (see
 * AppContext#resolveCaptchaConfig). siteKey is sent to the browser (public); secretKey never
 * leaves the server and is encrypted at rest (see CaptchaConfigDataBase).
 */
public record CaptchaConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) implements Serializable {

    public CaptchaConfig {
        if (realmId == null || realmId.isBlank()) {
            throw new IllegalArgumentException("realmId est obligatoire pour un CaptchaConfig.");
        }
        provider = (provider != null) ? provider : CaptchaProvider.NONE;
    }
}
