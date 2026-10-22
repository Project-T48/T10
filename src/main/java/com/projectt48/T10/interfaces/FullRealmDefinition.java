package com.projectt48.T10.interfaces;

/**
 * Everything a host realm can define, in one interface to implement. A header and a footer around
 * T10's own pages belong to the front end: T10-vaadin's ViewHeaderFooterSupport, implemented
 * alongside.
 */
public interface FullRealmDefinition extends LocaleSupport, RealmDefinition,
        RegistrationStepsSupport, ServletGuardSupport, PasswordPolicySupport, RestSupport, RealmSettingsSupport {
}
