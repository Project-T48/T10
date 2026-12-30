package com.projectt48.T10.functions;

import com.projectt48.logFacility.LogAPI;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * A task T10 runs on its own thread, at a fixed interval, for the life of the JVM — started once
 * per name however often it is asked to start.
 */
public final class PeriodicTask {

    private static final Map<String, ScheduledExecutorService> STARTED = new ConcurrentHashMap<>();

    private PeriodicTask() {
        // utility class
    }

    /**
     * Starts {@code task} every {@code interval}, the first run after {@code initialDelay} — once:
     * a name already started is not started again.
     *
     * @param name the thread's name, and what identifies the task
     */
    public static void every(String name, long initialDelay, long interval, TimeUnit unit, Runnable task) {
        STARTED.computeIfAbsent(name, key -> {
            ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, key);
                thread.setDaemon(true);
                return thread;
            });
            executor.scheduleAtFixedRate(() -> {
                try {
                    task.run();
                } catch (RuntimeException | Error failure) {
                    // An exception would cancel every later run of a scheduled task: logged, and
                    // the next run tries again.
                    LogAPI.warnFor("T10", "PeriodicTask", "[T10] Task " + key + " failed, retrying at the next run: "
                            + failure.getMessage());
                }
            }, initialDelay, interval, unit);
            return executor;
        });
    }
}
