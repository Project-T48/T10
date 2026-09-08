package com.projectt48.T10.security;

import com.projectt48.T10.view.AdminCenter;
import com.projectt48.T10.view.StartupView;
import com.projectt48.T10.view.homeView;
import com.projectt48.T10.view.loginView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The redirect decision that let unauthenticated visitors through.
 * <p>
 * {@code redirectToLogin} used to skip the redirect when the view the visitor came FROM was the
 * login page. For an unauthenticated visitor that is the ordinary situation — they are on the
 * login page — so the redirect meant to stop them simply did not happen, and the private view
 * rendered. It ran on every gate: expired session, allRealm, anonymous, awaiting 2FA, and blocked
 * account. The 2FA one was the sharpest: a visitor who had entered a correct password but no code
 * is by definition on the login view, so the second factor could be walked past.
 * <p>
 * It presented as intermittent — "one page in two" — and that is the tell. A decision that depends
 * only on the target cannot vary between two visits to the same page; one that consults where the
 * visitor came from can. These tests exist to keep the decision target-only.
 */
class LoginRedirectDecisionTest {

    @Test
    @DisplayName("A private view always redirects, whatever the visitor was looking at before")
    void privateViewsAlwaysRedirect() {
        // The signature takes the target and nothing else — there is no longer anywhere to put
        // the source. That is the fix, and this is what pins it.
        assertTrue(AccountSecurityFilter.mustRedirectToLogin(homeView.class));
        assertTrue(AccountSecurityFilter.mustRedirectToLogin(AdminCenter.class));
        assertTrue(AccountSecurityFilter.mustRedirectToLogin(StartupView.class));
        assertTrue(AccountSecurityFilter.mustRedirectToLogin(Object.class));
    }

    @Test
    @DisplayName("The login view itself never redirects to itself")
    void loginViewDoesNotRedirectToItself() {
        // The only exemption there has ever been a reason for: forwarding to login FROM login is
        // the infinite loop, and the target is what prevents it.
        assertFalse(AccountSecurityFilter.mustRedirectToLogin(loginView.class));
    }

    @Test
    @DisplayName("A subclass of the login view is treated as the login view")
    void loginSubclassIsExempt() {
        class CustomLogin extends loginView {
        }
        assertFalse(AccountSecurityFilter.mustRedirectToLogin(CustomLogin.class));
    }

    @Test
    @DisplayName("Whether to deny takes only the target — how to deny is a separate question")
    void denialDecisionTakesOnlyTheTarget() throws NoSuchMethodException {
        // The bug and its first fix were two halves of one confusion: WHETHER to deny and HOW to
        // deny were decided together.
        //
        //   - deciding WHETHER from the source let unauthenticated visitors straight through,
        //     because an unauthenticated visitor is on the login view by definition;
        //   - deciding HOW without the source left them stuck, because forwarding to the login
        //     view while it is already displayed completes no navigation: the private view is
        //     aborted and nothing re-renders.
        //
        // The separation is the fix. This method answers only "whether", and its signature is what
        // enforces that — there is no parameter through which the source could come back in.
        assertEquals(1, AccountSecurityFilter.class
                        .getDeclaredMethod("mustRedirectToLogin", Class.class)
                        .getParameterCount(),
                "Un second paramètre ici, et la question « faut-il refuser » redevient contextuelle");
    }
}
