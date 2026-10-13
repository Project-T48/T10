-- confOidcProvider — ce que la découverte du fournisseur dit au-delà de ses adresses (T10 0.0.156) :
--   tokenEndpointAuthMethod — comment il veut le secret client (client_secret_basic, client_secret_post) ;
--   idTokenSigningAlgs      — les algorithmes dont il signe ses ID tokens, séparés par des virgules ;
--   endSessionEndpoint      — où se termine sa propre session, s'il en publie une.
-- Nuls pour un fournisseur enregistré avant : il est redécouvert une fois, à son premier usage.
-- logoutAtProvider : déconnecter aussi chez le fournisseur quand T10 déconnecte — réglé par
-- l'administrateur, une fois l'adresse de retour de T10 déclarée chez le fournisseur.
ALTER TABLE confOidcProvider ADD COLUMN IF NOT EXISTS tokenEndpointAuthMethod VARCHAR(40);
ALTER TABLE confOidcProvider ADD COLUMN IF NOT EXISTS idTokenSigningAlgs VARCHAR(200);
ALTER TABLE confOidcProvider ADD COLUMN IF NOT EXISTS endSessionEndpoint VARCHAR(1000);
ALTER TABLE confOidcProvider ADD COLUMN IF NOT EXISTS logoutAtProvider BOOLEAN DEFAULT FALSE NOT NULL;
