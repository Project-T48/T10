package com.projectt48.T10.interfaces;

/** Everything a host realm can define, in one interface to implement. */
public interface FullRealmDefinition extends LocaleSupport, RealmDefinition, ViewHeaderFooterSupport,
        RegistrationStepsSupport, ServletGuardSupport, PasswordPolicySupport {
}
