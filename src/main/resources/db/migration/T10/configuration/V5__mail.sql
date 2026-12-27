-- Envoi de messages (T10 0.0.191, docs/PLAN-MAIL.md) : trois tables, vides tant qu'aucun serveur n'est
-- réglé — sans elles remplies, rien ne change pour personne.
--
-- confMailServer — un serveur d'envoi ; smtpPassword chiffré, sa clé dans le coffre. realmId est le realm
-- d'où il a été réglé, pas ceux qu'il sert.
CREATE TABLE IF NOT EXISTS confMailServer (
    id ${idColumnDefinition},
    serverId VARCHAR(64) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    smtpHost VARCHAR(255) NOT NULL,
    smtpPort INT NOT NULL,
    encryption VARCHAR(16) NOT NULL,
    smtpUser VARCHAR(255),
    smtpPassword VARCHAR(4000),
    senderAddress VARCHAR(255) NOT NULL,
    senderName VARCHAR(255),
    CONSTRAINT uk_mailserver_server UNIQUE (serverId)
);
-- confMailRealm — le serveur que porte un realm, un au plus, et si ce realm exige des adresses confirmées :
-- le réglage part avec le serveur.
CREATE TABLE IF NOT EXISTS confMailRealm (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    serverId VARCHAR(64) NOT NULL,
    addressRequired BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uk_mailrealm_realm UNIQUE (realmId)
);
-- confMailText — un texte de message changé à l'écran, par realm et par langue ; absent, celui de T10.
CREATE TABLE IF NOT EXISTS confMailText (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    language VARCHAR(16) NOT NULL,
    textKey VARCHAR(100) NOT NULL,
    textValue VARCHAR(2000) NOT NULL,
    CONSTRAINT uk_mailtext_key UNIQUE (realmId, language, textKey)
);
