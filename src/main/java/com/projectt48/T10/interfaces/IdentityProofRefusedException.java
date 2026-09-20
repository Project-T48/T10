package com.projectt48.T10.interfaces;

/**
 * What was asked as proof was not given: a rescue key that is wrong or already spent (every order on
 * the requests table — see {@link com.projectt48.T10.api.Accounts#approveAccountRequest}), or an
 * account that failed to prove itself again before minting a fresh set of keys (see
 * {@link com.projectt48.T10.api.RescueKeys}).
 * <p>
 * Its own type so a screen can say this in the visitor's language, where the other refusals of the same
 * call carry their message; an IllegalArgumentException like them.
 */
public class IdentityProofRefusedException extends IllegalArgumentException {

    public IdentityProofRefusedException() {
        super("Mot de passe du compte existant refusé : le rattachement n'est pas fait.");
    }
}
