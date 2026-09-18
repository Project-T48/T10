
CREATE TABLE IF NOT EXIST confAccountBlobVerif (
    id ${idColumnDefinition},
    idRequest VARCHAR(100) NOT NULL,
    email VARCHAR(100) NOT NULL,
    StatusRequest VARCHAR(100) NOT NULL ,
    blobAccount VARCHAR(1000)  NULLABLE,
    createdAt BIGINT NOT NULL,
    lastModif BIGINT NULLABLE,
    CONSTRAINT uk_id_email UNIQUE (idRequest,email)
    );