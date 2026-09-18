package com.projectt48.T10.context;

import com.projectt48.T10.Service.Rgpd;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the realm registry against a real AppContext — the singleton every other component
 * resolves realms through — plus the GDPR deletion cascade, which is a hand-maintained list of
 * per-service calls and therefore the easiest thing in the codebase to leave incomplete when a new
 * user-owned table appears (it was patched twice while device tokens and user blocks were added).
 * <p>
 * AppContext is a process-wide singleton with no reset, so realms registered here persist for the
 * whole JVM. Realm ids come from the class simple name, so this class works with the two existing
 * definitions (T10, T11) rather than inventing more.
 */
class AppContextRealmTest extends AppContextTestBase {

    @Test
    @DisplayName("A registered realm is resolvable by its id")
    void registeredRealmIsResolvable() {
        assertEquals(HOST_REALM, AppContext.get().getConfig(HOST_REALM).getRealmId());
        assertTrue(AppContext.get().isRealmRegistered(HOST_REALM));
    }

    @Test
    @DisplayName("The declared default realm is the one resolved")
    void declaredDefaultRealmIsResolved() {
        assertEquals(HOST_REALM, AppContext.get().getDefaultRealmId());
    }

    @AccountRealm(access = RouteAccess.PUBLIC)
    private static final class PageNamingNoRealm {
    }

    @Test
    @DisplayName("A page that names no realm belongs to the application's default realm")
    void unnamedRealmFollowsTheDefault() {
        // The annotation's own default, read the way the filters read it — not a hand-written
        // DefaultRealm.class, which would pass even if the annotation still defaulted elsewhere.
        Class<? extends FullRealmDefinition> declared =
                PageNamingNoRealm.class.getAnnotation(AccountRealm.class).valueRealm();

        assertEquals(HOST_REALM, AppContext.get().getConfigByRealmClass(
                AppContext.get().resolveAnnotationDefaultRealmClass(declared)).getRealmId());
    }

    @Test
    @DisplayName("T10's internal realm, asked for by class, is the internal realm")
    void internalRealmIsTakenAtItsWord() {
        // T10.class used to double as the "no realm named" placeholder, so this lookup answered
        // with the application's default realm: one class, two realms.
        assertEquals(TECHNICAL_REALM, AppContext.get().getConfigByRealmClass(T10.class).getRealmId());
    }

    @Test
    @DisplayName("A session left on the internal realm follows the default realm instead")
    void sessionLeftOnInternalRealmFollowsTheDefault() {
        // Recorded while no default realm existed yet; honouring it once one does would leave the
        // visitor on a realm where nobody can sign in. The thread's realm context is cleared so the
        // answer cannot come from whatever an earlier test left in it.
        UserSessionContext.clearCurrentRealm();
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveRequestedRealmClass(session, T10.class);

        assertEquals(HOST_REALM, TargetUrlCache.displayRequestRealmConfig(session).getRealmId());
    }

    @Test
    @DisplayName("An unknown realm falls back to the default rather than failing")
    void unknownRealmFallsBackToDefault() {
        // Deliberate: a stale link or a typo lands the visitor on the default realm instead of an
        // error page.
        assertEquals(HOST_REALM,
                AppContext.get().getConfig("realm-qui-n-existe-pas").getRealmId());
    }

    @Test
    @DisplayName("The technical realm cannot be made the default")
    void technicalRealmCannotBecomeDefault() {
        // As default it would become the fallback target for every unknown realmId — sending
        // users to a realm where login is disabled and no account can exist.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> AppContext.get().setDefaultRealm("T10"));

        assertTrue(refused.getMessage().contains("technique"),
                "Le refus doit expliquer qu'il s'agit du realm technique : " + refused.getMessage());
        assertEquals(HOST_REALM, AppContext.get().getDefaultRealmId(),
                "Le realm par défaut ne doit pas avoir bougé");
    }

    @Test
    @DisplayName("The technical realm is flagged as such once registered")
    void technicalRealmKeepsItsFlag() {
        // Registration runs the config through mergeRealmOverride, which rebuilds it from a
        // persisted override — the flag must survive that rebuild, or the ghost realm reappears
        // in the admin panel and gets an admin account again.
        assertTrue(AppContext.get().getConfig("T10").isTechnicalRealm(),
                "Le marqueur technique doit survivre à l'enregistrement");
        assertFalse(AppContext.get().getConfig(HOST_REALM).isTechnicalRealm());
    }

    @Test
    @DisplayName("A realm without captcha keeps no captcha when bound to itself")
    void realmWithoutCaptchaStaysUngated() {
        AppConfig resolved = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), false);

        assertEquals(CaptchaProvider.NONE, resolved.getCaptchaProvider(),
                "allRealm=false ne doit jamais emprunter le captcha d'un autre realm");
    }

    @Test
    @DisplayName("The GDPR cascade erases every trace of the user on the realm")
    void gdprCascadeErasesEverything() {
        String realmId = HOST_REALM;
        String email = "rgpd-" + UUID.randomUUID() + "@example.com";

        String idUser = AppContext.get().getUserService()
                .registerNewAccount(realmId, email, "rgpd-" + UUID.randomUUID(), "MotDePasse2024!", null, Role.USER);

        // Give the account something in every user-owned table the cascade is meant to cover.
        AppContext.get().getKeyService().setKeys(idUser, realmId, true);
        AppContext.get().getDeviceTokenService().verifyAndRotate(idUser, realmId, null);
        AppContext.get().getUserBlockService().setBlock(idUser, realmId, "admin-1", 3_600_000L);
        AppContext.get().getRoleService().addRole(realmId, idUser, Role.ADMIN);

        assertTrue(AppContext.get().getKeyService().getCountKey(idUser, realmId) > 0, "préparation : clés");
        assertTrue(AppContext.get().getRoleService().hasRole(realmId, idUser, Role.ADMIN), "préparation : rôle");

        Rgpd.deleteAllReamlAndUser(idUser);

        assertEquals(0, AppContext.get().getKeyService().getCountKey(idUser, realmId),
                "Les clés de secours doivent être supprimées");
        assertTrue(AppContext.get().getRoleService().getRoles(realmId, idUser).isEmpty(),
                "Les rôles doivent être supprimés");
        assertTrue(AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId).isEmpty(),
                "Les blocages doivent être supprimés");
        assertTrue(AppContext.get().getUserService().realmIds(idUser).isEmpty(),
                "Les liaisons de realm doivent être supprimées");
        assertTrue(AppContext.get().getUserService().email(idUser).isEmpty(),
                "L'identité globale doit être supprimée");
    }

    @Test
    @DisplayName("Registering the same realm twice does not duplicate it")
    void registeringTwiceIsIdempotent() {
        int before = AppContext.get().getAllConfigs().size();
        AppContext.registerRealm(AppContext.get().getConfig(HOST_REALM), dbManager, AppContext.get().getKeyService());

        assertEquals(before, AppContext.get().getAllConfigs().size(),
                "Réenregistrer un realm connu ne doit pas créer de doublon");
    }
}
