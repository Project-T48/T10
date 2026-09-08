package com.projectt48.T10.functions;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single point of instantiation and caching for RealmDefinitions. Also guarantees a realmId is
 * never used by two different classes — a collision here would be much harder to diagnose than
 * a startup exception.
 */
public final class Definitions {

    private static final Map<Class<? extends FullRealmDefinition>, FullRealmDefinition> INSTANCES = new ConcurrentHashMap<>();
    private static final Map<String, Class<? extends FullRealmDefinition>> IDS = new ConcurrentHashMap<>();

    private Definitions() {
    }

    public static FullRealmDefinition of(Class<? extends FullRealmDefinition> realmClass) {
        return INSTANCES.computeIfAbsent(realmClass, Definitions::instantiateAndCheck);
    }

    public static String idOf(Class<? extends FullRealmDefinition> realmClass) {
        return of(realmClass).getRealmId();
    }

    private static FullRealmDefinition instantiateAndCheck(Class<? extends FullRealmDefinition> realmClass) {
        FullRealmDefinition instance;
        try {
            instance = realmClass.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            throw new IllegalStateException(
                    "[T10] Impossible d'instancier la RealmDefinition [" + realmClass.getName()
                            + "] — un constructeur public sans argument est requis.", e);
        }

        String id = instance.getRealmId();
        if (id == null || id.isBlank()) {
            throw new IllegalStateException("[T10] " + realmClass.getName() + ".getRealmId() ne doit pas être vide.");
        }

        Class<? extends FullRealmDefinition> existing = IDS.putIfAbsent(id, realmClass);
        if (existing != null && existing != realmClass) {
            if (existing.getName().equals(realmClass.getName())) {
                // Same class, different Class object: reloaded by another classloader (e.g.
                // Quarkus dev-mode live-reload while T10 lives in a non-reloaded classloader).
                // Not a real collision — adopt the new reference so later calls match.
                IDS.put(id, realmClass);
            } else {
                throw new IllegalStateException(
                        "[T10] Collision de realmId : \"" + id + "\" est déjà utilisé par "
                                + existing.getName() + ", ne peut pas aussi être utilisé par " + realmClass.getName());
            }
        }

        return instance;
    }
}