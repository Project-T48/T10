package com.projectt48.T10.view;

import com.projectt48.T10.enums.MenuSection;
import com.projectt48.T10.records.MenuEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

/** What choosing a row of the account menu refuses to do. */
@Tag("administration")
class MenuActionsTest {

    @Test
    @DisplayName("Logging out of a row that is not a signed-in realm is refused before touching the session")
    void logoutOfARowThatIsNotAConnectionIsRefused() {
        // The checks sit before any session is read: an application passing the wrong row learns
        // it at once, instead of logging out of a realm the visitor never had.
        for (MenuSection section : new MenuSection[]{MenuSection.ADMIN, MenuSection.DEV, MenuSection.AVAILABLE}) {
            MenuEntry entry = new MenuEntry(section, "T11", "Alpha", false);
            assertThrows(IllegalArgumentException.class, () -> MenuActions.logout(entry), section.name());
        }
    }
}
