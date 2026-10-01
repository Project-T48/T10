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
            LogAPI.info("T10StartupListener", "[T10] Démarrage de Quarkus détecté : Initialisation de l'AppContext interne...");
            // Runs inside the Quarkus ClassLoader.
            AppLifecycleObserver.initialize();
        } catch (SQLException e) {
            LogAPI.error("T10StartupListener", "[T10] Impossible d'initialiser AppContext au démarrage de Quarkus", e);
            throw new RuntimeException(e);
        }
    }

    /** Verdict on the realm configuration, at the last moment of startup T10 can name. */
    void onStarted(@Observes @Priority(Interceptor.Priority.PLATFORM_AFTER) StartupEvent ev) {
        // Every startup observer has run, the host's included: its databases are known, and what
        // administrators stored may be read before the verdict (AppContext#applyStoredSettings).
        if (AppContext.isInitialized()) {
            AppContext.get().applyStoredSettings();
        }
        RealmConfigValidator.validateAtStartup();
    }
}
