package com.projectt48.T10.testing;

import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory HttpSession for tests. */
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
            requireWritable(name, value);
            attributes.put(name, value);
        }
    }

    /**
     * A container that keeps sessions through a restart writes them all in one file: a single value it cannot
     * write makes every session of the application unreadable (Tomcat). What T10 keeps there must be written.
     */
    private static void requireWritable(String name, Object value) {
        try (ObjectOutputStream out = new ObjectOutputStream(OutputStream.nullOutputStream())) {
            out.writeObject(value);
        } catch (IOException unwritable) {
            throw new AssertionError("Session attribute " + name + " cannot be written to disk: " + unwritable, unwritable);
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
