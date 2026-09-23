package com.projectt48.T10.security;

import com.projectt48.T10.view.AdminCenter;
import com.projectt48.T10.view.StartupView;
import com.projectt48.T10.view.homeView;
import com.projectt48.T10.view.loginView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The redirect decision that let unauthenticated visitors through. */
@Tag("access")
class LoginRedirectDecisionTest {

    @Test
    @DisplayName("A private view always redirects, whatever the visitor was looking at before")
    void privateViewsAlwaysRedirect() {
        // The signature takes the target and nothing else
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
        assertEquals(1, AccountSecurityFilter.class
                        .getDeclaredMethod("mustRedirectToLogin", Class.class)
                        .getParameterCount(),
                "Un second paramètre ici, et la question « faut-il refuser » redevient contextuelle");
    }
}
