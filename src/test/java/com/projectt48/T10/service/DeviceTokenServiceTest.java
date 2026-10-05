package com.projectt48.T10.service;

import com.projectt48.T10.db.DatabaseTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the header-based device-recognition tokens, in particular the single-use rotation: each
 * successful login issues a fresh token and invalidates the presented one.
 */
@Tag("authentication")
@Tag("slow")
class DeviceTokenServiceTest extends DatabaseTestBase {

    private static final String REALM = "realm-devices";

    private DeviceTokenService service;
    private String idUser;

    @BeforeEach
    void setUp() {
        service = new DeviceTokenService(dbManager, vault);
        idUser = "user-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("A first-time device is issued a token and is not recognized beforehand")
    void firstTimeIssuance() {
        assertFalse(service.isRecognized(idUser, REALM, "never-issued"),
                "A token never issued must not be recognised");

        String issued = service.verifyAndRotate(idUser, REALM, null);

        assertNotNull(issued, "A first login must issue a token");
        assertTrue(service.isRecognized(idUser, REALM, issued), "The issued token must be recognised afterwards");
    }

    @Test
    @DisplayName("Rotation invalidates the presented token and issues a new one")
    void rotationInvalidatesThePreviousToken() {
        String first = service.verifyAndRotate(idUser, REALM, null);
        String second = service.verifyAndRotate(idUser, REALM, first);

        assertNotEquals(first, second, "Every login must issue a new token");
        assertTrue(service.isRecognized(idUser, REALM, second), "The new token must be recognised");
        assertFalse(service.isRecognized(idUser, REALM, first),
                "The presented token must be invalidated: single use, never reusable");
    }

    @Test
    @DisplayName("Recognition alone never consumes the token")
    void recognitionIsReadOnly() {
        String token = service.verifyAndRotate(idUser, REALM, null);

        // isRecognized runs before authentication (to pick the rate-limit cap): a wrong password
        // must not burn the legitimate device's token.
        assertTrue(service.isRecognized(idUser, REALM, token));
        assertTrue(service.isRecognized(idUser, REALM, token),
                "Checking recognition must not consume the token");
    }

    @Test
    @DisplayName("Several devices coexist without invalidating each other")
    void severalDevicesCoexist() {
        String laptop = service.verifyAndRotate(idUser, REALM, null);
        String phone = service.verifyAndRotate(idUser, REALM, null);

        assertTrue(service.isRecognized(idUser, REALM, laptop), "The first device stays recognised");
        assertTrue(service.isRecognized(idUser, REALM, phone), "The second device is recognised");

        // Rotating one device must leave the other's token alone.
        String laptopRenewed = service.verifyAndRotate(idUser, REALM, laptop);
        assertTrue(service.isRecognized(idUser, REALM, laptopRenewed));
        assertTrue(service.isRecognized(idUser, REALM, phone),
                "Rotating one device must not log out the others");
    }

    @Test
    @DisplayName("Tokens are scoped to their user and realm")
    void tokensAreScopedToUserAndRealm() {
        String T10User = "user-" + UUID.randomUUID();
        String token = service.verifyAndRotate(idUser, REALM, null);

        assertFalse(service.isRecognized(T10User, REALM, token),
                "A user's token must not be recognised for another");
        assertFalse(service.isRecognized(idUser, "autre-realm", token),
                "A realm's token must not hold on another realm");
    }

    @Test
    @DisplayName("An unmatched presented token still yields a fresh issuance")
    void unmatchedTokenStillIssues() {
        // Cleared browser storage, or a token from a wiped install: recognition fails, but the
        // login itself already succeeded, so the device must still walk away with a usable token.
        String issued = service.verifyAndRotate(idUser, REALM, "unknown-token");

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
                "A blank presented token must be treated as a first issue");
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
        // Without a cap, every login of a client not keeping its token added a row
        DeviceTokenService capped = new DeviceTokenService(dbManager, vault, 2);
        String first = capped.verifyAndRotate(idUser, REALM, null);
        String second = capped.verifyAndRotate(idUser, REALM, null);
        String third = capped.verifyAndRotate(idUser, REALM, null);

        assertFalse(capped.isRecognized(idUser, REALM, first), "The oldest device must be forgotten");
        assertTrue(capped.isRecognized(idUser, REALM, second));
        assertTrue(capped.isRecognized(idUser, REALM, third));
    }
}
