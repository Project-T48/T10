package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.NewAccount;

/**
 * What a component declared by {@link RegistrationStepsSupport} implements, so T10 can hand it the
 * account it is completing and be told when it is done. The class is public and has a public
 * constructor without arguments: a realm declaring anything else is refused when it registers.
 */
public interface RegistrationStepView {

    /**
     * Hands over the account being completed.
     *
     * @param account the account that exists and is waiting on this step
     * @param onComplete call it when the step is finished. It may be called from inside this method
     *                   (an account whose data is already there): T10 then shows what comes next once
     *                   the step has been opened. Calling it twice is the same as calling it once.
     */
    void initialise(NewAccount account, Runnable onComplete);
}
