-- PostgreSQL sequence allocation schema; table and constraint names follow ${sequenceTablePrefix}.
CREATE TABLE IF NOT EXISTS ${sequenceTablePrefix}sequence_allocation
(
    id            VARCHAR(64) COLLATE "C"        NOT NULL,
    created_at    TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL,
    updated_at    TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL,
    deleted       BOOLEAN                        NOT NULL DEFAULT FALSE,
    scope_key     VARCHAR(160) COLLATE "C"        NOT NULL,
    max_allocated BIGINT                         NOT NULL,
    max_value     BIGINT                         NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_${sequenceTablePrefix}sequence_scope UNIQUE (scope_key),
    CONSTRAINT chk_${sequenceTablePrefix}sequence_bounds CHECK (max_allocated >= 0 AND max_allocated <= max_value AND max_value > 0),
    CONSTRAINT chk_${sequenceTablePrefix}sequence_deleted CHECK (NOT deleted)
);
