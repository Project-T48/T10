package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.KeyServerHealth;
import com.projectt48.T10.records.KeyServerSettings;

/**
 * The key server that protects T10's vault, a Prism (docs/PLAN-PRISM.md) — implemented by the default
 * realm's class alone, the one giving instance(): T10 refuses it on any other. Optional: without it,
 * T10 keeps its secrets as before.
 */
public interface KeyServerSupport {

    /**
     * How to reach it. A seed: recorded at the first start that finds nothing recorded, then T10's screen
     * alone changes it. Giving it protects nothing by itself: the protection is turned on from T10's
     * screen, where the recovery code is shown. Read the secret from the environment or the application's
     * configuration, never write it in the class. Null (the default): nothing given.
     */
    default KeyServerSettings keyServer() {
        return null;
    }

    /**
     * What the key server says of itself, when this application carries it — read when the screen is
     * shown. T10 does not depend on Prism: the application hands its report over. Null (the default):
     * nothing to say.
     */
    default KeyServerHealth keyServerHealth() {
        return null;
    }
}
