-- confUserRealm.blobAccount — ce que T10 garde d'un compte en plus de ses colonnes : un document scellé
-- (AccountBlob, même scellement que userPendingOrder.blobOrder). Se souvenir d'autre chose ajoute un
-- champ au document, pas une colonne. Aujourd'hui : la date du mot de passe, que la rotation obligatoire
-- compare à la durée choisie par le realm. Nul pour un compte plus ancien que ce document : son compte à
-- rebours part de sa première connexion par mot de passe une fois la rotation en place.
ALTER TABLE confUserRealm ADD COLUMN IF NOT EXISTS blobAccount VARCHAR(8000);
