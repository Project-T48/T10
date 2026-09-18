package com.projectt48.T10.context;

import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Resolving a realm's captcha — asked by every navigation and every password login, and answered from
 * the database — does not queue behind the context's monitor. It was a synchronized method: every
 * navigation of the application waited in single file, for as long as the database took.
 */
class CaptchaResolutionTest extends AppContextTestBase {

    @Test
    @DisplayName("Resolving a realm's captcha does not wait on the context's monitor")
    void resolutionDoesNotWaitOnTheContextMonitor() throws Exception {
        AppContext context = AppContext.get();
        AppConfig realm = context.getConfig(HOST_REALM);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // Held by the test thread while another thread resolves.
            synchronized (context) {
                Future<AppConfig> resolved = executor.submit(() -> context.resolveCaptchaConfig(realm, false));
                assertEquals(HOST_REALM, resolved.get(20, TimeUnit.SECONDS).getRealmId());
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
