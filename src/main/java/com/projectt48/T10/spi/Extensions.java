package com.projectt48.T10.spi;

import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.util.Iterator;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;

/**
 * The extensions installed next to T10 (T10-vaadin, T10-rest): looked up once, by ServiceLoader,
 * through the thread's class loader first — a web application's — then T10's own.
 */
public final class Extensions {

    private static volatile Optional<FrontEnd> frontEnd;
    private static volatile Optional<CaptchaComponent> captcha;
    private static volatile Optional<RestFront> restFront;

    private Extensions() {
        // utility class
    }

    /** The front end serving T10's pages, if one is installed. */
    public static Optional<FrontEnd> frontEnd() {
        Optional<FrontEnd> found = frontEnd;
        if (found == null) {
            found = load(FrontEnd.class);
            frontEnd = found;
        }
        return found;
    }

    /** The captcha component, if one is installed: without it, no captcha applies. */
    public static Optional<CaptchaComponent> captcha() {
        Optional<CaptchaComponent> found = captcha;
        if (found == null) {
            found = load(CaptchaComponent.class);
            captcha = found;
        }
        return found;
    }

    /** The REST front (T10-rest), if one is installed: without it, no realm is reached by REST. */
    public static Optional<RestFront> restFront() {
        Optional<RestFront> found = restFront;
        if (found == null) {
            found = load(RestFront.class);
            restFront = found;
        }
        return found;
    }

    /**
     * Tests: stands in for what ServiceLoader would find — {@code Optional.empty()} for none
     * installed, null to look it up again.
     */
    public static void replaceFrontEnd(@Nullable Optional<FrontEnd> replacement) {
        frontEnd = replacement;
    }

    /** Tests: as {@link #replaceFrontEnd}, for the REST front. */
    public static void replaceRestFront(@Nullable Optional<RestFront> replacement) {
        restFront = replacement;
    }

    /** Tests: as {@link #replaceFrontEnd}, for the captcha component (read when an AppContext is built). */
    public static void replaceCaptcha(@Nullable Optional<CaptchaComponent> replacement) {
        captcha = replacement;
    }

    private static <S> Optional<S> load(Class<S> service) {
        ClassLoader threadLoader = Thread.currentThread().getContextClassLoader();
        Optional<S> found = (threadLoader != null) ? first(service, ServiceLoader.load(service, threadLoader)) : Optional.empty();
        if (found.isEmpty() && threadLoader != Extensions.class.getClassLoader()) {
            found = first(service, ServiceLoader.load(service, Extensions.class.getClassLoader()));
        }
        LogAPI.infoFor("T10", "Extensions", "[T10] " + service.getSimpleName() + ": "
                + found.map(s -> s.getClass().getName()).orElse("none installed") + ".");
        return found;
    }

    private static <S> Optional<S> first(Class<S> service, ServiceLoader<S> loader) {
        try {
            Iterator<S> providers = loader.iterator();
            return providers.hasNext() ? Optional.of(providers.next()) : Optional.empty();
        } catch (ServiceConfigurationError e) {
            LogAPI.errorFor("T10", "Extensions", "[T10] " + service.getSimpleName() + " could not be loaded: " + e.getMessage());
            return Optional.empty();
        }
    }
}
