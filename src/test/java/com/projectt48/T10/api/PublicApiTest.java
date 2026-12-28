package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.OidcProviderRequest;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What version 1 freezes: what an application may see of T10, and what it may not. */
class PublicApiTest extends AppContextTestBase {

    /** The packages any application reads (module-info). */
    private static final List<String> EXPORTED = List.of("api", "models", "records", "interfaces", "exceptions",
            "enums", "realm", "projectfiles");

    @Test
    @DisplayName("Whatever api returns or takes, its class is one the application can name")
    void noInternalTypeInSignatures() throws Exception {
        List<String> hidden = new ArrayList<>();
        for (Class<?> api : apiClasses()) {
            for (Method method : api.getDeclaredMethods()) {
                if (!Modifier.isPublic(method.getModifiers()) || method.isSynthetic()) {
                    continue;
                }
                List<Type> types = new ArrayList<>(List.of(method.getGenericParameterTypes()));
                types.add(method.getGenericReturnType());
                types.stream().flatMap(PublicApiTest::classesOf)
                        .filter(type -> type.getName().startsWith("com.projectt48.T10."))
                        .filter(type -> !EXPORTED.contains(type.getName().split("\\.")[3]))
                        .forEach(type -> hidden.add(api.getSimpleName() + "." + method.getName() + ": " + type.getName()));
            }
        }
        assertEquals(List.of(), hidden);
    }

    private static Stream<Class<?>> classesOf(Type type) {
        if (type instanceof Class<?> one) {
            return Stream.of(one.isArray() ? one.getComponentType() : one);
        }
        if (type instanceof ParameterizedType generic) {
            return Stream.concat(classesOf(generic.getRawType()),
                    Stream.of(generic.getActualTypeArguments()).flatMap(PublicApiTest::classesOf));
        }
        return Stream.empty();
    }

    private static List<Class<?>> apiClasses() throws IOException, ClassNotFoundException {
        List<Class<?>> classes = new ArrayList<>();
        try (Stream<Path> files = Files.list(Path.of("target/classes/com/projectt48/T10/api"))) {
            for (String name : files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(".class") && !name.contains("$")).toList()) {
                Class<?> type = Class.forName("com.projectt48.T10.api." + name.substring(0, name.length() - 6));
                if (Modifier.isPublic(type.getModifiers())) {
                    classes.add(type);
                }
            }
        }
        assertTrue(classes.size() > 15, "The classes of the api must be found");
        return classes;
    }

    /**
     * globalModel writes these names in the databases and in T10's files, and refuses a document naming
     * another class: moved or renamed, every password, passkey or account written before is unreadable.
     */
    @Test
    @DisplayName("The classes whose name is written in what T10 stores stay where they are")
    void storedClassesKeepTheirName() throws ClassNotFoundException {
        for (String name : List.of("AccountBlob", "BootstrapAdminInfo", "DbCredentials", "HashParameters",
                "KeyServerChoice", "PasswordEmergency", "PasswordPolicyOverride", "PendingAccount", "PendingOrderBlob",
                "RealmConfigOverride", "RenewalPolicy", "SecondFactorEmergency", "StoredPasskey")) {
            assertEquals(name, Class.forName("com.projectt48.T10.records." + name).getSimpleName());
        }
    }

    @Test
    @DisplayName("A realm's configuration is handed over without its captcha secret, which T10 still has")
    void configurationWithoutSecret() {
        AppConfig config = AppContext.get().getConfig(HOST_REALM).withCaptcha(CaptchaProvider.TURNSTILE, "site", "secret");

        AppConfig handedOver = config.withoutSecrets();

        assertNull(handedOver.getCaptchaSecretKey());
        assertEquals("site", handedOver.getCaptchaSiteKey());
        assertEquals(config.getRealmId(), handedOver.getRealmId());
        assertEquals("secret", config.getCaptchaSecretKey());
        assertNull(Realms.getRealmConfig(HOST_REALM).orElseThrow().getCaptchaSecretKey());
        assertNull(Realms.getCurrentRealmConfig(new FakeHttpSession()).getCaptchaSecretKey());
    }

    @Test
    @DisplayName("The address and the request's id the wrong way round: said, not searched for")
    void addressBeforeId() {
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.commitRegistration(HOST_REALM, "id", "somebody@example.com", new FakeHttpSession()));
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.getAccountRequest(HOST_REALM, "id", "somebody@example.com"));
    }

    @Test
    @DisplayName("A provider asked for starts from the strictest, and its secret is not written in a log")
    void providerRequest() {
        OidcProviderRequest request = OidcProviderRequest.of("p", "https://idp.example", "client", "very-secret");

        assertTrue(request.requireEmailVerified());
        assertFalse(request.logoutAtProvider());
        assertFalse(request.toString().contains("very-secret"));
        assertEquals("very-secret", request.withDisplayName("P").withScopes(List.of("openid")).clientSecret());
    }
}
