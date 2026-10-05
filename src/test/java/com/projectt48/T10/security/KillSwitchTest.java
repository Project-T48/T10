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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The operator kill switch and the version reporting it depends on. */
@Tag("access")
class KillSwitchTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @Test
    @DisabledIfSystemProperty(named = KillSwitch.PROPERTY, matches = ".*",
            disabledReason = "The run deliberately carries -Dt10.disabled: see engagedRefusesEverything")
    @DisplayName("An ordinary run has the switch off and authenticates normally")
    void offByDefault() {
        assertFalse(KillSwitch.isEngaged(), "No -Dt10.disabled is set on this test run");
        assertNull(KillSwitch.reason(), "No reason as long as the switch is lifted");

        HttpSession session = new FakeHttpSession();
        String email = "killswitch-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();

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
        // A deployment template carrying -Dt10.disabled=false must behave the way it reads, rather
        // than disabling the installation because the property is merely present.
        assertFalse(KillSwitch.isEngagedValue(raw), raw);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "true", "CVE-2026-1234", "OIDC flaw, fix on Friday", "0"})
    @DisplayName("Anything else engages it, including an empty value")
    void anythingElseEngages(String raw) {
        // An operator in a hurry writes -Dt10.disabled with no value at all.
        assertTrue(KillSwitch.isEngagedValue(raw), raw);
    }

    @Test
    @DisplayName("An empty value still yields a stated reason rather than a blank one")
    void emptyValueGetsAPlaceholderReason() {
        assertEquals("no reason given", KillSwitch.reasonOf(""));
        assertEquals("no reason given", KillSwitch.reasonOf("   "));
        assertEquals("CVE-2026-1234", KillSwitch.reasonOf("  CVE-2026-1234  "));
    }

    /**
     * The engaged half, which needs the flag on the JVM and therefore cannot run alongside the rest
     * — it would disable authentication for every other test class.
     */
    @Test
    @EnabledIfSystemProperty(named = KillSwitch.PROPERTY, matches = ".*")
    @DisplayName("With the flag set, every credential path refuses and no account can be created")
    void engagedRefusesEverything() {
        assertTrue(KillSwitch.isEngaged());
        assertEquals("verification", KillSwitch.reason());

        HttpSession session = new FakeHttpSession();

        // Creation is barred, so the installation cannot accumulate accounts through whatever flaw
        // the switch was engaged for.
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

        assertNotEquals("unknown", version, "app.properties must be filtered by Maven");
        assertFalse(version.startsWith("${"),
                "An unfiltered ${project.version} would be worse than an unknown version");
        assertTrue(version.matches("\\d+\\.\\d+.*"), "Unexpected version: " + version);
    }

    @Test
    @DisplayName("The build reports its artifact name")
    void nameIsResolved() {
        assertNotEquals("unknown", T10Version.name());
    }
}
