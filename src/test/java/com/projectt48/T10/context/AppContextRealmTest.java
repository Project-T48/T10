package com.projectt48.T10.context;

import com.projectt48.T10.api.Otp;
import com.projectt48.T10.exceptions.UnknownRealmException;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.service.RgpdService;
import com.projectt48.T10.enums.DefaultRealmRefusal;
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
import org.junit.jupiter.api.Tag;

import java.util.Optional;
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
 */
@Tag("platform")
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
        // The annotation's own default, read the way the filters read it
        Class<? extends FullRealmDefinition> declared =
                PageNamingNoRealm.class.getAnnotation(AccountRealm.class).valueRealm();

        assertEquals(HOST_REALM, AppContext.get().getConfigByRealmClass(
                AppContext.get().resolveAnnotationDefaultRealmClass(declared)).getRealmId());
    }

    @Test
    @DisplayName("T10's internal realm, asked for by class, is the internal realm")
    void internalRealmIsTakenAtItsWord() {
        assertEquals(TECHNICAL_REALM, AppContext.get().getConfigByRealmClass(T10.class).getRealmId());
    }

    @Test
    @DisplayName("A session left on the internal realm follows the default realm instead")
    void sessionLeftOnInternalRealmFollowsTheDefault() {
        // Recorded while no default realm existed yet
        UserSessionContext.clearCurrentRealm();
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveRequestedRealmClass(session, T10.class);

        assertEquals(HOST_REALM, TargetUrlCache.displayRequestRealmConfig(session).getRealmId());
    }

    @Test
    @DisplayName("The technical realm cannot be made the default")
    void technicalRealmCannotBecomeDefault() {
        // As default it would become the fallback target for every unknown realmId
        assertEquals(Optional.of(DefaultRealmRefusal.NOT_ELIGIBLE), AppContext.get().refusalAsDefault("T10"));
        assertThrows(IllegalStateException.class,
                () -> AppContext.get().chooseDefaultRealmAtNextStart(HOST_REALM, "T10"));
        assertTrue(AppContext.get().pendingDefaultRealm().isEmpty(), "Nothing chosen for the next start");
        assertEquals(HOST_REALM, AppContext.get().getDefaultRealmId(),
                "The default realm must not have moved");
    }

    @Test
    @DisplayName("The technical realm is flagged as such once registered")
    void technicalRealmKeepsItsFlag() {
        // Registration runs the config through mergeRealmOverride, which rebuilds it from a
        // persisted override
        assertTrue(AppContext.get().getConfig("T10").isTechnicalRealm(),
                "The technical marker must survive registration");
        assertFalse(AppContext.get().getConfig(HOST_REALM).isTechnicalRealm());
    }

    @Test
    @DisplayName("A realm without captcha keeps no captcha when bound to itself")
    void realmWithoutCaptchaStaysUngated() {
        AppConfig resolved = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), false);

        assertEquals(CaptchaProvider.NONE, resolved.getCaptchaProvider(),
                "allRealm=false must never borrow another realm's captcha");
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

        assertTrue(AppContext.get().getKeyService().getCountKey(idUser, realmId) > 0, "preparation: keys");
        assertTrue(AppContext.get().getRoleService().hasRole(realmId, idUser, Role.ADMIN), "preparation: role");

        RgpdService.deleteAllRealmsAndUser(idUser);

        assertEquals(0, AppContext.get().getKeyService().getCountKey(idUser, realmId),
                "The rescue keys must be deleted");
        assertTrue(AppContext.get().getRoleService().getRoles(realmId, idUser).isEmpty(),
                "The roles must be deleted");
        assertTrue(AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId).isEmpty(),
                "The blocks must be deleted");
        assertTrue(AppContext.get().getUserService().realmIds(idUser).isEmpty(),
                "The realm links must be deleted");
        assertTrue(AppContext.get().getUserService().email(idUser).isEmpty(),
                "The global identity must be deleted");
    }

    @Test
    @DisplayName("Registering the same realm twice does not duplicate it")
    void registeringTwiceIsIdempotent() {
        int before = AppContext.get().getAllConfigs().size();
        AppContext.registerRealm(AppContext.get().getConfig(HOST_REALM), databases, AppContext.get().getKeyService());

        assertEquals(before, AppContext.get().getAllConfigs().size(),
                "Registering a known realm again must not create a duplicate");
    }

    @Test
    @DisplayName("A realm nobody bears is refused by its name, never answered with another's settings")
    void unknownRealmIsRefused() {
        assertThrows(UnknownRealmException.class, () -> AppContext.get().getConfig("NoSuchRealm"));
        assertThrows(UnknownRealmException.class, () -> Otp.isUseOtp("NoSuchRealm", "somebody"));
        assertThrows(UnknownRealmException.class, () -> Password.policyOf("NoSuchRealm"));
        assertEquals(HOST_REALM, AppContext.get().getConfig(null).getRealmId(), "None named: the default one");
        assertEquals(HOST_REALM, AppContext.get().getConfigOfRows("NoSuchRealm").getRealmId());
    }
}
