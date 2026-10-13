-- userOidcLink — les identités de fournisseurs OIDC qui ouvrent un compte d'un realm (T10 0.0.156) :
-- l'émetteur (issuer) et le sujet (sub) qu'il donne à la personne, ce qui ne change pas quand son
-- adresse change. Posé à la création d'un compte par un fournisseur, à la première connexion d'un
-- compte existant quand le fournisseur dit l'adresse vérifiée, ou par le titulaire depuis Mon compte.
-- Une identité ouvre au plus un compte par realm ; un compte peut en avoir plusieurs.
-- providerId : le fournisseur du realm par lequel elle est venue, pour l'affichage seulement — le lien
-- tient sur l'émetteur, un fournisseur réenregistré sous un autre identifiant le retrouve.
CREATE TABLE IF NOT EXISTS userOidcLink (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    issuer VARCHAR(500) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    idUser VARCHAR(255) NOT NULL,
    providerId VARCHAR(100) NOT NULL,
    linkedAt BIGINT NOT NULL,
    lastUsedAt BIGINT,
    CONSTRAINT uk_oidc_link UNIQUE (realmId, issuer, subject)
);
CREATE INDEX IF NOT EXISTS idx_oidc_link_account ON userOidcLink(realmId, idUser);
