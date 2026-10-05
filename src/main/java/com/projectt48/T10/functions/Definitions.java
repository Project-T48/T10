package com.projectt48.T10.functions;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Single point of instantiation and caching for RealmDefinitions. */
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
                    "[T10] Unable to instantiate the RealmDefinition [" + realmClass.getName()
                            + "] — a public no-argument constructor is required.", e);
        }

        String id = instance.getRealmId();
        if (id == null || id.isBlank()) {
            throw new IllegalStateException("[T10] " + realmClass.getName() + ".getRealmId() must not be empty.");
        }

        Class<? extends FullRealmDefinition> existing = IDS.putIfAbsent(id, realmClass);
        if (existing != null && existing != realmClass) {
            if (existing.getName().equals(realmClass.getName())) {
                // Same class, different Class object: reloaded by another classloader (e.g. Quarkus
                // dev-mode live-reload while T10 lives in a non-reloaded classloader).
                IDS.put(id, realmClass);
            } else {
                throw new IllegalStateException(
                        "[T10] realmId collision: \"" + id + "\" is already used by "
                                + existing.getName() + ", cannot also be used by " + realmClass.getName());
            }
        }

        return instance;
    }
}