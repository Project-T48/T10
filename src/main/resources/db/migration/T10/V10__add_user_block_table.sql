-- Admin-issued user block. idRealm is nullable: NULL = blocks the user on every realm; a
-- realm-scoped block only affects that realm. timestampEnd = -1 is the permanent-block sentinel
-- (never expires); any other value is an epoch-millis expiry. Resolution (see
-- UserBlockDataBase#findActive) prioritizes the nullable/global row over a realm-specific one
-- when both exist for the same user.
CREATE TABLE IF NOT EXISTS userBlock (
    id ${idColumnDefinition},
    idUser VARCHAR(100) NOT NULL,
    idRealm VARCHAR(100),
    idUserOrderBlock VARCHAR(100) NOT NULL,
    timestampStart BIGINT NOT NULL,
    timestampEnd BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_userBlock_idUser ON userBlock(idUser);
