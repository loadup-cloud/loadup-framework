-- MySQL 8 (InnoDB) task schema; table names follow ${taskTablePrefix}.
CREATE TABLE ${taskTablePrefix}task (
    id VARCHAR(64) PRIMARY KEY,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    task_type VARCHAR(128) NOT NULL,
    biz_id VARCHAR(128) NOT NULL,
    payload MEDIUMTEXT,
    trace_id VARCHAR(64),
    next_execute_at DATETIME(6) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING','RUNNING','FAILED','CANCELLED')),
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    max_attempts INT NOT NULL CHECK (max_attempts > 0),
    lease_until DATETIME(6),
    claim_token VARCHAR(64),
    last_error VARCHAR(256)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
CREATE INDEX ${taskTablePrefix}task_ready ON ${taskTablePrefix}task(status,task_type,next_execute_at,id);
CREATE INDEX ${taskTablePrefix}task_reclaim ON ${taskTablePrefix}task(task_type,status,lease_until,id);
CREATE INDEX ${taskTablePrefix}task_lease ON ${taskTablePrefix}task(status,lease_until,id);
CREATE UNIQUE INDEX ${taskTablePrefix}task_business ON ${taskTablePrefix}task(task_type,biz_id);
CREATE TABLE ${taskTablePrefix}task_operation (
    id VARCHAR(64) PRIMARY KEY,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    task_id VARCHAR(64) NOT NULL,
    operator_id VARCHAR(64) NOT NULL,
    reason VARCHAR(512) NOT NULL
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
CREATE INDEX ${taskTablePrefix}task_operation ON ${taskTablePrefix}task_operation(task_id);
