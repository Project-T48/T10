-- An account's life around its existence: before it (registration requests), just after it (the
-- realm's own steps), and what it has asked to have done at its next connection.
-- Every table here lives in the T10 account database (see V1).

-- confAccountBlobVerif — registration requests: a sealed document that becomes an account when
-- committed or validated. A waiting request is deleted after its realm's delay; a settled one is
-- kept as a trace. passwordHashRef and secretVaultRef name the vault entries the document uses.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confAccountBlobVerif (
    id ${idColumnDefinition},
    idRequest VARCHAR(100) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    statusRequest VARCHAR(50) NOT NULL,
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

-- confUserRegistrationStep — which of its realm's declared steps an account has finished, named by
-- the step's view class. Only the fact is kept: what a step collected belongs to the application.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS confUserRegistrationStep (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    idUser VARCHAR(255) NOT NULL,
    stepView VARCHAR(500) NOT NULL,
    completedAt BIGINT NOT NULL,
    CONSTRAINT uk_registration_step UNIQUE (realmId, idUser, stepView)
);
CREATE INDEX IF NOT EXISTS idx_registration_step_account ON confUserRegistrationStep(realmId, idUser);

-- userPendingOrder — orders placed while connected and carried out at the next connection to the
-- same realm (rescue keys, export, erasure). Deleted once carried out, never marked done.
-- Database: T10 account database.
CREATE TABLE IF NOT EXISTS userPendingOrder (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    orderType VARCHAR(50) NOT NULL,
    createdAt BIGINT NOT NULL,
    CONSTRAINT uk_pending_order UNIQUE (idUser, realmId, orderType)
);
CREATE INDEX IF NOT EXISTS idx_pending_order_account ON userPendingOrder(idUser, realmId);
