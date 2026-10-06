package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

/**
 * Not a realm: stands for the application's default realm, whichever that is at the time of the
 * request — the one declared with {@code AppConfig.withDefaultRealm(String)}, or the one an administrator
 * moved the flag to.
 */
public final class DefaultRealm implements FullRealmDefinition {
}
