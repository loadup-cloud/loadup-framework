CREATE TABLE IF NOT EXISTS dfs_file
(
    id            VARCHAR(64) PRIMARY KEY,
    filename      VARCHAR(255) NOT NULL,
    file_size     BIGINT       NOT NULL DEFAULT 0,
    content_type  VARCHAR(255),
    content       MEDIUMBLOB        NOT NULL,
    metadata_json TEXT,
    created_at    DATETIME(6) NOT NULL,
    updated_at    DATETIME(6) NOT NULL,
    deleted       BOOLEAN      NOT NULL DEFAULT FALSE
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
