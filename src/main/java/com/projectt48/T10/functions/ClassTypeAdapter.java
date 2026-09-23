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
 * FullRealmDefinition&gt;).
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

        // Load without initialization first, to check the type before letting a possibly invalid
        // realm class run its static initializers.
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

        // Reload with initialization now that the type is validated
        try {
            return Class.forName(className, true, loader);
        } catch (ClassNotFoundException e) {
            throw new JsonParseException("[T10] Classe introuvable lors de la désérialisation : " + className, e);
        }
    }

    /** The loader that can actually see a realm class. */
    private static ClassLoader resolvingClassLoader() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        return context != null ? context : ClassTypeAdapter.class.getClassLoader();
    }
}