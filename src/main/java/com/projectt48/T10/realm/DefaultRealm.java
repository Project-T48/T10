package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

/**
 * Not a realm: stands for the application's default realm, whichever that is at the time of the
 * request — the one declared with {@code AppConfig.withDefaultRealm()}, or the one an administrator
 * moved the flag to.
 * <p>
 * It exists for {@code @AccountRealm(valueRealm)}, whose default Java requires to be a constant
 * class. That constant used to be {@link T10}, T10's own internal realm, so the annotation said one
 * thing while T10 did another: it read as the internal realm, and was translated into the
 * application's default realm at every navigation. This class names what actually happens.
 * <p>
 * Never registered: {@code new AppConfig(DefaultRealm.class)} is refused.
 */
public final class DefaultRealm implements FullRealmDefinition {
}
