-- 0.0.177 — permissions et rôles (docs/PLAN-PERMISSIONS.md) : listRole garde les identifiants des
-- rôles du compte (t10.admin, hif.moderation…), plus longs que les anciens noms USER, ADMIN, DEV,
-- relus comme les rôles livrés et réécrits à la première modification.
ALTER TABLE confUserRole ALTER COLUMN listRole SET DATA TYPE VARCHAR(2000);
-- Un jeton d'API porte désormais des permissions (colonne roles gardée, relue comme permissions ;
-- un ancien nom de rôle y est lu comme les permissions de ce rôle).
ALTER TABLE userApiToken ALTER COLUMN roles SET DATA TYPE VARCHAR(2000);
