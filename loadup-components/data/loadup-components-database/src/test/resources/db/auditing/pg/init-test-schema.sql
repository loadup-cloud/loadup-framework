CREATE SCHEMA IF NOT EXISTS loadup_auditing_it;

CREATE TABLE loadup_auditing_it.auditing_probe (
    id VARCHAR(64) PRIMARY KEY,
    label VARCHAR(64) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL
);
