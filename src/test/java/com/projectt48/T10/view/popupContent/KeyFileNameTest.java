package com.projectt48.T10.view.popupContent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The name the recovery keys are downloaded under. */
@Tag("access")
class KeyFileNameTest {

    @Test
    @DisplayName("Two accounts of one realm download their keys under two names")
    void realmAndAccountInTheName() {
        assertEquals("Alpha-u1-key.txt", DisplaySecureKey.fileName("Alpha", "u1"));
        assertEquals("Alpha-admin-alpha-key.txt", DisplaySecureKey.fileName("Alpha", "admin-alpha"));
    }

    @Test
    @DisplayName("A username cannot turn the file name into a path")
    void usernameIsMadeSafe() {
        assertEquals("Alpha-.._.._x_y-key.txt", DisplaySecureKey.fileName("Alpha", "../..\\x:y"));
        assertEquals("Beta-Zoé_R-key.txt", DisplaySecureKey.fileName("Beta", " Zoé R "));
    }

    @Test
    @DisplayName("No account known: the realm alone, as before")
    void noAccountKnown() {
        assertEquals("Alpha-key.txt", DisplaySecureKey.fileName("Alpha", null));
        assertEquals("Alpha-key.txt", DisplaySecureKey.fileName("Alpha", " "));
    }
}
