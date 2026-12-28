package com.projectt48.T10.api;

import com.projectt48.T10.context.HostDeclarations;
import com.projectt48.T10.realm.T20;

/** What a test's default realm would declare, without registering one: T10 already has its own. */
public final class RealmRegisterTesting {

    private RealmRegisterTesting() {
    }

    /** As if the default realm gave this application() and no databases(). */
    public static void application(String name) {
        HostDeclarations.takeFromDefaultRealm(new T20() {
            @Override
            public String application() {
                return name;
            }
        });
    }
}
