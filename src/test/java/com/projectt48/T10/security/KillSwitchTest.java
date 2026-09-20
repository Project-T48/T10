package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.functions.T10Version;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The operator kill switch and the version reporting it depends on.
 * <p>
 * The switch resolves {@code -Dt10.disabled} once at class initialization — that is the design,
 * not an oversight: a switch that could be flipped at runtime is a switch an attacker who reached
 * the process could flip back. The consequence for tests is that the engaged state cannot be
 * exercised in this JVM without disabling authentication for every other test class, so what is
 * tested here is the parsing table (pure, and where the actual mistakes live) plus the guarantee
 * that an ordinary run is NOT disabled.
 */
class KillSwitchTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @Test
    @DisabledIfSystemProperty(named = KillSwitch.PROPERTY, matches = ".*",
            disabledReason = "Le run porte volontairement -Dt10.disabled : voir engagedRefusesEverything")
    @DisplayName("An ordinary run has the switch off and authenticates normally")
    void offByDefault() {
        assertFalse(KillSwitch.isEngaged(), "Aucun -Dt10.disabled n'est posé sur ce run de test");
        assertNull(KillSwitch.reason(), "Pas de raison tant que le coupe-circuit est levé");

        HttpSession session = new FakeHttpSession();
        String email = "killswitch-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();

        assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    @Test
    @DisplayName("An absent flag is the only thing that means 'off' implicitly")
    void absentFlagIsOff() {
        assertFalse(KillSwitch.isEngagedValue(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "off", "No", "  false  "})
    @DisplayName("Only the explicit negatives count as off")
    void explicitNegativesAreOff(String raw) {
        // A deployment template carrying -Dt10.disabled=false must behave the way it reads,
        // rather than disabling the installation because the property is merely present.
        assertFalse(KillSwitch.isEngagedValue(raw), raw);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "true", "CVE-2026-1234", "faille OIDC, correctif vendredi", "0"})
    @DisplayName("Anything else engages it, including an empty value")
    void anythingElseEngages(String raw) {
        // An operator in a hurry writes -Dt10.disabled with no value at all. Treating that as
        // "off" would be the worst possible reading of their intent.
        assertTrue(KillSwitch.isEngagedValue(raw), raw);
    }

    @Test
    @DisplayName("An empty value still yields a stated reason rather than a blank one")
    void emptyValueGetsAPlaceholderReason() {
        assertEquals("aucune raison fournie", KillSwitch.reasonOf(""));
        assertEquals("aucune raison fournie", KillSwitch.reasonOf("   "));
        assertEquals("CVE-2026-1234", KillSwitch.reasonOf("  CVE-2026-1234  "));
    }

    /**
     * The engaged half, which needs the flag on the JVM and therefore cannot run alongside the
     * rest — it would disable authentication for every other test class. Skipped by default;
     * run it deliberately with:
     * <pre>mvn -o test -Dtest=KillSwitchTest -DargLine=-Dt10.disabled=verification</pre>
     */
    @Test
    @EnabledIfSystemProperty(named = KillSwitch.PROPERTY, matches = ".*")
    @DisplayName("With the flag set, every credential path refuses and no account can be created")
    void engagedRefusesEverything() {
        assertTrue(KillSwitch.isEngaged());
        assertEquals("verification", KillSwitch.reason());

        HttpSession session = new FakeHttpSession();

        // Creation is barred, so the installation cannot accumulate accounts through whatever
        // flaw the switch was engaged for.
        assertTrue(Accounts.registerAccount(HOST_REALM, "refuse-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).isEmpty());

        // And the credential paths refuse before touching the database or the rate limiter.
        assertInstanceOf(AuthResult.SystemDisabled.class,
                Auth.login(HOST_REALM, "quelquun@example.com", PASSWORD, null, null, session));
        assertInstanceOf(AuthResult.SystemDisabled.class,
                Auth.verifyOtp(HOST_REALM, "000000", null, null, session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("The build reports its own Maven version, not the unfiltered placeholder")
    void versionIsResolved() {
        String version = T10Version.version();

        assertNotEquals("inconnue", version, "app.properties doit être filtré par Maven");
        assertFalse(version.startsWith("${"),
                "Un ${project.version} non filtré serait pire qu'une version inconnue");
        assertTrue(version.matches("\\d+\\.\\d+.*"), "Version inattendue : " + version);
    }

    @Test
    @DisplayName("The build reports its artifact name")
    void nameIsResolved() {
        assertNotEquals("inconnue", T10Version.name());
    }
}
