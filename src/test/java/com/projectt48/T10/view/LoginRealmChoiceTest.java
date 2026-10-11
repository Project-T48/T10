package com.projectt48.T10.view;

import com.projectt48.T10.security.TargetUrlCache;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which realm the login shows when the one it would show is already signed in. */
@Tag("authentication")
class LoginRealmChoiceTest {

    private static final List<String> REALMS = List.of("Alpha", "Beta", "Gamma");

    @Test
    @DisplayName("The login opened with nothing asked, the default realm open: the first realm not yet open")
    void openDefaultRealmGivesTheNextOne() {
        assertEquals(Optional.of("Beta"), LoginView.realmToSignInto("Alpha", REALMS, Set.of("Alpha")::contains, Map.of()));
        assertEquals(Optional.of("Gamma"), LoginView.realmToSignInto("Alpha", REALMS, Set.of("Alpha", "Beta")::contains, Map.of()));
    }

    @Test
    @DisplayName("A page asked for under a realm not yet open says which login the visitor is after")
    void waitingPageChoosesTheRealm() {
        assertEquals(Optional.of("Gamma"), LoginView.realmToSignInto("Alpha", REALMS, Set.of("Alpha")::contains,
                Map.of("Gamma", "/gamma")));
    }

    @Test
    @DisplayName("Nothing changes when the realm shown is not open, a page waits for it, or every realm is open")
    void otherwiseTheLoginKeepsItsAnswer() {
        assertEquals(Optional.empty(), LoginView.realmToSignInto("Alpha", REALMS, Set.<String>of()::contains, Map.of()));
        assertEquals(Optional.empty(), LoginView.realmToSignInto("Alpha", REALMS, Set.of("Alpha")::contains,
                Map.of("Alpha", "/notes")));
        assertEquals(Optional.empty(), LoginView.realmToSignInto("Alpha", REALMS, Set.of("Alpha")::contains,
                Map.of(TargetUrlCache.ANY_REALM, "/adminCenter")));
        assertEquals(Optional.empty(), LoginView.realmToSignInto("Alpha", REALMS, Set.copyOf(REALMS)::contains, Map.of()));
    }
}
