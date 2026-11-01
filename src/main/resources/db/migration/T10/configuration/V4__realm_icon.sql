-- confRealmIcon — l'image qu'un administrateur a envoyée pour un realm : PNG, JPEG ou WebP, 256 Kio au
-- plus, en base64. Une table à part : une image ne tient pas dans confRealmSetting, où le réglage du
-- realm ne garde que son empreinte (digest), ce que montre l'historique de configuration.
CREATE TABLE IF NOT EXISTS confRealmIcon (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    contentType VARCHAR(20) NOT NULL,
    base64Content VARCHAR(360000) NOT NULL,
    digest VARCHAR(16) NOT NULL,
    CONSTRAINT uk_realmicon_realm UNIQUE (realmId)
);
