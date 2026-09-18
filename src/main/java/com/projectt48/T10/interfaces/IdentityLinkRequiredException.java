package com.projectt48.T10.interfaces;

/**
 * A self-registration named an email that already belongs to an account on another realm, and the
 * account is not created.
 * <p>
 * The identity is keyed on that email, and nobody verified it: a registration used to join the existing
 * identity in silence — whoever typed the address shared that person's identity from then on. Using one
 * identity on another realm is now its owner's explicit request, made from an account they are logged
 * into ({@link com.projectt48.T10.api.Accounts#linkAccountToRealm}, the « Rattacher un realm » screen).
 * <p>
 * An IllegalArgumentException, like registerAccount's other refusals: a form that shows their message
 * shows this one.
 */
public class IdentityLinkRequiredException extends IllegalArgumentException {

    public IdentityLinkRequiredException() {
        super("Cette adresse est déjà utilisée par un compte d'un autre realm : connectez-vous à ce compte, "
                + "puis rattachez-le à ce realm depuis « Mon compte ».");
    }
}
