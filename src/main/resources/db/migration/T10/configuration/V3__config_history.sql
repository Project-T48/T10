-- confConfigHistory — l'historique de configuration (T10 0.0.166) : chaque changement de la
-- configuration d'un realm, ou de l'installation (realmId « _installation »), une ligne, d'où qu'il
-- vienne :
--   origin CODE  — les valeurs de la classe du realm appliquées : configId (null au premier démarrage),
--                  application — le nom donné par l'hôte (RealmRegister#application), s'il en a donné un ;
--   origin ADMIN — un écran de T10 ou l'API : actor — le compte, « code » hors requête.
-- changes : les champs changés, en JSON [{"field","before","after"}] ; une valeur secrète y est notée
-- changée, jamais écrite. Un configId n'est appliqué qu'une fois par realm et par instance.
CREATE TABLE IF NOT EXISTS confConfigHistory (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    instance VARCHAR(16) NOT NULL,
    origin VARCHAR(10) NOT NULL,
    configId VARCHAR(255),
    actor VARCHAR(255),
    application VARCHAR(255),
    changedAt BIGINT NOT NULL,
    changes VARCHAR(8000) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_confighistory_realm ON confConfigHistory(realmId, instance, changedAt);
