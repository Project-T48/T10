package com.projectt48.T10.functions;

import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.lang.reflect.Type;

/**
 * Used exclusively to (de)serialize AppConfig#realmClass (Class&lt;? extends
 * FullRealmDefinition&gt;). deserialize() rejects any class not implementing FullRealmDefinition.
 * Without this whitelist, an arbitrary class name in the deserialized JSON (e.g. config persisted
 * to disk, or System Properties passed to Quarkus at isolated launch) would load any classpath
 * class via Class.forName and run its static initializers — a classic unsafe deserialization
 * vector if that JSON source ever became externally influenceable.
 */
public class ClassTypeAdapter implements JsonSerializer<Class<?>>, JsonDeserializer<Class<?>> {

    @Override
    public JsonElement serialize(Class<?> src, Type typeOfSrc, com.google.gson.JsonSerializationContext context) {
        return src != null ? new JsonPrimitive(src.getName()) : JsonNull.INSTANCE;
    }

    @Override
    public Class<?> deserialize(JsonElement json, Type typeOfT, com.google.gson.JsonDeserializationContext context) throws JsonParseException {
        if (json == null || json.isJsonNull()) {
            return null;
        }
        String className = json.getAsString();

        // Load without initialization first, to check the type before letting a possibly
        // invalid realm class run its static initializers.
        ClassLoader loader = resolvingClassLoader();
        Class<?> resolved;
        try {
            resolved = Class.forName(className, false, loader);
        } catch (ClassNotFoundException e) {
            throw new JsonParseException("[T10] Classe introuvable lors de la désérialisation : " + className, e);
        }

        if (!FullRealmDefinition.class.isAssignableFrom(resolved)) {
            throw new JsonParseException("[T10] Classe refusée lors de la désérialisation (n'implémente pas FullRealmDefinition) : " + className);
        }

        // Reload with initialization now that the type is validated — same loader, so the two
        // lookups cannot resolve to different classes.
        try {
            return Class.forName(className, true, loader);
        } catch (ClassNotFoundException e) {
            throw new JsonParseException("[T10] Classe introuvable lors de la désérialisation : " + className, e);
        }
    }

    /**
     * The loader that can actually see a realm class.
     * <p>
     * A realm class belongs to the HOST application, not to T10, so T10's own loader cannot
     * necessarily see it. Under Quarkus dev mode it definitely cannot: a reload builds a fresh
     * application classloader holding the host's classes, while T10 is loaded elsewhere — and
     * resolving through {@code ClassTypeAdapter.class.getClassLoader()} threw
     * ClassNotFoundException on the host's own realm and took the whole server down with it.
     * <p>
     * The thread context classloader is the one the container sets to "the application as it is
     * right now", which is exactly the question being asked here. T10's own loader remains as the
     * fallback, for callers that run without a context loader set.
     * <p>
     * This widens what can be named, not what can be loaded: the FullRealmDefinition check in the
     * caller still runs before any static initializer does.
     */
    private static ClassLoader resolvingClassLoader() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        return context != null ? context : ClassTypeAdapter.class.getClassLoader();
    }
}