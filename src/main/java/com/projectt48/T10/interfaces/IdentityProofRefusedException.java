package com.projectt48.T10.interfaces;

/**
 * A request to link an identity to another realm did not prove the existing account: the password typed
 * again is not that account's — see {@link com.projectt48.T10.api.Accounts#linkAccountToRealm}.
 * <p>
 * Its own type so a screen can say this in the visitor's language, where the other refusals of the same
 * call carry their message; an IllegalArgumentException like them.
 */
public class IdentityProofRefusedException extends IllegalArgumentException {

    public IdentityProofRefusedException() {
        super("Mot de passe du compte existant refusé : le rattachement n'est pas fait.");
    }
}
