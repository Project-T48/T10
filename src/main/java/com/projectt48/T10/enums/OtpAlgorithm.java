package com.projectt48.T10.enums;

/**
 * What the codes of a second factor are computed with (RealmSettingsSupport#otpAlgorithm). The choice
 * is a second factor's own, made when it is set up and kept with its secret: changing a realm's never
 * touches those already set up.
 *
 * <p>SHA-1 is the one every authenticator application computes, Microsoft Authenticator included, and
 * is not weakened here by its known collisions: a code rests on the secret, not on them. Several
 * applications ignore the other two and go on in SHA-1 — their code is then refused when the second
 * factor is set up, before anything depends on it.
 */
public enum OtpAlgorithm {
    SHA1(160, "T10OtpAlgorithmSha1"),
    SHA256(256, "T10OtpAlgorithmSha256"),
    SHA512(512, "T10OtpAlgorithmSha512");

    private final int secretBits;
    private final String labelKey;

    OtpAlgorithm(int secretBits, String labelKey) {
        this.secretBits = secretBits;
        this.labelKey = labelKey;
    }

    /** How long a secret is made for it, in bits: as long as what it computes (RFC 4226, 6238). */
    public int getSecretBits() {
        return secretBits;
    }

    public String getLabelKey() {
        return labelKey;
    }

    /** Resolves a stored name, null for none or one no version wrote. */
    public static OtpAlgorithm ofName(String name) {
        for (OtpAlgorithm algorithm : values()) {
            if (algorithm.name().equals(name)) {
                return algorithm;
            }
        }
        return null;
    }
}
