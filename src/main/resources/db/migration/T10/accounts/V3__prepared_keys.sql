-- userPendingOrder.preparedKeys — les clés de secours qu'un ordre de clés a préparées et montrées, pas
-- encore notées (T10 0.0.159) : chiffrées, leur clé dans le coffre. Remontrées telles quelles à chaque
-- connexion jusqu'à « J'ai noté mes clés », si bien qu'une copie ou un téléchargement fait avant de
-- partir reste juste. Effacées avec l'ordre. Nul tant que rien n'a été montré.
ALTER TABLE userPendingOrder ADD COLUMN IF NOT EXISTS preparedKeys VARCHAR(4000);
