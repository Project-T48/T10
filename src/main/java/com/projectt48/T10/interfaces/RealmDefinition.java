package com.projectt48.T10.interfaces;


public interface RealmDefinition {
    default String getRealmId() {
        return getClass().getSimpleName();
    }
}

