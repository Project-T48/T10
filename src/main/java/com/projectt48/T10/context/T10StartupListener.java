package com.projectt48.T10.context;

import com.projectt48.logFacility.LogAPI;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;

import java.sql.SQLException;

@ApplicationScoped
public class T10StartupListener {

    /** Initialises T10 as early as a startup observer can run. */
    void onStart(@Observes @Priority(Interceptor.Priority.PLATFORM_BEFORE) StartupEvent ev) {
        try {
            LogAPI.infoFor("T10", "T10StartupListener", "[T10] Quarkus startup detected: initializing the internal AppContext...");
            // Runs inside the Quarkus ClassLoader.
            AppLifecycleObserver.initialize();
        } catch (SQLException e) {
            LogAPI.errorFor("T10", "T10StartupListener", "[T10] Unable to initialize AppContext at Quarkus startup", e);
            throw new RuntimeException(e);
        }
    }

    /** Verdict on the realm configuration, at the last moment of startup T10 can name. */
    void onStarted(@Observes @Priority(Interceptor.Priority.PLATFORM_AFTER) StartupEvent ev) {
        // Every startup observer has run, the host's included: its databases are known, and what
        // administrators stored may be read before the verdict (AppContext#applyStoredSettings).
        AppLifecycleObserver.databasesKnown();
        RealmConfigValidator.validateAtStartup();
    }
}
