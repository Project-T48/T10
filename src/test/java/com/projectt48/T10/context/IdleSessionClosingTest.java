package com.projectt48.T10.context;

import com.vaadin.flow.server.Constants;
import com.vaadin.flow.server.InitParameters;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The setting without which the whole session-timeout feature does nothing.
 * <p>
 * Vaadin heartbeats every UI every five minutes by default, and each heartbeat touches the HTTP
 * session — so {@code maxInactiveInterval} is refreshed before it can elapse and a session with an
 * open tab never expires, whatever SessionPolicy computed. {@code closeIdleSessions} (Vaadin
 * default: false) is what lets the timeout actually fire.
 * <p>
 * This is exactly the kind of defect no unit test catches on its own: every piece was correct in
 * isolation, and the feature was inert end to end.
 */
class IdleSessionClosingTest {

    private static final String PROPERTY =
            Constants.VAADIN_PREFIX + InitParameters.SERVLET_PARAMETER_CLOSE_IDLE_SESSIONS;

    private String previous;

    @BeforeEach
    void rememberAndClear() {
        previous = System.getProperty(PROPERTY);
        System.clearProperty(PROPERTY);
    }

    @AfterEach
    void restore() {
        // Process-wide state: leaving it set would change what every later test class observes.
        if (previous == null) {
            System.clearProperty(PROPERTY);
        } else {
            System.setProperty(PROPERTY, previous);
        }
    }

    @Test
    @DisplayName("The property resolves to the name Vaadin actually reads")
    void propertyNameMatchesVaadin() {
        // AbstractPropertyConfiguration looks up System.getProperty("vaadin." + parameterName).
        // Getting this string wrong would fail silently — the timeout would simply stay inert.
        assertEquals("vaadin.closeIdleSessions", PROPERTY);
    }

    @Test
    @DisplayName("With nothing configured, T10 turns idle session closing on")
    void filledInWhenAbsent() {
        AppLifecycleObserver.enableIdleSessionClosing();

        assertEquals("true", System.getProperty(PROPERTY),
                "Sans cela, le battement Vaadin maintient la session en vie indéfiniment");
    }

    @Test
    @DisplayName("A host that disabled it keeps its choice")
    void hostChoiceWins() {
        System.setProperty(PROPERTY, "false");

        AppLifecycleObserver.enableIdleSessionClosing();

        assertEquals("false", System.getProperty(PROPERTY),
                "T10 comble un vide, il ne contredit pas une décision de l'hôte");
    }

    @Test
    @DisplayName("Calling it twice changes nothing")
    void isIdempotent() {
        AppLifecycleObserver.enableIdleSessionClosing();
        AppLifecycleObserver.enableIdleSessionClosing();

        assertEquals("true", System.getProperty(PROPERTY));
    }
}
