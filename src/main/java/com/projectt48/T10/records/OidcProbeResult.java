package com.projectt48.T10.records;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * What a provider actually sent back, and what T10 would have made of it — the answer to
 * "why does this provider not work", asked before a single person tries to sign in.
 * <p>
 * <b>Why this exists.</b> Everything else T10 offers to check a provider stops short of the only
 * thing that matters: discovery validates the issuer's addresses, the connectivity test validates
 * the client credentials, and neither can say what the provider puts in a token — that needs a real
 * authorization, solved by a real person in a browser. So the whole exchange is run for real, and
 * the sign-in is what does not happen at the end: no session is opened, no account is created, and
 * the claims are handed to the screen instead.
 * <p>
 * It is a developer's instrument, and it shows raw claims — somebody's address, name and identifier
 * at the provider. It is reserved to an administrator of the realm, it is read once, and what it
 * captured leaves the session as it is read.
 *
 * @param succeeded        whether the exchange itself worked — the code was traded, the token
 *                         verified. False means the failure is before any question of claims
 * @param failure          what went wrong when it did, or {@code null}
 * @param idTokenClaims    what the ID token carried, exactly as named by the provider
 * @param userInfoClaims   what the UserInfo endpoint added, if it was consulted — empty otherwise.
 *                         Kept apart from the ID token's on purpose: a provider that answers only
 *                         here is a provider whose {@code userinfoEndpoint} must stay configured
 * @param emailClaimsTried the names T10 looked the address up under, in order (see
 *                         OidcProviderConfig#withClaimNames)
 * @param resolvedEmail    the address T10 found under those names, or {@code null} — the single
 *                         most useful line when a provider "does not work"
 * @param resolvedUsername the identifier T10 would have derived
 * @param wouldSignIn      whether a real sign-in would have gone through with this answer
 * @param verdict          what a real sign-in would have done, in one sentence
 */
public record OidcProbeResult(String realmId,
                              String providerId,
                              boolean succeeded,
                              String failure,
                              Map<String, String> idTokenClaims,
                              Map<String, String> userInfoClaims,
                              List<String> emailClaimsTried,
                              List<String> emailVerifiedClaimsTried,
                              List<String> usernameClaimsTried,
                              String resolvedEmail,
                              Boolean resolvedEmailVerified,
                              String resolvedUsername,
                              boolean wouldSignIn,
                              String verdict) implements Serializable {

    public OidcProbeResult {
        idTokenClaims = (idTokenClaims == null) ? Map.of() : Map.copyOf(idTokenClaims);
        userInfoClaims = (userInfoClaims == null) ? Map.of() : Map.copyOf(userInfoClaims);
        emailClaimsTried = (emailClaimsTried == null) ? List.of() : List.copyOf(emailClaimsTried);
        emailVerifiedClaimsTried = (emailVerifiedClaimsTried == null) ? List.of() : List.copyOf(emailVerifiedClaimsTried);
        usernameClaimsTried = (usernameClaimsTried == null) ? List.of() : List.copyOf(usernameClaimsTried);
    }

    /** A failure of the exchange itself — nothing to read about claims. */
    public static OidcProbeResult failed(String realmId, String providerId, String failure) {
        return new OidcProbeResult(realmId, providerId, false, failure, null, null, null, null, null,
                null, null, null, false, failure);
    }

    /** Every claim name the provider sent, both sources together — what to choose names from. */
    public List<String> allClaimNames() {
        return java.util.stream.Stream.concat(idTokenClaims.keySet().stream(), userInfoClaims.keySet().stream())
                .distinct()
                .sorted()
                .toList();
    }

    /** Whether the address was found under a name other than the first one tried. */
    public boolean addressNeededAFallbackName() {
        return resolvedEmail != null && !emailClaimsTried.isEmpty()
                && !resolvedEmail.equals(valueOf(emailClaimsTried.getFirst()));
    }

    /** What the provider sent under this exact name, ID token first, or {@code null}. */
    public String valueOf(String claimName) {
        String fromIdToken = idTokenClaims.get(claimName);
        return (fromIdToken != null) ? fromIdToken : userInfoClaims.get(claimName);
    }
}
