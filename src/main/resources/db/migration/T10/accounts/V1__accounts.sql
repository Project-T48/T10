-- Base « comptes » : qui existe, sur quel realm, avec quels droits, et ce qui l'entoure.
--
-- Ce qui prouve une identité n'est pas ici : les empreintes et les clés de chiffrement sont dans la
-- base « coffre », que les colonnes de cette base ne nomment que par un identifiant opaque (voir
-- docs/PLAN-TROIS-BASES.md). SQL valable pour H2 et PostgreSQL ; ${idColumnDefinition} est la clé
-- primaire auto-incrémentée du moteur.

-- confUser — une ligne par identité : l'idUser que partagent tous les comptes de la personne, et son
-- adresse.
CREATE TABLE IF NOT EXISTS confUser (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    CONSTRAINT uk_user_iduser UNIQUE (idUser),
    CONSTRAINT uk_user_email UNIQUE (email)
);

-- confUserRealm — une ligne par compte : une identité sur un realm, son identifiant, la référence de
-- l'empreinte de son mot de passe (coffre) et son secret de second facteur chiffré (sa clé au coffre).
-- connectionsCutAt : la dernière coupure de toutes ses connexions (mot de passe changé, verrou
-- d'urgence), en millisecondes ; une session ouverte avant elle est fermée à sa requête suivante.
CREATE TABLE IF NOT EXISTS confUserRealm (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    username VARCHAR(255) NOT NULL,
    password VARCHAR(255) NOT NULL,
    twoFactorSecret VARCHAR(2000),
    twoFactorSecretLevel VARCHAR(20),
    twoFactorSecretAlgo VARCHAR(20),
    connectionsCutAt BIGINT DEFAULT 0 NOT NULL,
    CONSTRAINT uk_realm_iduser UNIQUE (realmId, idUser),
    CONSTRAINT uk_realm_username UNIQUE (realmId, username)
);

-- confUserRole — les rôles d'un compte sur un realm, une liste par compte.
CREATE TABLE IF NOT EXISTS confUserRole (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    idRealm VARCHAR(255) NOT NULL,
    listRole VARCHAR(255) NOT NULL,
    CONSTRAINT uk_role_realm_user UNIQUE (idUser, idRealm)
);

-- confUserSetting — préférences d'une identité (thème, langue), communes à tous ses realms.
CREATE TABLE IF NOT EXISTS confUserSetting (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    settingKey VARCHAR(255) NOT NULL,
    settingValue VARCHAR(255),
    CONSTRAINT uk_realm_user_key UNIQUE (idUser, settingKey)
);

-- userBlock — blocages posés par un administrateur : sur un realm, ou sur tous quand idRealm est nul.
CREATE TABLE IF NOT EXISTS userBlock (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100),
    idUserOrderBlock VARCHAR(100) NOT NULL,
    timestampStart BIGINT NOT NULL,
    timestampEnd BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_userBlock_idUser ON userBlock(idUser);

-- userKey — clés de secours, à usage unique. valueKey est la référence de l'empreinte (coffre),
-- jamais la clé.
CREATE TABLE IF NOT EXISTS userKey (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    idKey VARCHAR(100) NOT NULL,
    valueKey VARCHAR(255) NOT NULL,
    CONSTRAINT uk_userkey_idkey UNIQUE (idKey)
);
CREATE INDEX IF NOT EXISTS idx_userKey_idUser ON userKey(idUser);

-- userWebAuthnCredential — passkeys d'un compte sur un realm. Une passkey se révoque (revokedAt), elle
-- ne se supprime qu'avec le compte. Une clé publique n'est pas un secret : elle reste ici.
CREATE TABLE IF NOT EXISTS userWebAuthnCredential (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    credentialId VARCHAR(500) NOT NULL,
    label VARCHAR(255),
    credentialJson VARCHAR(8000) NOT NULL,
    createdAtEpochMs BIGINT NOT NULL,
    revokedAt BIGINT,
    CONSTRAINT uk_webauthn_credential_id UNIQUE (credentialId)
);
CREATE INDEX IF NOT EXISTS idx_webauthn_idUser_idRealm ON userWebAuthnCredential(idUser, idRealm);

-- userDeviceToken — appareils reconnus, qui assouplissent la limitation de débit ; tokenHash est la
-- référence de l'empreinte (coffre).
CREATE TABLE IF NOT EXISTS userDeviceToken (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    tokenHash VARCHAR(255) NOT NULL,
    createdAt BIGINT NOT NULL,
    lastUsedAt BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_deviceToken_idUser_idRealm ON userDeviceToken(idUser, idRealm);

-- userApiToken — jetons Bearer des programmes : un identifiant public, la référence de l'empreinte du
-- secret (coffre), et les rôles qu'il porte.
CREATE TABLE IF NOT EXISTS userApiToken (
    id ${idColumnDefinition},
    publicId VARCHAR(100) NOT NULL,
    secretHash VARCHAR(255) NOT NULL,
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    label VARCHAR(200),
    roles VARCHAR(255),
    createdAt BIGINT NOT NULL,
    lastUsedAt BIGINT,
    expiresAt BIGINT,
    revokedAt BIGINT,
    CONSTRAINT uk_apitoken_publicid UNIQUE (publicId)
);
CREATE INDEX IF NOT EXISTS idx_apiToken_idUser_idRealm ON userApiToken(idUser, idRealm);

-- confAccountBlobVerif — demandes de création de compte : un document scellé qui devient un compte
-- une fois chaque accord donné. Chaque accord a sa colonne, un nom de StatusAccountInVerify :
--   requestApprovalUser  — le titulaire de l'adresse (elle appartenait déjà à une identité) ;
--   requestApprovalAdmin — un administrateur du realm (le realm valide ses inscriptions).
-- 'verified' quand l'accord n'est pas requis ou qu'il est donné, 'noVerified' tant qu'il est attendu,
-- 'rejected' refusé, 'reopened' refus levé. La demande attend tant qu'elle porte un document.
-- passwordHashRef et secretVaultRef nomment les entrées du coffre que le document utilise.
CREATE TABLE IF NOT EXISTS confAccountBlobVerif (
    id ${idColumnDefinition},
    idRequest VARCHAR(100) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    requestApprovalUser VARCHAR(50) NOT NULL,
    requestApprovalAdmin VARCHAR(50) NOT NULL,
    blobAccount VARCHAR(8000),
    createdAt BIGINT NOT NULL,
    lastModif BIGINT,
    usernameRequested VARCHAR(255),
    browserContext VARCHAR(255),
    passwordHashRef VARCHAR(100),
    secretVaultRef VARCHAR(180),
    CONSTRAINT uk_account_verif_request UNIQUE (idRequest, email)
);
CREATE INDEX IF NOT EXISTS idx_account_verif_email ON confAccountBlobVerif(email);
CREATE INDEX IF NOT EXISTS idx_account_verif_realm_created ON confAccountBlobVerif(realmId, createdAt);

-- confUserRegistrationStep — les étapes de son realm qu'un compte a terminées, nommées par la classe
-- de leur vue. Seul le fait est gardé : ce qu'une étape recueille appartient à l'application.
CREATE TABLE IF NOT EXISTS confUserRegistrationStep (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    idUser VARCHAR(255) NOT NULL,
    stepView VARCHAR(500) NOT NULL,
    completedAt BIGINT NOT NULL,
    CONSTRAINT uk_registration_step UNIQUE (realmId, idUser, stepView)
);
CREATE INDEX IF NOT EXISTS idx_registration_step_account ON confUserRegistrationStep(realmId, idUser);

-- userPendingOrder — demandes passées connecté, exécutées à la connexion suivante au même realm (clés
-- de secours, export, suppression). Supprimées une fois exécutées.
CREATE TABLE IF NOT EXISTS userPendingOrder (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    orderType VARCHAR(50) NOT NULL,
    createdAt BIGINT NOT NULL,
    CONSTRAINT uk_pending_order UNIQUE (idUser, realmId, orderType)
);
CREATE INDEX IF NOT EXISTS idx_pending_order_account ON userPendingOrder(idUser, realmId);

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
