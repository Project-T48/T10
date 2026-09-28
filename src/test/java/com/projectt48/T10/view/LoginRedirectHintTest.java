package com.projectt48.T10.view;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The requested page as the login page names it: a hint, never the parameters it carried. */
@Tag("access")
class LoginRedirectHintTest {

    @Test
    @DisplayName("The page asked for is shown by its path, without query nor fragment")
    void onlyThePathIsShown() {
        assertEquals("/notes", LoginView.asPath("notes"));
        assertEquals("/files", LoginView.asPath("files?essai=oidc"));
        // A parameter can carry a code or a token: it never reaches the screen.
        assertEquals("/retour", LoginView.asPath("retour?code=abc&token=xyz#fin"));
        assertEquals("/page", LoginView.asPath("/page#section"));
    }
}
