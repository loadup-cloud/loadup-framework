CREATE TABLE IF NOT EXISTS kms_secret
(
    id         VARCHAR(64) NOT NULL PRIMARY KEY,
    ciphertext MEDIUMTEXT        NOT NULL CHECK (char_length(ciphertext) BETWEEN 1 AND 42000),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    deleted    BOOLEAN     NOT NULL DEFAULT FALSE
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
