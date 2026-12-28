package com.projectt48.T10.security;

import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.testing.FakeHttp;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Renewing the session id when a session gains rights — session-fixation protection — from code
 * that only has the session, through the request ServletSecurityFilter holds for the thread.
 */
@Tag("access")
class CurrentHttpRequestTest {

    @AfterEach
    void clear() {
        // Thread-bound: a request left behind would be seen by every later test on this thread.
        CurrentHttpRequest.set(null);
    }

    @Test
    @DisplayName("The id of the session the current request serves is renewed")
    void renewsTheRequestsSession() {
        HttpSession session = new FakeHttpSession();
        FakeHttp.Request request = new FakeHttp.Request().session(session);
        CurrentHttpRequest.set(request.build());

        assertTrue(CurrentHttpRequest.renewSessionId(session));
        assertEquals(1, request.sessionIdChanges());
    }

    @Test
    @DisplayName("Outside a request, nothing can be renewed")
    void nothingOutsideARequest() {
        assertFalse(CurrentHttpRequest.renewSessionId(new FakeHttpSession()));
    }

    @Test
    @DisplayName("A session other than the request's is left alone")
    void otherSessionIsLeftAlone() {
        FakeHttp.Request request = new FakeHttp.Request().session(new FakeHttpSession());
        CurrentHttpRequest.set(request.build());

        assertFalse(CurrentHttpRequest.renewSessionId(new FakeHttpSession()));
        assertEquals(0, request.sessionIdChanges());
    }

    @Test
    @DisplayName("set() hands back what it replaces, so the caller can put it back")
    void setReturnsThePreviousRequest() {
        HttpServletRequest outer = new FakeHttp.Request().build();
        HttpServletRequest inner = new FakeHttp.Request().build();

        assertNull(CurrentHttpRequest.set(outer));
        assertSame(outer, CurrentHttpRequest.set(inner));
        assertSame(inner, CurrentHttpRequest.set(outer));
    }

    @Test
    @DisplayName("A password waiting for its second factor renews the id, and so does the login")
    void securityContextRenewsOnEveryGainOfRights() {
        HttpSession session = new FakeHttpSession();
        FakeHttp.Request request = new FakeHttp.Request().session(session);
        CurrentHttpRequest.set(request.build());
        AppConfig realm = new AppConfig(T11.class);

        SecurityContext.getHttp(session, realm, realm.getRealmId())
                .setAwaiting2Fa(new UserId("u-1"), session);
        assertEquals(1, request.sessionIdChanges());

        SecurityContext.getHttp(session, realm, realm.getRealmId())
                .login(new UserId("u-1"), session);
        assertEquals(2, request.sessionIdChanges());
    }

    @Test
    @DisplayName("Outside a request, work meant for after the response runs at once")
    void afterResponseRunsAtOnceOutsideARequest() {
        List<String> ran = new ArrayList<>();

        CurrentHttpRequest.afterResponse(() -> ran.add("task"));

        assertEquals(List.of("task"), ran);
    }

    @Test
    @DisplayName("Inside a request, it waits until the response is on its way")
    void afterResponseWaitsForTheResponse() {
        HttpServletRequest request = new FakeHttp.Request().build();
        FakeHttp.Response response = new FakeHttp.Response();
        HttpServletResponse built = response.build();
        CurrentHttpRequest.set(request);
        List<Boolean> committedWhenRun = new ArrayList<>();

        CurrentHttpRequest.afterResponse(() -> committedWhenRun.add(response.committed()));
        assertEquals(List.of(), committedWhenRun, "Nothing must leave before the response");

        CurrentHttpRequest.completeResponse(request, built, true);
        // The renewed session cookie travels on that response: it has to leave first.
        assertEquals(List.of(true), committedWhenRun);
    }

    @Test
    @DisplayName("Queued work runs once, even if the response is completed twice")
    void queuedWorkRunsOnce() {
        HttpServletRequest request = new FakeHttp.Request().build();
        HttpServletResponse response = new FakeHttp.Response().build();
        CurrentHttpRequest.set(request);
        List<String> ran = new ArrayList<>();
        CurrentHttpRequest.afterResponse(() -> ran.add("task"));

        CurrentHttpRequest.completeResponse(request, response, true);
        CurrentHttpRequest.completeResponse(request, response, true);

        assertEquals(List.of("task"), ran);
    }

    @Test
    @DisplayName("A failing task does not keep the next one from running")
    void failingTaskDoesNotStopTheNext() {
        HttpServletRequest request = new FakeHttp.Request().build();
        CurrentHttpRequest.set(request);
        List<String> ran = new ArrayList<>();
        CurrentHttpRequest.afterResponse(() -> {
            throw new IllegalStateException("task failure");
        });
        CurrentHttpRequest.afterResponse(() -> ran.add("next"));

        CurrentHttpRequest.completeResponse(request, new FakeHttp.Response().build(), true);

        assertEquals(List.of("next"), ran);
    }
}
