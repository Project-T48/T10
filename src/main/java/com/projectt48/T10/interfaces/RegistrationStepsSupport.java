package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.RegistrationStep;

import java.util.List;

/**
 * What a realm asks for on top of the account T10 knows how to build — declared on the realm's own
 * class, with everything else it declares.
 */
public interface RegistrationStepsSupport {

    /** The steps this realm asks for, in the order they are shown. */
    default List<RegistrationStep> registrationSteps() {
        return List.of();
    }
}
