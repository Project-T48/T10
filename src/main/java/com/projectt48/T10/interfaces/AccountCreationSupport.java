package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.NewAccount;
import com.vaadin.flow.component.Component;

/**
 * Lets a realm add ONE extra step to self-registration, shown after T10's own creation form has
 * done its work — typically to collect application-specific profile data that T10 has no business
 * modelling itself.
 * <p>
 * It runs at the very end of the flow: the account exists, its rescue keys have been generated and
 * shown, and OTP (if the visitor enabled it) is already configured. That ordering is deliberate —
 * the step therefore cannot fail account creation, and cannot be used to gate it. If the host needs
 * the extra data to be mandatory, it has to enforce that on its own pages afterwards; T10 will not
 * hold a created account hostage to a host form, because a visitor who abandons the step would
 * otherwise be left with an account they can log into but never finish.
 * <p>
 * Defaults to {@code null} — a realm that ignores this interface keeps the standard flow, going
 * straight back to the login step.
 * <p>
 * As with {@link ViewHeaderFooterSupport}, return a NEW component per call (the realm definition is a
 * shared singleton), and expect T10 to fall back to the login step if this throws: the account is
 * already created by then, so a broken host step must not strand the visitor.
 */
public interface AccountCreationSupport {

    /**
     * The extra step to display, or null to go straight back to the login step.
     *
     * @param account    the account that was just created
     * @param onComplete call this when the step is done — T10 then returns to the login step.
     *                   A step that never calls it leaves the visitor on the step, which is a
     *                   legitimate choice only if it navigates away itself.
     */
    default Component createPostRegistrationStep(NewAccount account, Runnable onComplete) {
        return null;
    }
}
