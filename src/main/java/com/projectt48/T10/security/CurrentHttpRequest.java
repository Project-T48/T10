package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The HTTP request the current thread is serving, for code that only has the session.
 * <p>
 * It exists for one thing: renewing the session id when a session gains rights. That takes the
 * request (HttpServletRequest#changeSessionId), while the one place every login path goes through —
 * SecurityContext#login — only ever receives the session. ServletSecurityFilter holds the request
 * here for the time of each request, so the renewal happens on every path: password, OTP, passkey,
 * OIDC, HTTP Basic, and a host's own views calling Auth.login().
 * <p>
 * <b>Why changeSessionId.</b> It keeps the session object and all its attributes — the Vaadin
 * session, T10's realm contexts, the container's timeout — and moves only the id; the response
 * carries the new cookie. VaadinService#reinitializeSession, which T10's views used before,
 * invalidated the session and copied its attributes into a new one, and could only run inside a
 * Vaadin request.
 */
public final class CurrentHttpRequest {

    private static final ThreadLocal<HttpServletRequest> CURRENT = new ThreadLocal<>();
    private static final AtomicBoolean WARNED_OUTSIDE_REQUEST = new AtomicBoolean();

    /** Request attribute: set by ServletSecurityFilter only, never readable from the client. */
    private static final String ATTR_CAPTCHA_EXEMPT = CurrentHttpRequest.class.getName() + ".captchaExempt";

    /** Request attribute: the work {@link #afterResponse} queued, run by {@link #completeResponse}. */
    private static final String ATTR_AFTER_RESPONSE = CurrentHttpRequest.class.getName() + ".afterResponse";

    private CurrentHttpRequest() {
        // utility class
    }

    /** The request the current thread is serving, or null outside any request T10's filter saw. */
    static @Nullable HttpServletRequest get() {
        return CURRENT.get();
    }

    /** Records that the request is addressed to a servlet declaring {@code @AccountRealm(captchaExempt = true)}. */
    static void markCaptchaExempt(HttpServletRequest request) {
        request.setAttribute(ATTR_CAPTCHA_EXEMPT, Boolean.TRUE);
    }

    /** Whether the current request was marked by {@link #markCaptchaExempt}. */
    static boolean isCaptchaExempt() {
        HttpServletRequest request = CURRENT.get();
        return request != null && Boolean.TRUE.equals(request.getAttribute(ATTR_CAPTCHA_EXEMPT));
    }

    /**
     * Makes {@code request} the current thread's request; null clears it.
     *
     * @return the request it replaces, for the caller to put back when done
     */
    static @Nullable HttpServletRequest set(@Nullable HttpServletRequest request) {
        HttpServletRequest previous = CURRENT.get();
        if (request == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(request);
        }
        return previous;
    }

    /**
     * Gives this session a new id, if the current thread is serving a request for it.
     *
     * @return whether the id was renewed
     */
    public static boolean renewSessionId(HttpSession session) {
        HttpServletRequest request = CURRENT.get();
        if (request == null) {
            // A login outside any request T10's filter saw: a background thread, or a test. Said once
            // rather than on every login — but said, since the protection does not apply there.
            if (WARNED_OUTSIDE_REQUEST.compareAndSet(false, true)) {
                LogAPI.warn("CurrentHttpRequest", "[T10] Identifiant de session non renouvelé : connexion hors"
                        + " d'une requête HTTP passée par le filtre T10 (thread d'arrière-plan ?). La protection"
                        + " contre la fixation de session ne s'applique pas à ce type de connexion.");
            }
            return false;
        }
        try {
            HttpSession requestSession = request.getSession(false);
            if (session == null || requestSession == null || !requestSession.getId().equals(session.getId())) {
                // A login recorded into another session than this request's: not this request's to renew.
                return false;
            }
            request.changeSessionId();
            return true;
        } catch (IllegalStateException e) {
            LogAPI.warn("CurrentHttpRequest", "[T10] Identifiant de session non renouvelé : " + e.getMessage());
            return false;
        }
    }

    /**
     * Runs {@code task} once the current request's response has been sent — or now, outside any
     * request T10's filter saw.
     * <p>
     * For work that makes the browser send requests of its own right after a login, such as telling
     * its other tabs to reload. The login renewed the session id and the new cookie travels on this
     * response, but Vaadin pushes to the other tabs when it releases the session lock, before it
     * writes the response. A tab reloading at that moment sends the old id, which names no session
     * any more: the container opens an empty one, its cookie replaces the renewed one, and the
     * visitor loses every realm at once.
     */
    public static void afterResponse(Runnable task) {
        HttpServletRequest request = CURRENT.get();
        if (request == null) {
            task.run();
            return;
        }
        @SuppressWarnings("unchecked")
        List<Runnable> queued = (List<Runnable>) request.getAttribute(ATTR_AFTER_RESPONSE);
        if (queued == null) {
            queued = new ArrayList<>();
            request.setAttribute(ATTR_AFTER_RESPONSE, queued);
        }
        queued.add(task);
    }

    /**
     * Sends the response, then runs what {@link #afterResponse} queued during the request. Called by
     * ServletSecurityFilter once the request is done; a request gone asynchronous runs it when it
     * completes.
     */
    static void completeResponse(HttpServletRequest request, HttpServletResponse response) {
        @SuppressWarnings("unchecked")
        List<Runnable> queued = (List<Runnable>) request.getAttribute(ATTR_AFTER_RESPONSE);
        if (queued == null) {
            return;
        }
        request.removeAttribute(ATTR_AFTER_RESPONSE);
        if (request.isAsyncStarted()) {
            request.getAsyncContext().addListener(new AsyncListener() {
                @Override
                public void onComplete(AsyncEvent event) {
                    runAll(queued);
                }

                @Override
                public void onTimeout(AsyncEvent event) {
                    // Followed by onComplete.
                }

                @Override
                public void onError(AsyncEvent event) {
                    // Followed by onComplete.
                }

                @Override
                public void onStartAsync(AsyncEvent event) {
                    // Nothing to do.
                }
            });
            return;
        }
        try {
            // On the connection now rather than whenever the container gets to it: the new cookie
            // must be on its way before anything queued makes the browser ask again.
            response.flushBuffer();
        } catch (IOException | IllegalStateException e) {
            // The browser is gone, or the response cannot be written: nothing left to wait for.
        }
        runAll(queued);
    }

    private static void runAll(List<Runnable> tasks) {
        for (Runnable task : tasks) {
            try {
                task.run();
            } catch (RuntimeException e) {
                LogAPI.warn("CurrentHttpRequest", "[T10] Tâche d'après réponse en échec : " + e);
            }
        }
    }
}
