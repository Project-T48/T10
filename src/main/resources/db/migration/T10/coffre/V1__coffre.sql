-- Base « coffre » : de quoi vérifier et déchiffrer, sans rien qui dise à qui.
--
-- Chaque entrée n'est nommée que par un identifiant opaque, que seules les bases « comptes » et
-- « configuration » relient à quelqu'un ou à quelque chose. Supprimer l'entrée du coffre avant la
-- ligne qui la nomme : un échec entre les deux laisse au pire une entrée orpheline, jamais une
-- référence vers rien (docs/PLAN-TROIS-BASES.md).

-- confEncryptKeyVault — clés de chiffrement, une par valeur chiffrée (secret de second facteur,
-- secret client OIDC, clé secrète de captcha) ; la valeur chiffrée reste dans sa propre base.
CREATE TABLE IF NOT EXISTS confEncryptKeyVault (
    idTransaction VARCHAR(180) PRIMARY KEY,
    keySymmetric VARCHAR(500) NOT NULL
);

-- confHashValueVault — empreintes (mots de passe, clés de secours, appareils, jetons d'API), sous
-- leur idHash.
CREATE TABLE IF NOT EXISTS confHashValueVault (
    idHash VARCHAR(100) PRIMARY KEY,
    hashData VARCHAR(500) NOT NULL
);

-- confHashParameterVault — comment chaque empreinte a été faite (sel, algorithme, niveau), pour
-- relever le niveau sans invalider les empreintes existantes, et combien de vérifications depuis sa
-- dernière réécriture.
CREATE TABLE IF NOT EXISTS confHashParameterVault (
    idHash VARCHAR(100) PRIMARY KEY,
    parametersJson VARCHAR(1000) NOT NULL,
    verifyCount BIGINT NOT NULL DEFAULT 0
);
