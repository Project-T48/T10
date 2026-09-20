package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.NewAccount;

/**
 * What a component declared by {@link RegistrationStepsSupport} implements, so T10 can hand it the account
 * it is completing and be told when it is done.
 * <p>
 * T10 builds it with its no-argument constructor — it is a Vaadin component like any other, and its
 * constructor runs inside a Vaadin request, so it may read the session, translate, and everything
 * else a view does.
 * <p>
 * <b>Calling {@code onComplete} is what ends the step.</b> Until it is called, a required step is
 * not done and the account stays unusable: leaving the page, closing the browser or coming back
 * tomorrow puts the visitor back on it. A step that never calls it is a step nobody ever finishes,
 * which for {@code required = true} means an account nobody can use.
 * <p>
 * What the host does with the data is the host's business — T10 stores none of it. All it records
 * is that the step reported done.
 */
public interface RegistrationStepView {

    /**
     * Hands over the account being completed.
     *
     * @param account    the account that exists and is waiting on this step — {@code idUser} is the
     *                   durable identity to attach host-side data to, never the username, which its
     *                   holder can change later
     * @param onComplete call it when the step is finished. T10 then records the step as done and
     *                   moves on to the next one, or lets the visitor through
     */
    void initialise(NewAccount account, Runnable onComplete);
}
