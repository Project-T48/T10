-- userSessionRenewal — les lignées de renouvellement des sessions REST (T10 0.0.172) : une ligne par
-- connexion d'origine, ouverte par mot de passe (ou second facteur, passkey, fournisseur), qu'un client
-- sans navigateur prolonge par jeton, jamais par mot de passe.
-- publicId          : la partie publique du jeton t10r_<publicId>_<secret>, pour trouver la ligne ;
-- secretHash        : la référence (coffre) de l'empreinte du secret en cours — NULL entre un
--                     renouvellement et la session qu'il ouvre ;
-- previousSecretHash: celle du secret qu'il remplace : présenté de nouveau, c'est une copie, et la
--                     lignée est révoquée ;
-- client            : ce que le client dit de lui-même, comme dans Mon compte → Connexions ;
-- originAt          : la connexion d'origine — la durée maximale du realm se compte depuis elle ;
-- renewedAt         : le dernier jeton donné ;
-- lastUsedAt        : le dernier usage de la lignée — un jeton donné, ou une session qu'elle tient et
--                     qui sert (noté au plus une fois l'heure) : la durée sans usage se compte depuis lui.
CREATE TABLE IF NOT EXISTS userSessionRenewal (
    id ${idColumnDefinition},
    publicId VARCHAR(100) NOT NULL,
    secretHash VARCHAR(255),
    previousSecretHash VARCHAR(255),
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100) NOT NULL,
    client VARCHAR(200),
    originAt BIGINT NOT NULL,
    renewedAt BIGINT NOT NULL,
    lastUsedAt BIGINT NOT NULL,
    CONSTRAINT uk_session_renewal_publicid UNIQUE (publicId)
);
CREATE INDEX IF NOT EXISTS idx_session_renewal_account ON userSessionRenewal(idUser, idRealm);
