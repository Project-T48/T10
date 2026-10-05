package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.RegistrationStepView;
import com.projectt48.T10.records.NewAccount;
import com.projectt48.T10.records.RegistrationStep;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;

import java.util.List;
import java.util.Locale;

/**
 * A host realm that declares registration steps, one required and one optional — see
 * AppContextTestBase#registerStepsHostRealm. Its steps exist to be named: their class name is their
 * whole identity.
 */
public class T17 implements FullRealmDefinition {

    public static class Profile extends VerticalLayout implements RegistrationStepView {
        @Override
        public void initialise(NewAccount account, Runnable onComplete) {
        }
    }

    public static class Newsletter extends VerticalLayout implements RegistrationStepView {
        @Override
        public void initialise(NewAccount account, Runnable onComplete) {
        }
    }

    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE, Locale.US);
    }

    @Override
    public List<RegistrationStep> registrationSteps() {
        return List.of(RegistrationStep.required(Profile.class),
                RegistrationStep.optional(Newsletter.class).titled("hostTexts", "NewsletterTitle"));
    }
}
