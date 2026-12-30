package com.projectt48.T10.api;

import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.HandOffInfo;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.T10.security.HandOffRegistry;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.T10.service.OidcService;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.Optional;
import java.util.Set;

/**
 * The page a client without a browser sends its person to (RestSupport#handOffPages): the code they
 * type there designates the step, and the step is done for the client's session — never for the
 * browser's, which ends as it began.
 */
public final class HandOff {

    /** Browser session attribute: the code of the OIDC sign-in this browser left to do. */
    private static final String ATTR_OIDC_CODE = "T10_HAND_OFF_OIDC";
    /** Browser session attribute, per realm: the hand-off whose arrival this browser goes through. */
    private static final String ATTR_LENT = "T10_HAND_OFF_LENT_";
    /** Browser session attribute: a hand-off was finished here, for the page to say so once. */
    private static final String ATTR_FINISHED = "T10_HAND_OFF_FINISHED";

    /** The steps done in the browser on the client's account rather than for its session. */
    private static final Set<HandOffStep> ARRIVAL = Set.of(HandOffStep.PASSWORD_ROTATION, HandOffStep.SECOND_FACTOR_RENEWAL,
            HandOffStep.REGISTRATION_STEPS, HandOffStep.PENDING_ORDERS, HandOffStep.CONFIRM_ADDRESS);
    /** What a browser going through an arrival for a client holds. */
    private record Lent(String code, boolean signedInHere) implements Serializable {
    }

    /** What {@link #lend} did. */
    public enum Lending {
        /** The browser holds the client's account on the realm until the arrival is done. */
        LENT,
        /** The browser already held that account: it keeps it. */
        ALREADY_SIGNED_IN,
        /** The browser holds another account on the realm: refused, it would be closed. */
        OTHER_ACCOUNT,
        /** No arrival to go through for this code. */
        NOTHING_TO_DO
    }

    private HandOff() {
    }

    /**
     * The step this code designates, while it is good — spaces and dashes ignored.
     *
     * @throws TooManyAttemptsException too many codes typed from this address within the minute
     */
    public static Optional<HandOffInfo> find(String code) {
        IpRateLimiter.assertNotRateLimited("handoff", CurrentHttpRequest.remoteAddress(), false);
        return HandOffRegistry.byCode(code)
                .map(handOff -> new HandOffInfo(handOff.realmId(), handOff.step(), handOff.expiresAt(),
                        handOff.status() == HandOffRegistry.Status.WAITING, handOff.client(), handOff.openedAt()));
    }

    /** Not asked for by whoever holds the browser: the client is told no, and the code opens nothing more. */
    public static void refuse(String code) {
        HandOffRegistry.byCode(code).filter(handOff -> handOff.status() == HandOffRegistry.Status.WAITING)
                .ifPresent(handOff -> HandOffRegistry.failed(handOff, new AuthResult.InvalidCredentials()));
    }

    /** The captcha was solved in the browser: the client logs in again, captcha passed. */
    public static boolean passCaptcha(String code) {
        Optional<HandOffRegistry.HandOff> handOff = waiting(code, HandOffStep.CAPTCHA);
        if (handOff.isEmpty()) {
            return false;
        }
        Captcha.markPassed(handOff.get().realmId(), handOff.get().target());
        HandOffRegistry.done(handOff.get());
        return true;
    }

    /** The challenge the browser's passkey answers, kept in the client's session. */
    public static Optional<WebAuthnAuthenticationChallenge> startPasskeyLogin(String code, String rpId) {
        return waiting(code, HandOffStep.PASSKEY)
                .map(handOff -> Passkeys.startPasskeyLogin(handOff.realmId(), rpId, handOff.target()));
    }

    /**
     * The browser's passkey answered: the client's session is signed in. A wrong answer may be tried
     * again; a refusal for good (blocked, login closed) ends the hand-off, and the client hears why.
     */
    public static AuthResult loginWithPasskey(String code, String origin, String rpId, String responseJson) {
        Optional<HandOffRegistry.HandOff> handOff = waiting(code, HandOffStep.PASSKEY);
        if (handOff.isEmpty()) {
            return new AuthResult.InvalidCredentials();
        }
        AuthResult result = Passkeys.loginWithPasskey(handOff.get().realmId(), origin, rpId, responseJson,
                handOff.get().target());
        settle(handOff.get(), result);
        return result;
    }

    /**
     * Where to send the browser to sign in with this provider for the client. The browser remembers
     * the code: the provider's return finds it ({@link #oidcCodeIn}, {@link #oidcCallback}).
     */
    public static Optional<String> oidcAuthorizationUrl(String code, String providerId, String redirectUri,
                                                        HttpSession browser) {
        Optional<HandOffRegistry.HandOff> handOff = waiting(code, HandOffStep.OIDC);
        if (handOff.isEmpty()) {
            return Optional.empty();
        }
        String url = Oidc.buildOidcAuthorizationUrl(handOff.get().realmId(), providerId, redirectUri,
                handOff.get().target());
        browser.setAttribute(ATTR_OIDC_CODE, handOff.get().code());
        return Optional.of(url);
    }

    /** The code of the sign-in this browser left for a client, when the provider's return is one. */
    public static Optional<String> oidcCodeIn(@Nullable HttpSession browser) {
        return browser != null && browser.getAttribute(ATTR_OIDC_CODE) instanceof String code
                ? Optional.of(code) : Optional.empty();
    }

    /**
     * Whether this provider's return is the one a client's sign-in left for this browser — its state
     * is the one kept in the client's session, not a sign-in of the browser's own begun since.
     */
    public static boolean isOidcReturn(@Nullable HttpSession browser, String realmId, String providerId,
                                       String state) {
        return oidcCodeIn(browser)
                .flatMap(code -> waiting(code, HandOffStep.OIDC))
                .filter(handOff -> handOff.realmId().equals(realmId))
                .map(handOff -> handOff.target().getAttribute(ApiSupport.oidcStateKey(realmId, providerId))
                        instanceof OidcService.AuthorizationRequest request && request.state().equals(state))
                .orElse(false);
    }

    /** The provider's return, for the client this browser signed in for — a refusal said here. */
    public static AuthResult oidcCallback(HttpSession browser, String providerId, String authorizationCode,
                                          String state) {
        try {
            return clientOidcCallback(browser, providerId, authorizationCode, state);
        } catch (RuntimeException e) {
            LogAPI.warnFor("T10", "HandOff", "[T10] OIDC return for a REST client refused for provider " + providerId
                    + ": " + e.getMessage());
            throw e;
        }
    }

    private static AuthResult clientOidcCallback(HttpSession browser, String providerId, String authorizationCode,
                                                 String state) {
        Optional<String> code = oidcCodeIn(browser);
        browser.removeAttribute(ATTR_OIDC_CODE);
        Optional<HandOffRegistry.HandOff> handOff = code.flatMap(typed -> waiting(typed, HandOffStep.OIDC));
        if (handOff.isEmpty()) {
            return new AuthResult.InvalidCredentials();
        }
        AuthResult result = Oidc.handleOidcCallback(handOff.get().realmId(), providerId, authorizationCode, state,
                handOff.get().target());
        settle(handOff.get(), result);
        if (handOff.get().status() != HandOffRegistry.Status.WAITING) {
            // Back from the provider with nothing left to do here: the page says so, once.
            browser.setAttribute(ATTR_FINISHED, Boolean.TRUE);
        }
        return result;
    }

    /**
     * Signs this browser into the client's account on the realm, for the arrival the client owes
     * (orders, registration steps) to be gone through here — the arrival view then shows it. Once it
     * is done, the browser is signed out again, unless it held that account already.
     */
    public static Lending lend(String code, HttpSession browser) {
        Optional<HandOffRegistry.HandOff> handOff = HandOffRegistry.byCode(code)
                .filter(found -> ARRIVAL.contains(found.step())
                        && found.status() == HandOffRegistry.Status.WAITING);
        if (handOff.isEmpty()) {
            return Lending.NOTHING_TO_DO;
        }
        String realmId = handOff.get().realmId();
        SecurityContext client = ApiSupport.securityContext(realmId, handOff.get().target());
        UserId account = client.getUser();
        // Held at its arrival: what the lending is for.
        if (!client.isSignedIn() || account == null) {
            return Lending.NOTHING_TO_DO;
        }
        SecurityContext here = ApiSupport.securityContext(realmId, browser);
        boolean signedInHere = !here.isSignedIn();
        if (!signedInHere && !account.idUser().equals(here.getUserId())) {
            return Lending.OTHER_ACCOUNT;
        }
        // What the client's login found waiting, found again for this browser: the arrival view
        // reads it from the session it runs in.
        ApiSupport.markPasswordExpired(browser, realmId, ApiSupport.isPasswordExpired(handOff.get().target(), realmId));
        ApiSupport.markSecondFactorDue(browser, realmId, ApiSupport.isSecondFactorDue(handOff.get().target(), realmId));
        AddressConfirmation.markOwed(realmId, browser, AddressConfirmation.isOwed(realmId, handOff.get().target()));
        Auth.notePendingAccountRequests(realmId, account.idUser(), browser);
        if (signedInHere) {
            // Signed in for the arrival only: held there, as the client is, until it is gone through.
            here.login(account, browser, true);
        }
        browser.setAttribute(ATTR_LENT + realmId, new Lent(handOff.get().code(), signedInHere));
        LogAPI.infoFor("T10", "HandOff", "[T10] Arrival of a REST client of " + realmId + " gone through in a browser.");
        return signedInHere ? Lending.LENT : Lending.ALREADY_SIGNED_IN;
    }

    /**
     * A hand-off was finished in this browser since it was last asked — once: the page says « done,
     * go back to your application ».
     */
    public static boolean consumeFinished(@Nullable HttpSession browser) {
        if (browser == null || browser.getAttribute(ATTR_FINISHED) == null) {
            return false;
        }
        browser.removeAttribute(ATTR_FINISHED);
        return true;
    }

    /** Called by Arrival#done: the arrival a browser went through for a client frees the client. */
    static void arrivalDone(String realmId, HttpSession browser) {
        if (browser == null || !(browser.getAttribute(ATTR_LENT + realmId) instanceof Lent lent)) {
            return;
        }
        browser.removeAttribute(ATTR_LENT + realmId);
        if (lent.signedInHere()) {
            Auth.logout(realmId, browser);
        }
        HandOffRegistry.byCode(lent.code()).ifPresent(handOff -> {
            ApiSupport.securityContext(realmId, handOff.target()).completeArrival(handOff.target());
            ApiSupport.markPasswordExpired(handOff.target(), realmId, false);
            ApiSupport.markSecondFactorDue(handOff.target(), realmId, false);
            AddressConfirmation.markOwed(realmId, handOff.target(), false);
            HandOffRegistry.done(handOff);
        });
        browser.setAttribute(ATTR_FINISHED, Boolean.TRUE);
    }

    /** The hand-off this code designates, waiting for this step. */
    private static Optional<HandOffRegistry.HandOff> waiting(String code, HandOffStep step) {
        return HandOffRegistry.byCode(code)
                .filter(handOff -> handOff.step() == step && handOff.status() == HandOffRegistry.Status.WAITING);
    }

    /**
     * What a sign-in done in the browser means for the client: signed in, it goes on — with the
     * arrival it owes, on the same code, when its realm names a page for it; refused for good, the
     * client hears why; a wrong answer leaves the browser to try again.
     */
    private static void settle(HandOffRegistry.HandOff handOff, AuthResult result) {
        switch (result) {
            case AuthResult.Success ignored -> goOn(handOff);
            case AuthResult.ArrivalRequired ignored -> goOn(handOff);
            case AuthResult.AwaitingOtp ignored -> HandOffRegistry.done(handOff);
            case AuthResult.Blocked ignored -> HandOffRegistry.failed(handOff, result);
            case AuthResult.LoginDisabled ignored -> HandOffRegistry.failed(handOff, result);
            case AuthResult.LinkRequired ignored -> HandOffRegistry.failed(handOff, result);
            case AuthResult.AwaitingValidation ignored -> HandOffRegistry.failed(handOff, result);
            case AuthResult.SystemDisabled ignored -> HandOffRegistry.failed(handOff, result);
            default -> {
                // Tried again from the same page.
            }
        }
    }

    /** Signed in: the arrival it owes next, on the same code, or done. */
    private static void goOn(HandOffRegistry.HandOff handOff) {
        String realmId = handOff.realmId();
        Optional<HandOffStep> next = Arrival.dueStep(realmId, handOff.target());
        if (next.isPresent() && Realms.handOffPages(realmId).containsKey(next.get())) {
            HandOffRegistry.open(realmId, handOff.target(), next.get());
            return;
        }
        HandOffRegistry.done(handOff);
    }
}
