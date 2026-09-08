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

    /**
     * Initialises T10 as early as a startup observer can run.
     * <p>
     * {@code PLATFORM_BEFORE} puts this ahead of application observers: nothing that depends on
     * T10 having realms should be able to run before it does. CDI gives observers no order of
     * their own, and without a priority this one could be scheduled after whatever starts serving
     * requests — which showed up as an intermittent IllegalStateException on the first visitor,
     * on some starts and not others.
     * <p>
     * Priority alone is not a guarantee across everything Quarkus and Vaadin start, so it is only
     * half the fix: {@link StartupGate} makes an early request wait rather than fail.
     */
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

    /**
     * Verdict on the realm configuration, at the last moment of startup T10 can name.
     * <p>
     * {@code PLATFORM_AFTER} is the mirror image of the priority above: it puts this behind every
     * application and library observer, so a host registering its realms from its own
     * StartupEvent observer — {@code LIBRARY_BEFORE} in the reference integration — has finished
     * by the time the question is asked. That is what makes the global "exactly one default realm"
     * check answerable at all: asked from inside {@code register()} it would fail on the first of
     * three realms, since the third is allowed to be the one declaring the default.
     * <p>
     * Throwing here fails the Quarkus start, which is the point: a server that comes up on a
     * configuration T10 already knows is broken only moves the failure onto its first visitor.
     * <p>
     * The one thing it will not do is refuse over an absence it cannot interpret — see
     * {@link RealmConfigValidator#validateAtStartup()}. A host on a container with no StartupEvent
     * at all is covered by AccountSecurityFilter's first-navigation check, and can ask for a
     * startup failure itself with {@code Realms.validateConfiguration()}.
     */
    void onStarted(@Observes @Priority(Interceptor.Priority.PLATFORM_AFTER) StartupEvent ev) {
        RealmConfigValidator.validateAtStartup();
    }
}
