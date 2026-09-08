package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

/**
 * A realm whose password rule goes under the absolute floor — exists so RealmConfigValidator's
 * refusal can be tested against a real realm class, since the policy is read from the class and
 * not from AppConfig. Never registered.
 */
public class T13 implements FullRealmDefinition {

    @Override
    public int passwordMinLength() {
        return 4;
    }
}
