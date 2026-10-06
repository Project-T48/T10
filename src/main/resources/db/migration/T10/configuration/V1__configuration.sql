-- Base « configuration » : comment l'installation se comporte, au-delà de ce que l'application
-- déclare. Les secrets qu'elle garde (secret client OIDC, clé secrète de captcha) y sont chiffrés,
-- leurs clés au coffre (docs/PLAN-TROIS-BASES.md). SQL valable pour H2 et PostgreSQL ;
-- ${idColumnDefinition} est la clé primaire auto-incrémentée du moteur.

-- confRealmSetting — réglages d'un realm modifiés depuis le panneau d'administration, au-dessus de ce
-- que le code déclare : un réglage par nom (« realmConfig », « passwordPolicy »…), sa valeur en JSON.
-- Un champ absent de la valeur se lit « jamais réglé » : le code du realm décide.
CREATE TABLE IF NOT EXISTS confRealmSetting (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    settingName VARCHAR(100) NOT NULL,
    settingJson VARCHAR(4000) NOT NULL,
    CONSTRAINT uk_realmsetting_realm_name UNIQUE (realmId, settingName)
);

-- confOidcProvider — fournisseurs d'identité déclarés sur un realm ; clientSecret chiffré.
CREATE TABLE IF NOT EXISTS confOidcProvider (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    providerId VARCHAR(255) NOT NULL,
    displayName VARCHAR(255),
    clientId VARCHAR(500) NOT NULL,
    clientSecret VARCHAR(2000),
    clientSecretLevel VARCHAR(20),
    clientSecretAlgo VARCHAR(20),
    authorizationEndpoint VARCHAR(1000) NOT NULL,
    tokenEndpoint VARCHAR(1000) NOT NULL,
    jwksUri VARCHAR(1000) NOT NULL,
    issuer VARCHAR(500) NOT NULL,
    scopes VARCHAR(1000),
    userinfoEndpoint VARCHAR(1000),
    requireEmailVerified BOOLEAN NOT NULL DEFAULT TRUE,
    prompt VARCHAR(32),
    CONSTRAINT uk_oidcprovider_realm_provider UNIQUE (realmId, providerId)
);

-- confCaptchaConfig — le captcha d'un realm, réglé depuis le panneau ; captchaSecretKey chiffrée.
CREATE TABLE IF NOT EXISTS confCaptchaConfig (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    captchaProvider VARCHAR(20) NOT NULL,
    captchaSiteKey VARCHAR(500),
    captchaSecretKey VARCHAR(2000),
    captchaSecretKeyLevel VARCHAR(20),
    captchaSecretKeyAlgo VARCHAR(20),
    CONSTRAINT uk_captchaconfig_realm UNIQUE (realmId)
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
