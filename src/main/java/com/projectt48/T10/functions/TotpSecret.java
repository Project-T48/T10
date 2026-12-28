package com.projectt48.T10.functions;

import com.bastiaanjansen.otp.HMACAlgorithm;
import com.bastiaanjansen.otp.SecretGenerator;
import com.bastiaanjansen.otp.TOTPGenerator;
import com.projectt48.T10.enums.OtpAlgorithm;
import org.apache.commons.codec.binary.Base32;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;

/**
 * A second factor's secret and the algorithm its codes are computed with, as the one text T10 passes
 * around and stores encrypted: {@code <base32>} for SHA-1 — every secret written before the choice
 * existed —, {@code SHA256:<base32>} for another. Kept together, so neither can be read without the
 * other.
 */
public record TotpSecret(OtpAlgorithm algorithm, String encoded) {

    private static final int CODE_LENGTH = 6;
    public static final int PERIOD_SECONDS = 30;
    /**
     * Steps accepted on either side of the current one (RFC 6238, 5.2): a phone whose clock is a little
     * off, a code typed as its period ends.
     */
    private static final int CLOCK_STEPS = 1;
    /** Below this many bytes, whoever sees a code or two finds the secret by trying them all. */
    private static final int WEAK_BELOW_BYTES = 10;

    /** A new secret, as long as its algorithm asks. */
    public static TotpSecret generate(OtpAlgorithm algorithm) {
        // Encoded twice, as every secret stored until now is: what the QR code gives is what the
        // library makes of it.
        return new TotpSecret(algorithm,
                new Base32().encodeAsString(SecretGenerator.generate(algorithm.getSecretBits())));
    }

    public static TotpSecret parse(String text) {
        int separator = text.indexOf(':');
        if (separator < 0) {
            return new TotpSecret(OtpAlgorithm.SHA1, text);
        }
        OtpAlgorithm algorithm = OtpAlgorithm.ofName(text.substring(0, separator));
        if (algorithm == null) {
            throw new IllegalArgumentException("[T10] Second factor of an unknown algorithm.");
        }
        return new TotpSecret(algorithm, text.substring(separator + 1));
    }

    /** The one text of it — see the class. */
    public String text() {
        return algorithm == OtpAlgorithm.SHA1 ? encoded : algorithm.name() + ":" + encoded;
    }

    /**
     * Whether the secret itself is too short to protect anything — those T10 made before 0.0.192,
     * two bytes long, are.
     */
    public boolean isWeak() {
        Base32 base32 = new Base32();
        return base32.decode(base32.decode(encoded)).length < WEAK_BELOW_BYTES;
    }

    public TOTPGenerator generator() {
        return new TOTPGenerator.Builder(new Base32().decode(encoded))
                .withHOTPGenerator(builder -> {
                    builder.withPasswordLength(CODE_LENGTH);
                    builder.withAlgorithm(hmac());
                })
                .withPeriod(Duration.ofSeconds(PERIOD_SECONDS))
                .build();
    }

    /** The time step this code is the one of, among those accepted at {@code now}; empty for a wrong code. */
    public OptionalLong stepOf(String code, Instant now) {
        TOTPGenerator generator = generator();
        byte[] typed = code.getBytes(StandardCharsets.UTF_8);
        long current = now.getEpochSecond() / PERIOD_SECONDS;
        OptionalLong found = OptionalLong.empty();
        // Every step looked at, whichever answers.
        for (long step = current - CLOCK_STEPS; step <= current + CLOCK_STEPS; step++) {
            if (MessageDigest.isEqual(generator.at(step * PERIOD_SECONDS).getBytes(StandardCharsets.UTF_8), typed)) {
                found = OptionalLong.of(step);
            }
        }
        return found;
    }

    /** The library's own name for the algorithm. */
    @SuppressWarnings("deprecation") // SHA1: deprecated there, and still what authenticator applications expect.
    private HMACAlgorithm hmac() {
        return switch (algorithm) {
            case SHA1 -> HMACAlgorithm.SHA1;
            case SHA256 -> HMACAlgorithm.SHA256;
            case SHA512 -> HMACAlgorithm.SHA512;
        };
    }

    /** Never the secret in a log. */
    @Override
    public String toString() {
        return "TotpSecret[" + algorithm + ", ***]";
    }
}
