package com.projectt48.T10.security;

import com.projectt48.T10.testing.FakeHttp;
import com.vaadin.flow.server.InitParameters;
import com.vaadin.flow.server.VaadinServlet;
import jakarta.servlet.http.HttpServlet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The Vaadin setting T10 fills in when the host left it unset, and leaves alone when it did not.
 * <p>
 * The heartbeat interval shows up in no test of the feature it serves, and matters end to end: it
 * bounds how long a tab whose realm closed keeps showing a private page. closeIdleSessions is checked
 * the other way round — T10 must not set it, or Vaadin's idle clock races the realms' own expiry
 * (see VaadinDefaults).
 */
class VaadinDefaultsTest {

    private static final String CLOSE = "vaadin." + InitParameters.SERVLET_PARAMETER_CLOSE_IDLE_SESSIONS;
    private static final String HEARTBEAT = VaadinDefaults.HEARTBEAT_INTERVAL.systemProperty();

    private String previousClose;
    private String previousHeartbeat;

    @BeforeEach
    void rememberAndClear() {
        previousClose = System.getProperty(CLOSE);
        previousHeartbeat = System.getProperty(HEARTBEAT);
        System.clearProperty(CLOSE);
        System.clearProperty(HEARTBEAT);
    }

    @AfterEach
    void restore() {
        // Process-wide state: leaving it set would change what every later test class observes.
        restore(CLOSE, previousClose);
        restore(HEARTBEAT, previousHeartbeat);
    }

    private static void restore(String property, String value) {
        if (value == null) {
            System.clearProperty(property);
        } else {
            System.setProperty(property, value);
        }
    }

    @Test
    @DisplayName("The property resolves to the name Vaadin actually reads")
    void propertyNameMatchesVaadin() {
        // AbstractPropertyConfiguration looks up System.getProperty("vaadin." + parameterName). A
        // wrong name would fail silently: the setting would simply never apply.
        assertEquals("vaadin.heartbeatInterval", HEARTBEAT);
    }

    @Test
    @DisplayName("With nothing configured, T10 beats every minute")
    void filledInWhenAbsent() {
        VaadinDefaults.fillGaps(new FakeHttp.Context().build());

        assertEquals("60", System.getProperty(HEARTBEAT));
    }

    @Test
    @DisplayName("T10 leaves closeIdleSessions unset")
    void closeIdleSessionsIsNotSet() {
        VaadinDefaults.fillGaps(new FakeHttp.Context().build());
        VaadinDefaults.fillGaps(null);

        assertEquals("vaadin.closeIdleSessions", CLOSE);
        assertNull(System.getProperty(CLOSE));
    }

    @Test
    @DisplayName("A system property set by the host wins")
    void hostSystemPropertyWins() {
        System.setProperty(HEARTBEAT, "300");

        VaadinDefaults.fillGaps(new FakeHttp.Context().build());

        assertEquals("300", System.getProperty(HEARTBEAT));
    }

    @Test
    @DisplayName("A context parameter set by the host wins")
    void hostContextParameterWins() {
        VaadinDefaults.fillGaps(new FakeHttp.Context().contextParam("heartbeatInterval", "120").build());

        // No system property: it would outrank the host's parameter in Vaadin's lookup.
        assertNull(System.getProperty(HEARTBEAT));
    }

    @Test
    @DisplayName("An init parameter on the Vaadin servlet wins")
    void hostServletParameterWins() {
        VaadinDefaults.fillGaps(new FakeHttp.Context()
                .servlet("vaadinServlet", VaadinServlet.class, Map.of("heartbeatInterval", "120"))
                .build());

        assertNull(System.getProperty(HEARTBEAT));
    }

    @Test
    @DisplayName("An init parameter on another servlet does not count")
    void otherServletParameterIsIgnored() {
        VaadinDefaults.fillGaps(new FakeHttp.Context()
                .servlet("other", HttpServlet.class, Map.of("heartbeatInterval", "120"))
                .build());

        assertEquals("60", System.getProperty(HEARTBEAT));
    }

    @Test
    @DisplayName("Without a servlet context, the system properties alone decide")
    void withoutContext() {
        VaadinDefaults.fillGaps(null);

        assertEquals("60", System.getProperty(HEARTBEAT));
    }

    @Test
    @DisplayName("Calling it twice changes nothing")
    void isIdempotent() {
        VaadinDefaults.fillGaps(null);
        VaadinDefaults.fillGaps(null);

        assertEquals("60", System.getProperty(HEARTBEAT));
    }
}
