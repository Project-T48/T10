package com.projectt48.T10.testing;

import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpSession;

import java.util.Collections;
import java.util.Enumeration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory HttpSession for tests. SecurityContext, the api classes and Service/User all take an
 * HttpSession and refuse a null one by design (no implicit "current session" resolution since the
 * move off VaadinSession) — without this there is no way to exercise any of them outside a
 * servlet container.
 * <p>
 * Deliberately a real map, not a mock: SecurityContext stores itself in the session under a
 * realm-derived key and re-reads it later, so attribute semantics have to actually work for the
 * per-realm isolation to be meaningfully tested. Synchronization matters too — every mutation in
 * SecurityContext runs under {@code synchronized (session)}.
 */
public class FakeHttpSession implements HttpSession {

    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private final long creationTime = System.currentTimeMillis();
    private final String id = "fake-session-" + System.nanoTime();
    private boolean invalidated;
    private int maxInactiveInterval = 1800;

    @Override
    public Object getAttribute(String name) {
        return attributes.get(name);
    }

    @Override
    public void setAttribute(String name, Object value) {
        if (value == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, value);
        }
    }

    @Override
    public void removeAttribute(String name) {
        attributes.remove(name);
    }

    @Override
    public Enumeration<String> getAttributeNames() {
        return Collections.enumeration(attributes.keySet());
    }

    @Override
    public void invalidate() {
        attributes.clear();
        invalidated = true;
    }

    /** Test-only: lets a test assert that a flow actually dropped the session state. */
    public boolean isInvalidated() {
        return invalidated;
    }

    @Override
    public long getCreationTime() {
        return creationTime;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public long getLastAccessedTime() {
        return creationTime;
    }

    @Override
    public ServletContext getServletContext() {
        return null; // never consulted by the classes under test
    }

    @Override
    public void setMaxInactiveInterval(int interval) {
        this.maxInactiveInterval = interval;
    }

    @Override
    public int getMaxInactiveInterval() {
        return maxInactiveInterval;
    }

    @Override
    public boolean isNew() {
        return false;
    }
}
