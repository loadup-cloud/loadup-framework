CREATE TABLE IF NOT EXISTS kms_key_file
(
    id         VARCHAR(64) PRIMARY KEY,
    content    MEDIUMBLOB        NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 4194304),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    deleted    BOOLEAN      NOT NULL DEFAULT FALSE
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
