package com.projectt48.T10.interfaces;

/**
 * Everything a host realm can define, in one interface to implement.
 * <p>
 * Every method across the supertypes has a default, so a realm declares only what it actually
 * wants to change: identity ({@link RealmDefinition}), languages ({@link LocaleSupport}), host
 * header/footer around T10's views ({@link ViewHeaderFooterSupport}), the steps a registration must go through
 * ({@link RegistrationStepsSupport}), servlets exempt from the mandatory annotation
 * ({@link ServletGuardSupport}), and the password rule and hashing
 * ({@link PasswordPolicySupport}).
 */
public interface FullRealmDefinition extends LocaleSupport, RealmDefinition, ViewHeaderFooterSupport,
        AccountCreationSupport, RegistrationStepsSupport, ServletGuardSupport, PasswordPolicySupport {
}
