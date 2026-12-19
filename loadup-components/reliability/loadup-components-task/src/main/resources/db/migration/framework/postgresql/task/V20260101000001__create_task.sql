-- PostgreSQL task schema; table names follow ${taskTablePrefix}.
CREATE TABLE ${taskTablePrefix}task (
    id VARCHAR(64) COLLATE "C" PRIMARY KEY,
    created_at TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL,
    task_type VARCHAR(128) COLLATE "C" NOT NULL,
    biz_id VARCHAR(128) COLLATE "C" NOT NULL,
    payload TEXT,
    trace_id VARCHAR(64),
    next_execute_at TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING','RUNNING','FAILED','CANCELLED')),
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    max_attempts INT NOT NULL CHECK (max_attempts > 0),
    lease_until TIMESTAMP(6) WITHOUT TIME ZONE,
    claim_token VARCHAR(64),
    last_error VARCHAR(256)
);
CREATE INDEX ${taskTablePrefix}task_ready ON ${taskTablePrefix}task(task_type,next_execute_at,id) WHERE status = 'PENDING';
CREATE INDEX ${taskTablePrefix}task_reclaim ON ${taskTablePrefix}task(task_type,lease_until,id) WHERE status = 'RUNNING';
CREATE INDEX ${taskTablePrefix}task_lease ON ${taskTablePrefix}task(status,lease_until,id);
CREATE UNIQUE INDEX ${taskTablePrefix}task_business ON ${taskTablePrefix}task(task_type,biz_id);
CREATE TABLE ${taskTablePrefix}task_operation (
    id VARCHAR(64) PRIMARY KEY,
    created_at TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL,
    task_id VARCHAR(64) NOT NULL,
    operator_id VARCHAR(64) NOT NULL,
    reason VARCHAR(512) NOT NULL
);
CREATE INDEX idx_${taskTablePrefix}task_operation_task_id ON ${taskTablePrefix}task_operation(task_id);
