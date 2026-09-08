package com.projectt48.T10.functions;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.projectt48.T10.realm.T10;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * How a realm class survives the trip through a system property — and which classloader is asked
 * to find it again.
 * <p>
 * A realm class belongs to the HOST, not to T10. Resolving it through T10's own loader worked
 * everywhere except the one place it mattered: a Quarkus dev-mode reload builds a fresh
 * application classloader holding the host's classes, T10 sits elsewhere, and the host's own realm
 * came back {@code ClassNotFoundException} — which propagated all the way up to "Failed to start
 * quarkus". The context classloader is the one the container points at the application as it
 * currently exists, which is the question actually being asked.
 * <p>
 * The whitelist is the other half: widening WHICH loader is consulted must not widen WHAT may be
 * loaded, or the adapter becomes an arbitrary-class-loading gadget over data that reaches it from
 * outside the process.
 */
class ClassTypeAdapterTest {

    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(Class.class, new ClassTypeAdapter())
            .create();

    private ClassLoader previous;

    @AfterEach
    void restoreContextLoader() {
        if (previous != null) {
            Thread.currentThread().setContextClassLoader(previous);
            previous = null;
        }
    }

    @Test
    @DisplayName("A realm class round-trips through JSON")
    void realmClassRoundTrips() {
        String json = GSON.toJson(T10.class, Class.class);

        assertEquals(T10.class, GSON.fromJson(json, Class.class));
    }

    @Test
    @DisplayName("Resolution goes through the context classloader when one is set")
    void usesTheContextClassLoader() {
        // A loader that resolves nothing. If the adapter still finds the class, it ignored the
        // context loader — which is exactly the bug: T10's own loader answering a question about
        // the host's classes.
        previous = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(new ClassLoader(null) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                throw new ClassNotFoundException(name);
            }
        });

        String json = GSON.toJson(T10.class, Class.class);

        assertThrows(JsonParseException.class, () -> GSON.fromJson(json, Class.class));
    }

    @Test
    @DisplayName("A class that is not a realm is refused, whatever loader can see it")
    void nonRealmClassIsRefused() {
        // The whitelist predates the loader change and has to survive it: without it, a class name
        // arriving from outside the process would be loaded and its static initializers run.
        JsonParseException refused = assertThrows(JsonParseException.class,
                () -> GSON.fromJson("\"java.lang.Runtime\"", Class.class));

        assertEquals(true, refused.getMessage().contains("FullRealmDefinition"),
                "Le refus doit dire pourquoi : " + refused.getMessage());
    }

    @Test
    @DisplayName("An unknown class is reported, not silently dropped")
    void unknownClassIsReported() {
        assertThrows(JsonParseException.class,
                () -> GSON.fromJson("\"com.exemple.RealmQuiNExistePas\"", Class.class));
    }

    @Test
    @DisplayName("A null class stays null")
    void nullStaysNull() {
        assertNull(GSON.fromJson("null", Class.class));
    }
}
