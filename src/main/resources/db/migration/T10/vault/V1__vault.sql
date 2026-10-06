-- Base « coffre » : de quoi vérifier et déchiffrer, sans rien qui dise à qui.
--
-- Chaque entrée n'est nommée que par un identifiant opaque, que seules les bases « comptes » et
-- « configuration » relient à quelqu'un ou à quelque chose. On écrit l'entrée du coffre avant la
-- ligne qui la nomme, et on supprime la ligne avant l'entrée : un échec entre les deux laisse au pire
-- une entrée orpheline, jamais une référence vers rien. Les orphelines sont supprimées par
-- VaultOrphanSweep, au-delà d'un délai de grâce compté depuis createdAt (docs/PLAN-TROIS-BASES.md).

-- confEncryptKeyVault — clés de chiffrement, une par valeur chiffrée (secret de second facteur,
-- secret client OIDC, clé secrète de captcha) ; la valeur chiffrée reste dans sa propre base.
CREATE TABLE IF NOT EXISTS confEncryptKeyVault (
    idTransaction VARCHAR(180) PRIMARY KEY,
    keySymmetric VARCHAR(500) NOT NULL,
    createdAt BIGINT NOT NULL
);

-- confHashValueVault — empreintes (mots de passe, clés de secours, appareils, jetons d'API), sous
-- leur idHash.
CREATE TABLE IF NOT EXISTS confHashValueVault (
    idHash VARCHAR(100) PRIMARY KEY,
    hashData VARCHAR(500) NOT NULL,
    createdAt BIGINT NOT NULL
);

-- confHashParameterVault — comment chaque empreinte a été faite (sel, algorithme, niveau), pour
-- relever le niveau sans invalider les empreintes existantes, et combien de vérifications depuis sa
-- dernière réécriture. Va et vient avec son empreinte de confHashValueVault (même idHash).
CREATE TABLE IF NOT EXISTS confHashParameterVault (
    idHash VARCHAR(100) PRIMARY KEY,
    parametersJson VARCHAR(1000) NOT NULL,
    verifyCount BIGINT NOT NULL DEFAULT 0
);

-- confInstallation — à quelle installation T10 appartient cette base, et quelle base de cette
-- installation elle est : une seule ligne, la même installation dans les trois bases, un sceau propre
-- à chacune (docs/PLAN-STRUCTURE-BASES.md). Une base dont l'installation diffère des deux autres, ou
-- dont le sceau n'est plus celui que la structure enregistrée attend, n'est jamais ouverte comme si
-- elle allait avec elles.
CREATE TABLE IF NOT EXISTS confInstallation (
    installationId VARCHAR(64) NOT NULL PRIMARY KEY,
    placeSeal VARCHAR(64) NOT NULL,
    createdAt BIGINT NOT NULL
);
