package com.projectt48.T10.Service;

import com.projectt48.T10.db.DatabaseTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the header-based device-recognition tokens, in particular the single-use rotation: each
 * successful login issues a fresh token and invalidates the presented one. A rotation that failed
 * to invalidate the old value would turn a one-shot bearer token into a permanent one.
 */
class DeviceTokenServiceTest extends DatabaseTestBase {

    private static final String REALM = "realm-devices";

    private DeviceTokenService service;
    private String idUser;

    @BeforeEach
    void setUp() {
        service = new DeviceTokenService(dbManager);
        idUser = "user-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("A first-time device is issued a token and is not recognized beforehand")
    void firstTimeIssuance() {
        assertFalse(service.isRecognized(idUser, REALM, "jamais-emis"),
                "Un jeton jamais émis ne doit pas être reconnu");

        String issued = service.verifyAndRotate(idUser, REALM, null);

        assertNotNull(issued, "Une première connexion doit émettre un jeton");
        assertTrue(service.isRecognized(idUser, REALM, issued), "Le jeton émis doit être reconnu ensuite");
    }

    @Test
    @DisplayName("Rotation invalidates the presented token and issues a new one")
    void rotationInvalidatesThePreviousToken() {
        String first = service.verifyAndRotate(idUser, REALM, null);
        String second = service.verifyAndRotate(idUser, REALM, first);

        assertNotEquals(first, second, "Chaque connexion doit émettre un jeton neuf");
        assertTrue(service.isRecognized(idUser, REALM, second), "Le nouveau jeton doit être reconnu");
        assertFalse(service.isRecognized(idUser, REALM, first),
                "Le jeton présenté doit être invalidé : à usage unique, jamais réutilisable");
    }

    @Test
    @DisplayName("Recognition alone never consumes the token")
    void recognitionIsReadOnly() {
        String token = service.verifyAndRotate(idUser, REALM, null);

        // isRecognized runs before authentication (to pick the rate-limit cap): a wrong password
        // must not burn the legitimate device's token.
        assertTrue(service.isRecognized(idUser, REALM, token));
        assertTrue(service.isRecognized(idUser, REALM, token),
                "Vérifier la reconnaissance ne doit pas consommer le jeton");
    }

    @Test
    @DisplayName("Several devices coexist without invalidating each other")
    void severalDevicesCoexist() {
        String laptop = service.verifyAndRotate(idUser, REALM, null);
        String phone = service.verifyAndRotate(idUser, REALM, null);

        assertTrue(service.isRecognized(idUser, REALM, laptop), "Le premier appareil reste reconnu");
        assertTrue(service.isRecognized(idUser, REALM, phone), "Le second appareil est reconnu");

        // Rotating one device must leave the other's token alone.
        String laptopRenewed = service.verifyAndRotate(idUser, REALM, laptop);
        assertTrue(service.isRecognized(idUser, REALM, laptopRenewed));
        assertTrue(service.isRecognized(idUser, REALM, phone),
                "La rotation d'un appareil ne doit pas déconnecter les autres");
    }

    @Test
    @DisplayName("Tokens are scoped to their user and realm")
    void tokensAreScopedToUserAndRealm() {
        String T10User = "user-" + UUID.randomUUID();
        String token = service.verifyAndRotate(idUser, REALM, null);

        assertFalse(service.isRecognized(T10User, REALM, token),
                "Le jeton d'un utilisateur ne doit pas être reconnu pour un autre");
        assertFalse(service.isRecognized(idUser, "autre-realm", token),
                "Le jeton d'un realm ne doit pas valoir sur un autre realm");
    }

    @Test
    @DisplayName("An unmatched presented token still yields a fresh issuance")
    void unmatchedTokenStillIssues() {
        // Cleared browser storage, or a token from a wiped install: recognition fails, but the
        // login itself already succeeded, so the device must still walk away with a usable token.
        String issued = service.verifyAndRotate(idUser, REALM, "jeton-inconnu");

        assertNotNull(issued);
        assertTrue(service.isRecognized(idUser, REALM, issued));
    }

    @Test
    @DisplayName("Blank or null presented tokens are handled without throwing")
    void blankTokensAreHandled() {
        assertFalse(service.isRecognized(idUser, REALM, null));
        assertFalse(service.isRecognized(idUser, REALM, "   "));
        assertFalse(service.isRecognized(null, REALM, "peu-importe"));
        assertFalse(service.isRecognized(idUser, null, "peu-importe"));

        assertNotNull(service.verifyAndRotate(idUser, REALM, "   "),
                "Un jeton présenté vide doit être traité comme une première émission");
    }

    @Test
    @DisplayName("GDPR deletion removes every device of the user on that realm")
    void deleteAllRemovesEveryDevice() {
        String laptop = service.verifyAndRotate(idUser, REALM, null);
        String phone = service.verifyAndRotate(idUser, REALM, null);

        service.deleteAll(idUser, REALM);

        assertFalse(service.isRecognized(idUser, REALM, laptop));
        assertFalse(service.isRecognized(idUser, REALM, phone));
    }

    @Test
    @DisplayName("Past the cap, the oldest devices are forgotten")
    void oldestDevicesAreForgottenPastTheCap() {
        // Without a cap, every login of a client not keeping its token added a row — and every later
        // recognition scanned them all, one hash comparison each.
        DeviceTokenService capped = new DeviceTokenService(dbManager, 2);
        String first = capped.verifyAndRotate(idUser, REALM, null);
        String second = capped.verifyAndRotate(idUser, REALM, null);
        String third = capped.verifyAndRotate(idUser, REALM, null);

        assertFalse(capped.isRecognized(idUser, REALM, first), "Le plus ancien appareil doit être oublié");
        assertTrue(capped.isRecognized(idUser, REALM, second));
        assertTrue(capped.isRecognized(idUser, REALM, third));
    }
}
