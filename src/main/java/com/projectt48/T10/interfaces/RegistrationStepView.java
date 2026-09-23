package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.NewAccount;

/**
 * What a component declared by {@link RegistrationStepsSupport} implements, so T10 can hand it the
 * account it is completing and be told when it is done.
 */
public interface RegistrationStepView {

    /**
     * Hands over the account being completed.
     *
     * @param account the account that exists and is waiting on this step
     * @param onComplete call it when the step is finished.
     */
    void initialise(NewAccount account, Runnable onComplete);
}
