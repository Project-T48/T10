package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CredentialCheck;
import com.projectt48.T10.enums.OidcLinkResult;
import com.projectt48.T10.exceptions.SecretRequiredException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.exceptions.IdentityProofRefusedException;
import com.projectt48.T10.records.OidcDiscovery;
import com.projectt48.T10.records.OidcIdentity;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.OidcProviderRequest;
import com.projectt48.T10.records.OidcSignIn;
import com.projectt48.T10.service.OidcService;
import com.projectt48.T10.service.RgpdService;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import com.projectt48.globalEncryptCore.enumClass.enumJwsAlgorithm;
import com.projectt48.globalEncryptVector.api.certificate.jsonWebKeySet;
import com.projectt48.globalEncryptVector.api.certificate.jwsSigner;
import com.projectt48.globalEncryptVector.api.certificate.jwtClaims;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A provider's return, end to end against a provider served here: which account its identity opens
 * (the link, then a verified address, never an unverified one), linking from Mon compte, and what a
 * sign-out leaves for the next visit.
 */
@Tag("authentication")
@Tag("slow")
class OidcFederationTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String REDIRECT = "https://localhost/oidc-callback";

    private HttpServer server;
    private String issuer;
    private String providerId;
    private final jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.RS256);
    /** What the provider says about the person signing in now; the nonce is added at the exchange. */
    private final AtomicReference<Map<String, Object>> person = new AtomicReference<>();
    private final AtomicReference<String> nonce = new AtomicReference<>();

    @BeforeEach
    void startProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        serve("/.well-known/openid-configuration", () -> """
                {"issuer": "%s", "authorization_endpoint": "%s/authorize", "token_endpoint": "%s/token",
                 "jwks_uri": "%s/jwks", "end_session_endpoint": "%s/logout"}
                """.formatted(issuer, issuer, issuer, issuer, issuer));
        serve("/jwks", () -> jsonWebKeySet.of(keys.publicKey()).toJson());
        serve("/token", () -> "{\"access_token\": \"access\", \"id_token\": \"" + idToken() + "\"}");
        providerId = "p" + UUID.randomUUID().toString().substring(0, 8);
        // Silence on verification is accepted for a new account: only an existing one needs it said.
        Oidc.registerOidcProvider(HOST_REALM, OidcProviderRequest.of(providerId, issuer, "client-id", "client-secret")
                .withDisplayName("Essai").withRequireEmailVerified(false));
    }

    @AfterEach
    void stopProvider() {
        AppContext.get().unregisterOidcProvider(HOST_REALM, providerId);
        server.stop(0);
    }

    private void serve(String path, java.util.function.Supplier<String> body) {
        server.createContext(path, exchange -> {
            byte[] payload = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
    }

    private String idToken() {
        jwtClaims.builder claims = jwtClaims.builder().issuer(issuer).audience("client-id").nonce(nonce.get())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        person.get().forEach((name, value) -> {
            if (name.equals("sub")) {
                claims.subject(value.toString());
            } else {
                claims.claim(name, value);
            }
        });
        return keys.sign(claims.build());
    }

    /** One return of the provider, as {@code claims} say, in {@code session}. */
    private AuthResult signIn(HttpSession session, Map<String, Object> claims) {
        Oidc.buildOidcAuthorizationUrl(HOST_REALM, providerId, REDIRECT, session);
        return returnFromProvider(session, claims, () -> Oidc.handleOidcCallback(HOST_REALM, providerId, "code",
                stateOf(session), session));
    }

    private <T> T returnFromProvider(HttpSession session, Map<String, Object> claims, java.util.function.Supplier<T> call) {
        OidcService.AuthorizationRequest request = (OidcService.AuthorizationRequest)
                session.getAttribute(ApiSupport.oidcStateKey(HOST_REALM, providerId));
        nonce.set(request.nonce());
        person.set(claims);
        return call.get();
    }

    private String stateOf(HttpSession session) {
        return ((OidcService.AuthorizationRequest) session.getAttribute(ApiSupport.oidcStateKey(HOST_REALM, providerId)))
                .state();
    }

    private static String address() {
        return "oidc-" + UUID.randomUUID() + "@example.com";
    }

    private static Map<String, Object> said(String subject, String email, Boolean verified) {
        Map<String, Object> claims = new java.util.HashMap<>();
        claims.put("sub", subject);
        claims.put("email", email);
        if (verified != null) {
            claims.put("email_verified", verified);
        }
        return claims;
    }

    private OidcIdentity identity(String subject) {
        return new OidcIdentity(issuer, subject, providerId);
    }

    private static String account(String email) {
        return Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
    }

    @Test
    @DisplayName("A new address gets its account, linked: the provider changing the address later opens the same one")
    void newAccountIsLinkedAndFollowsTheSubject() {
        String subject = "sub-" + UUID.randomUUID();
        AuthResult.Success first = accepted(signIn(new FakeHttpSession(), said(subject, address(), true)));

        // Same person, another address at the provider: the link, not the address, decides.
        AuthResult.Success again = accepted(signIn(new FakeHttpSession(), said(subject, address(), false)));

        assertEquals(first.idUser(), again.idUser());
        assertNotNull(AppContext.get().getOidcLinkService().find(HOST_REALM, identity(subject)).orElseThrow()
                .lastUsedAt(), "A sign-in through the link is noted");
    }

    @Test
    @DisplayName("An existing account is opened, and linked, when the provider says it verified the address")
    void verifiedAddressLinksTheExistingAccount() {
        String email = address();
        String idUser = account(email);
        String subject = "sub-" + UUID.randomUUID();

        AuthResult.Success success = accepted(signIn(new FakeHttpSession(), said(subject, email, true)));

        assertEquals(idUser, success.idUser());
        assertEquals(idUser, AppContext.get().getOidcLinkService().find(HOST_REALM, identity(subject))
                .orElseThrow().idUser());
    }

    @Test
    @DisplayName("An existing account is not opened when the provider does not say it verified the address")
    void unverifiedAddressRequiresLinking() {
        String email = address();
        account(email);
        String subject = "sub-" + UUID.randomUUID();
        HttpSession session = new FakeHttpSession();

        // Neither silence nor "false": a provider letting anyone claim this address would open it.
        assertInstanceOf(AuthResult.LinkRequired.class, signIn(session, said(subject, email, null)));
        assertInstanceOf(AuthResult.LinkRequired.class, signIn(session, said(subject, email, false)));

        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertTrue(AppContext.get().getOidcLinkService().find(HOST_REALM, identity(subject)).isEmpty());
    }

    @Test
    @DisplayName("Mon compte links a provider with the password, after which it opens the account, and no other can take it")
    void linkingFromMonCompte() {
        String email = address();
        String idUser = account(email);
        String subject = "sub-" + UUID.randomUUID();
        HttpSession session = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, session), HOST_REALM, session);

        assertTrue(Oidc.startLinking(HOST_REALM, providerId, PASSWORD, REDIRECT, session).isPresent());
        assertTrue(Oidc.isLinking(HOST_REALM, providerId, session));
        OidcLinkResult linked = returnFromProvider(session, said(subject, "elsewhere-" + email, false),
                () -> Oidc.handleOidcLink(HOST_REALM, providerId, "code", stateOf(session), session));

        assertEquals(OidcLinkResult.LINKED, linked);
        assertEquals(OidcLinkResult.LINKED, Oidc.consumeLinkResult(HOST_REALM, session).orElseThrow());
        assertEquals(1, Oidc.myLinks(HOST_REALM, session).size());

        // Now it opens the account, whatever address the provider reports.
        AuthResult.Success success = accepted(signIn(new FakeHttpSession(), said(subject, address(), null)));
        assertEquals(idUser, success.idUser());

        // Another account trying to link the same identity is told it belongs elsewhere.
        String otherEmail = address();
        account(otherEmail);
        HttpSession other = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, otherEmail, PASSWORD, null, null, other), HOST_REALM, other);
        Oidc.startLinking(HOST_REALM, providerId, PASSWORD, REDIRECT, other).orElseThrow();
        assertEquals(OidcLinkResult.LINKED_ELSEWHERE, returnFromProvider(other, said(subject, otherEmail, true),
                () -> Oidc.handleOidcLink(HOST_REALM, providerId, "code", stateOf(other), other)));

        // Last: a wrong password makes the next attempts wait (BruteForceGuard).
        assertTrue(Oidc.startLinking(HOST_REALM, providerId, "MauvaisMotDePasse1!", REDIRECT, session).isEmpty());
        assertFalse(Oidc.isLinking(HOST_REALM, providerId, session), "A wrong password starts nothing");
    }

    @Test
    @DisplayName("A linking whose return arrives in a session signed in as someone else links nothing")
    void linkingReturnToAnotherAccountFails() {
        String email = address();
        account(email);
        HttpSession session = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, session), HOST_REALM, session);
        Oidc.startLinking(HOST_REALM, providerId, PASSWORD, REDIRECT, session).orElseThrow();
        Auth.logout(HOST_REALM, session);

        String subject = "sub-" + UUID.randomUUID();
        assertEquals(OidcLinkResult.FAILED, returnFromProvider(session, said(subject, email, true),
                () -> Oidc.handleOidcLink(HOST_REALM, providerId, "code", stateOf(session), session)));
        assertTrue(AppContext.get().getOidcLinkService().find(HOST_REALM, identity(subject)).isEmpty());
    }

    @Test
    @DisplayName("Unlinking takes a rescue key; the provider's next return is then a first arrival again")
    void unlinkingNeedsARescueKey() {
        String email = address();
        account(email);
        String subject = "sub-" + UUID.randomUUID();
        signIn(new FakeHttpSession(), said(subject, email, true));
        HttpSession session = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, session), HOST_REALM, session);

        assertThrows(IdentityProofRefusedException.class,
                () -> Oidc.unlink(HOST_REALM, issuer, subject, "not-a-key", session));
        assertTrue(Oidc.unlink(HOST_REALM, issuer, subject, rescueKeyOf(HOST_REALM, session), session));

        assertInstanceOf(AuthResult.LinkRequired.class, signIn(new FakeHttpSession(), said(subject, email, null)));
    }

    @Test
    @DisplayName("Erasing the account erases its links")
    void erasureRemovesTheLinks() {
        String subject = "sub-" + UUID.randomUUID();
        AuthResult.Success success = accepted(signIn(new FakeHttpSession(), said(subject, address(), true)));

        RgpdService.deleteRealm(HOST_REALM, success.idUser());

        assertTrue(AppContext.get().getOidcLinkService().find(HOST_REALM, identity(subject)).isEmpty());
    }

    @Test
    @DisplayName("The sign-in is remembered for « Continuer en tant que », and signs out at the provider only when set to")
    void signInIsRememberedAndEndsAtTheProviderWhenSet() {
        HttpSession session = new FakeHttpSession();
        String email = address();
        accepted(signIn(session, said("sub-" + UUID.randomUUID(), email, true)));

        OidcSignIn signIn = Oidc.lastSignIn(HOST_REALM, session).orElseThrow();
        assertEquals(providerId, signIn.providerId());
        assertEquals(email, signIn.accountLabel());
        assertNotNull(signIn.idToken());

        List<OidcSignIn> signIns = Oidc.signInsOf(session);
        assertTrue(Oidc.endSessions(signIns, "https://localhost/login").isEmpty(), "Off by default");

        Oidc.registerOidcProvider(HOST_REALM, OidcProviderRequest.of(providerId, issuer, "client-id", "client-secret")
                .withDisplayName("Essai").withRequireEmailVerified(false).withLogoutAtProvider(true));
        Oidc.EndSession end = Oidc.endSessions(signIns, "https://localhost/login").orElseThrow();
        assertTrue(end.url().startsWith(issuer + "/logout?client_id=client-id"));
        assertTrue(end.url().contains("id_token_hint=" + signIn.idToken()));

        // What the browser keeps after signing out: who, never the token — and nothing for a
        // provider whose own session was ended too, which will ask anyway.
        HttpSession fresh = new FakeHttpSession();
        Oidc.rememberAfterSignOut(fresh, signIns, java.util.Optional.empty());
        assertNull(Oidc.lastSignIn(HOST_REALM, fresh).orElseThrow().idToken());

        Oidc.rememberAfterSignOut(session, signIns, java.util.Optional.of(end));
        assertTrue(Oidc.lastSignIn(HOST_REALM, session).isEmpty());
    }

    @Test
    @DisplayName("« Autre compte » asks the provider to let the person choose")
    void anotherAccountAsksToChoose() {
        String url = Oidc.buildOidcAuthorizationUrl(HOST_REALM, providerId, REDIRECT, new FakeHttpSession(), true);
        assertTrue(url.contains("&prompt=select_account"));
    }

    @Test
    @DisplayName("A provider registered before its discovery was kept is discovered again at its first use")
    void oldProviderIsDiscoveredAgain() {
        OidcProviderConfig discovered = AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow();
        // As a 0.0.155 row reads: nothing beyond the endpoints.
        AppContext.get().registerOidcProvider(HOST_REALM, discovered.withDiscovery(null));
        assertNull(AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow().discovery());

        OidcProviderConfig used = ApiSupport.requireOidcProvider(HOST_REALM, providerId);

        assertEquals(OidcDiscovery.CLIENT_SECRET_BASIC, used.discovery().tokenEndpointAuthMethod());
        assertEquals(issuer + "/logout", used.discovery().endSessionEndpoint());
        assertNotNull(AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow().discovery(),
                "Stored, so the next start does not ask again");
    }

    @Test
    @DisplayName("A secret left empty is the one kept for this provider's address — never sent to another")
    void emptySecretIsTheOneKept() {
        Oidc.registerOidcProvider(HOST_REALM, OidcProviderRequest.of(providerId, issuer, "client-id", "").withDisplayName("Renamed"));

        OidcProviderConfig kept = Oidc.getOidcProvider(HOST_REALM, providerId).orElseThrow();
        assertEquals("Renamed", kept.displayName());
        assertNull(kept.clientSecret());
        assertTrue(Oidc.hasClientSecret(HOST_REALM, providerId));
        assertEquals("client-secret", AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow().clientSecret());
        person.set(Map.of("sub", "nobody"));
        nonce.set("unused");
        assertEquals(CredentialCheck.ACCEPTED, Oidc.tryProvider(HOST_REALM, OidcProviderRequest.of(providerId, issuer, "client-id", "")));
        assertThrows(SecretRequiredException.class,
                () -> Oidc.tryProvider(HOST_REALM, OidcProviderRequest.of(providerId, "http://127.0.0.1:1/other", "client-id", "")));
        assertThrows(SecretRequiredException.class,
                () -> Oidc.tryProvider(HOST_REALM, OidcProviderRequest.of("never-registered", issuer, "client-id", null)));
    }
}
