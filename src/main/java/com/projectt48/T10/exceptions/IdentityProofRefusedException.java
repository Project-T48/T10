package com.projectt48.T10.exceptions;

/**
 * What was asked as proof was not given: a rescue key that is wrong or already spent (every order
 * on the requests table — see {@link com.projectt48.T10.api.Accounts#approveAccountRequest}), or an
 * account that failed to prove itself again before minting a fresh set of keys (see
 * {@link com.projectt48.T10.api.RescueKeys}).
 */
public class IdentityProofRefusedException extends IllegalArgumentException {

    public IdentityProofRefusedException() {
        super("Password of the existing account refused: the link is not made.");
    }
}
