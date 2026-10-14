-- userPendingOrder.blobOrder — ce que T10 garde d'un ordre entre deux connexions : un document scellé
-- (PendingOrderBlob, même scellement que confAccountBlobVerif.blobAccount). Se souvenir d'autre chose
-- ajoute un champ au document, pas une colonne. Aujourd'hui : les clés de secours qu'un ordre de clés a
-- montrées, pas encore notées, remontrées telles quelles jusqu'à « J'ai noté mes clés », si bien qu'une
-- copie ou un téléchargement fait avant de partir reste juste. Part avec l'ordre. Nul tant que l'ordre
-- n'a rien à garder.
ALTER TABLE userPendingOrder ADD COLUMN IF NOT EXISTS blobOrder VARCHAR(8000);
