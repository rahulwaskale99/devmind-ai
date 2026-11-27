CREATE TABLE replay_version_sources (
    version_id UUID PRIMARY KEY REFERENCES replay_versions(id) ON DELETE CASCADE,
    archive_sha256 VARCHAR(64) NOT NULL,
    archive_size_bytes BIGINT NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    content BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE execution_runs (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    plan_id UUID NOT NULL REFERENCES replay_plans(id) ON DELETE CASCADE,
    requested_by UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    profile VARCHAR(40) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'QUEUED',
    execution_status VARCHAR(24) NOT NULL DEFAULT 'NOT_EVALUATED',
    image VARCHAR(200),
    network_mode VARCHAR(20),
    error_code VARCHAR(80),
    error_message VARCHAR(2000),
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_execution_runs_status CHECK
        (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'TIMED_OUT')),
    CONSTRAINT ck_execution_runs_execution_status CHECK
        (execution_status IN ('NOT_EVALUATED', 'EXECUTED', 'PARTIAL'))
);

CREATE INDEX idx_execution_runs_plan ON execution_runs (plan_id, created_at DESC);

CREATE TABLE execution_steps (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES execution_runs(id) ON DELETE CASCADE,
    side VARCHAR(16) NOT NULL,
    version_id UUID NOT NULL REFERENCES replay_versions(id) ON DELETE CASCADE,
    phase VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    exit_code INTEGER,
    duration_ms BIGINT,
    detail VARCHAR(2000),
    log TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_execution_steps_side CHECK (side IN ('BASELINE', 'CANDIDATE')),
    CONSTRAINT ck_execution_steps_phase CHECK
        (phase IN ('PREPARE', 'BUILD', 'TEST', 'SERVE', 'REQUEST', 'CLEANUP')),
    CONSTRAINT ck_execution_steps_status CHECK
        (status IN ('SKIPPED', 'PASSED', 'FAILED', 'TIMED_OUT'))
);

CREATE INDEX idx_execution_steps_run ON execution_steps (run_id, side, created_at);

CREATE TABLE execution_scenario_results (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES execution_runs(id) ON DELETE CASCADE,
    scenario_id UUID NOT NULL REFERENCES behaviour_scenarios(id) ON DELETE CASCADE,
    side VARCHAR(16) NOT NULL,
    outcome VARCHAR(20) NOT NULL,
    comparison VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    http_status INTEGER,
    response_body TEXT,
    duration_ms BIGINT,
    detail VARCHAR(4000),
    error_code VARCHAR(80),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_execution_scenario_results UNIQUE (run_id, scenario_id, side),
    CONSTRAINT ck_execution_scenario_results_side CHECK (side IN ('BASELINE', 'CANDIDATE')),
    CONSTRAINT ck_execution_scenario_results_outcome CHECK
        (outcome IN ('PASSED', 'FAILED', 'ERROR', 'SKIPPED', 'UNKNOWN')),
    CONSTRAINT ck_execution_scenario_results_comparison CHECK
        (comparison IN ('UNKNOWN', 'UNCHANGED', 'CHANGED', 'FIXED', 'NEW_FAILURE'))
);

CREATE INDEX idx_execution_scenario_results_run ON execution_scenario_results (run_id, scenario_id);

CREATE TABLE execution_invariant_results (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES execution_runs(id) ON DELETE CASCADE,
    scenario_id UUID NOT NULL REFERENCES behaviour_scenarios(id) ON DELETE CASCADE,
    invariant_id UUID NOT NULL REFERENCES business_invariants(id) ON DELETE CASCADE,
    side VARCHAR(16) NOT NULL,
    status VARCHAR(20) NOT NULL,
    detail VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_execution_invariant_results_side CHECK (side IN ('BASELINE', 'CANDIDATE')),
    CONSTRAINT ck_execution_invariant_results_status CHECK
        (status IN ('PASSED', 'FAILED', 'UNVERIFIED'))
);

CREATE INDEX idx_execution_invariant_results_run ON execution_invariant_results (run_id, scenario_id);
