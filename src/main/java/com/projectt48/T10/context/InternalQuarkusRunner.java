package com.projectt48.T10.context;

import com.projectt48.logFacility.LogAPI;
import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.QuarkusApplication;

/**
 * Internal runner, hidden from end users. Runs in the Quarkus runtime's ClassLoader.
 * Realm initialization is delegated to AppLifecycleObserver (reads
 * AccountModuleInitializer.getPending() on StartupEvent).
 */
public class InternalQuarkusRunner implements QuarkusApplication {

    @Override
    public int run(String... args) throws Exception {
        LogAPI.info("InternalQuarkusRunner", "[T10] Quarkus démarré — attente des événements.");
        Quarkus.waitForExit();
        return 0;
    }
}
