package com.projectt48.T10.interfaces;

/**
 * A self-registration named an email that already belongs to an account on another realm, and the
 * account is not created.
 * <p>
 * The identity is keyed on that email, and nobody verified it: a registration used to join the existing
 * identity in silence — whoever typed the address shared that person's identity from then on. Such a
 * registration now files a request instead, which appears in the owner's account and is theirs to
 * settle (see {@link com.projectt48.T10.Service.AccountVerifiedService}, the « Mes realms » table).
 * <p>
 * <b>Nothing in T10 throws this any more</b>: every caller of registerNewAccount joins the identity
 * on purpose, and a self-registration goes through the request. It stays for host code calling the
 * service directly with {@code joinExistingIdentity} false.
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
