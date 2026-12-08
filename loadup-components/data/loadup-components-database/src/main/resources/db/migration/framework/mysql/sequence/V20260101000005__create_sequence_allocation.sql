-- MySQL 8 sequence allocation schema; table and constraint names follow ${sequenceTablePrefix}.
CREATE TABLE IF NOT EXISTS ${sequenceTablePrefix}sequence_allocation
(
    id            VARCHAR(64)  NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    deleted       BOOLEAN      NOT NULL DEFAULT FALSE,
    scope_key     VARCHAR(160) NOT NULL,
    max_allocated BIGINT       NOT NULL,
    max_value     BIGINT       NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_${sequenceTablePrefix}sequence_scope UNIQUE (scope_key),
    CONSTRAINT chk_${sequenceTablePrefix}sequence_bounds CHECK (max_allocated >= 0 AND max_allocated <= max_value AND max_value > 0),
    CONSTRAINT chk_${sequenceTablePrefix}sequence_deleted CHECK (NOT deleted)
) ENGINE = InnoDB DEFAULT CHARACTER SET ascii COLLATE ascii_bin;
