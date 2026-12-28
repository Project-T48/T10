package com.projectt48.T10.records;

import com.projectt48.T10.enums.CaptchaProvider;

import java.io.Serializable;

/**
 * Persisted, admin-editable CAPTCHA override for one realm (see CaptchaConfigService) — takes
 * precedence over the realm's static RealmSettingsSupport#captcha() value when present (see
 * AppContext#resolveCaptchaConfig).
 *
 * @param secretLost the vault lost its secret key ({@code secretKey} is then null): the realm is
 * protected by ALTCHA with a key of T10's own until an administrator enters it again — a captcha
 * that could no longer be solved would lock out the very screen it is repaired from
 * @param secretUnavailable the vault cannot open its secret key for now (VaultProtection): the same
 * stand-in, until it does — nothing is to be entered again
 */
public record CaptchaConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey,
                            boolean secretLost, boolean secretUnavailable) implements Serializable {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "CaptchaConfig[realmId=" + realmId + ", provider=" + provider + ", siteKey=" + siteKey + ", secretKey=" + (secretKey == null ? "null" : "******") + ", secretLost=" + secretLost + ", secretUnavailable=" + secretUnavailable + "]";
    }

    public CaptchaConfig {
        if (realmId == null || realmId.isBlank()) {
            throw new IllegalArgumentException("realmId is required for a CaptchaConfig.");
        }
        provider = (provider != null) ? provider : CaptchaProvider.NONE;
    }

    /** A configuration as given, its secret in hand. */
    public CaptchaConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
        this(realmId, provider, siteKey, secretKey, false, false);
    }

    /** This one without its secret: what api.Captcha hands over. */
    public CaptchaConfig withoutSecret() {
        return new CaptchaConfig(realmId, provider, siteKey, null, secretLost, secretUnavailable);
    }

    /** Whether ALTCHA stands in for it: its secret cannot be used, lost or out of reach. */
    public boolean needsStandIn() {
        return secretLost || secretUnavailable;
    }
}
