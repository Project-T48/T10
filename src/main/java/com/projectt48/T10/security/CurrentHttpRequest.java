package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** The HTTP request the current thread is serving, for code that only has the session. */
public final class CurrentHttpRequest {

    private static final ThreadLocal<HttpServletRequest> CURRENT = new ThreadLocal<>();
    private static final AtomicBoolean WARNED_OUTSIDE_REQUEST = new AtomicBoolean();

    /** Request attribute: set by ServletSecurityFilter only, never readable from the client. */
    private static final String ATTR_CAPTCHA_EXEMPT = CurrentHttpRequest.class.getName() + ".captchaExempt";

    /**
     * Request attribute: the work {@link #afterResponse} queued, run by {@link #completeResponse}.
     */
    private static final String ATTR_AFTER_RESPONSE = CurrentHttpRequest.class.getName() + ".afterResponse";

    private CurrentHttpRequest() {
        // utility class
    }

    /** The request the current thread is serving, or null outside any request T10's filter saw. */
    static @Nullable HttpServletRequest get() {
        return CURRENT.get();
    }

    /** A header of the request the current thread is serving, or null outside one or when absent. */
    public static @Nullable String header(String name) {
        HttpServletRequest request = CURRENT.get();
        return (request != null) ? request.getHeader(name) : null;
    }

    /** Request attribute: the response of the request, set by ServletSecurityFilter. */
    private static final String ATTR_RESPONSE = CurrentHttpRequest.class.getName() + ".response";

    /** Records what answers {@code request}, for {@link #setCookie}. */
    static void answerWith(HttpServletRequest request, HttpServletResponse response) {
        request.setAttribute(ATTR_RESPONSE, response);
    }

    /** The value of a cookie of the current request, or null outside one or when absent. */
    public static @Nullable String cookie(String name) {
        HttpServletRequest request = CURRENT.get();
        Cookie[] cookies = request == null ? null : request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (cookie.getName().equals(name)) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    /**
     * Sets a cookie of T10's own on the current answer, out of the reach of scripts and of other sites.
     *
     * @return false when there is no answer to put it on, or it is on its way already
     */
    public static boolean setCookie(String name, String value, int maxAgeSeconds) {
        HttpServletRequest request = CURRENT.get();
        if (request == null || !(request.getAttribute(ATTR_RESPONSE) instanceof HttpServletResponse response)
                || response.isCommitted()) {
            return false;
        }
        Cookie cookie = new Cookie(name, value);
        String path = request.getContextPath();
        cookie.setPath(path == null || path.isEmpty() ? "/" : path);
        cookie.setMaxAge(maxAgeSeconds);
        cookie.setHttpOnly(true);
        cookie.setSecure(request.isSecure());
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
        return true;
    }

    /** The address the request the current thread is serving comes from, or null outside one. */
    public static @Nullable String remoteAddress() {
        HttpServletRequest request = CURRENT.get();
        return ClientAddress.of(request);
    }

    /** The session of the request the current thread is serving, or null outside one or without one. */
    public static @Nullable HttpSession session() {
        HttpServletRequest request = CURRENT.get();
        try {
            return (request != null) ? request.getSession(false) : null;
        } catch (IllegalStateException responseCommitted) {
            return null;
        }
    }

    /**
     * Records that the request is addressed to a servlet declaring
     * {@code @AccountRealm(captchaExempt = true)}.
     */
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

    /** What {@link #serveAs} runs. */
    @FunctionalInterface
    public interface Action {
        void run() throws IOException, ServletException;
    }

    /**
     * Runs {@code action} with {@code request} as the thread's request, the one it replaces put back
     * after — for a front that hands its servlets a request of its own: T10-rest, whose request holds
     * its own session in place of the container's.
     */
    public static void serveAs(HttpServletRequest request, Action action) throws IOException, ServletException {
        HttpServletRequest previous = set(request);
        try {
            action.run();
        } finally {
            set(previous);
        }
    }

    /**
     * Gives this session a new id, if the current thread is serving a request for it.
     *
     * @return whether the id was renewed
     */
    public static boolean renewSessionId(HttpSession session) {
        HttpServletRequest request = CURRENT.get();
        if (request == null) {
            // A login outside any request T10's filter saw: a background thread, or a test.
            if (WARNED_OUTSIDE_REQUEST.compareAndSet(false, true)) {
                LogAPI.warnFor("T10", "CurrentHttpRequest", "[T10] Session id not renewed: login outside"
                        + " an HTTP request that went through the T10 filter (background thread?). The protection"
                        + " against session fixation does not apply to this kind of login.");
            }
            return false;
        }
        try {
            HttpSession requestSession = request.getSession(false);
            if (session == null || requestSession == null || !requestSession.getId().equals(session.getId())) {
                // A login recorded into another session than this request's: not this request's to
                // renew.
                return false;
            }
            request.changeSessionId();
            return true;
        } catch (IllegalStateException e) {
            LogAPI.warnFor("T10", "CurrentHttpRequest", "[T10] Session id not renewed: " + e.getMessage());
            return false;
        }
    }

    /**
     * Runs {@code task} once the current request's response has been sent — or now, outside any
     * request T10's filter saw.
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
     * Sends the response, then runs what {@link #afterResponse} queued during the request.
     *
     * @param answered false when the request failed: the container has still its error page to write, and
     * an empty answer sent here would take its place
     */
    static void completeResponse(HttpServletRequest request, HttpServletResponse response, boolean answered) {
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
            if (answered) {
                response.flushBuffer();
            }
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
                LogAPI.warnFor("T10", "CurrentHttpRequest", "[T10] Post-response task failed: " + e);
            }
        }
    }
}
