package com.projectt48.T10.spi;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;

import java.util.Optional;

/**
 * The captcha component (T10-vaadin), found through ServiceLoader: it draws the challenge and
 * verifies it. Without one, no realm's captcha applies — a captcha nobody can be shown would only
 * lock every form it stands in front of.
 */
public interface CaptchaComponent {

    /** Its rules on T10's databases — opened once per AppContext. */
    Rules open(DbManager configuration, DbManager vault);

    /** The captcha each realm stands behind, and what the administration screen recorded. */
    interface Rules {

        /**
         * The captcha in front of this realm: what it declares in code, unless the administration
         * screen recorded another.
         */
        AppConfig effective(AppConfig realmConfig);

        /** What the administration screen recorded for this realm, empty when nothing was. */
        Optional<CaptchaConfig> stored(String realmId);

        /** Records this realm's captcha. */
        void store(String realmId, CaptchaProvider provider, String siteKey, String secretKey);

        /** Forgets what was recorded: the realm's own declaration applies again. */
        void reset(String realmId);
    }
}
