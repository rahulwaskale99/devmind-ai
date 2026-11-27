CREATE TABLE behaviour_scenarios (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name VARCHAR(200) NOT NULL,
    description VARCHAR(2000),
    scenario_type VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    entry_node_id UUID REFERENCES code_nodes(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_behaviour_scenarios_type CHECK (scenario_type IN ('API_REQUEST', 'EVENT', 'TEST_FLOW')),
    CONSTRAINT ck_behaviour_scenarios_status CHECK (status IN ('DRAFT', 'CAPTURED'))
);

CREATE INDEX idx_behaviour_scenarios_project ON behaviour_scenarios (project_id, created_at DESC);
CREATE INDEX idx_behaviour_scenarios_user ON behaviour_scenarios (user_id);

CREATE TABLE scenario_captures (
    id UUID PRIMARY KEY,
    scenario_id UUID NOT NULL REFERENCES behaviour_scenarios(id) ON DELETE CASCADE,
    capture_kind VARCHAR(24) NOT NULL,
    source VARCHAR(24) NOT NULL,
    http_method VARCHAR(16),
    request_path VARCHAR(512),
    request_headers TEXT,
    request_body TEXT,
    response_status INTEGER,
    response_body TEXT,
    duration_ms INTEGER,
    outcome VARCHAR(20) NOT NULL,
    notes VARCHAR(2000),
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_scenario_captures_kind CHECK (capture_kind IN ('API_EXCHANGE', 'EVENT', 'TEST_OBSERVATION')),
    CONSTRAINT ck_scenario_captures_source CHECK (source IN ('MANUAL_RECORDING', 'IMPORTED', 'AUTOMATED_TEST')),
    CONSTRAINT ck_scenario_captures_outcome CHECK (outcome IN ('PASSED', 'FAILED', 'ERROR', 'SKIPPED', 'UNKNOWN')),
    CONSTRAINT ck_scenario_captures_status CHECK (response_status IS NULL OR (response_status BETWEEN 100 AND 599))
);

CREATE INDEX idx_scenario_captures_scenario ON scenario_captures (scenario_id, observed_at DESC);

CREATE TABLE test_evidence (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    scenario_id UUID REFERENCES behaviour_scenarios(id) ON DELETE SET NULL,
    test_node_id UUID REFERENCES code_nodes(id) ON DELETE SET NULL,
    test_name VARCHAR(512) NOT NULL,
    suite VARCHAR(512),
    status VARCHAR(20) NOT NULL,
    duration_ms INTEGER,
    source VARCHAR(24) NOT NULL,
    evidence_url VARCHAR(1000),
    executed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_test_evidence_status CHECK (status IN ('PASSED', 'FAILED', 'ERROR', 'SKIPPED', 'UNKNOWN')),
    CONSTRAINT ck_test_evidence_source CHECK (source IN ('MANUAL_RECORDING', 'IMPORTED', 'AUTOMATED_TEST'))
);

CREATE INDEX idx_test_evidence_project ON test_evidence (project_id, executed_at DESC);
CREATE INDEX idx_test_evidence_scenario ON test_evidence (scenario_id);

CREATE TABLE business_invariants (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    scenario_id UUID NOT NULL REFERENCES behaviour_scenarios(id) ON DELETE CASCADE,
    name VARCHAR(200) NOT NULL,
    statement VARCHAR(2000) NOT NULL,
    severity VARCHAR(20) NOT NULL,
    verification_status VARCHAR(20) NOT NULL DEFAULT 'UNVERIFIED',
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_business_invariants_severity CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    CONSTRAINT ck_business_invariants_status CHECK (verification_status IN ('UNVERIFIED', 'EVIDENCE_LINKED'))
);

CREATE INDEX idx_business_invariants_scenario ON business_invariants (scenario_id);

CREATE TABLE scenario_node_links (
    id UUID PRIMARY KEY,
    scenario_id UUID NOT NULL REFERENCES behaviour_scenarios(id) ON DELETE CASCADE,
    node_id UUID NOT NULL REFERENCES code_nodes(id) ON DELETE CASCADE,
    relation VARCHAR(24) NOT NULL,
    evidence VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_scenario_node_links_relation CHECK (relation IN ('ENTRY_POINT', 'EXERCISES', 'VERIFIES', 'IMPACTS')),
    CONSTRAINT uq_scenario_node_links UNIQUE (scenario_id, node_id, relation)
);

CREATE INDEX idx_scenario_node_links_scenario ON scenario_node_links (scenario_id);
CREATE INDEX idx_scenario_node_links_node ON scenario_node_links (node_id);

CREATE TABLE replay_versions (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    role VARCHAR(20) NOT NULL,
    name VARCHAR(200) NOT NULL,
    commit_ref VARCHAR(200),
    description VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_replay_versions_role CHECK (role IN ('BASELINE', 'CANDIDATE')),
    CONSTRAINT uq_replay_versions_name UNIQUE (project_id, role, name)
);

CREATE INDEX idx_replay_versions_project ON replay_versions (project_id, created_at DESC);

CREATE TABLE replay_plans (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    baseline_version_id UUID NOT NULL REFERENCES replay_versions(id) ON DELETE CASCADE,
    candidate_version_id UUID NOT NULL REFERENCES replay_versions(id) ON DELETE CASCADE,
    status VARCHAR(24) NOT NULL DEFAULT 'PLANNED',
    notes VARCHAR(2000),
    created_by UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_replay_plans_status CHECK (status IN ('PLANNED', 'RECORDED')),
    CONSTRAINT ck_replay_plans_versions CHECK (baseline_version_id <> candidate_version_id)
);

CREATE INDEX idx_replay_plans_project ON replay_plans (project_id, created_at DESC);

CREATE TABLE replay_plan_scenarios (
    id UUID PRIMARY KEY,
    plan_id UUID NOT NULL REFERENCES replay_plans(id) ON DELETE CASCADE,
    scenario_id UUID NOT NULL REFERENCES behaviour_scenarios(id) ON DELETE CASCADE,
    baseline_outcome VARCHAR(20),
    candidate_outcome VARCHAR(20),
    comparison VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    evidence_source VARCHAR(24) NOT NULL,
    baseline_captured_at TIMESTAMPTZ,
    candidate_recorded_at TIMESTAMPTZ,
    notes VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_replay_plan_scenarios UNIQUE (plan_id, scenario_id),
    CONSTRAINT ck_replay_plan_scenarios_comparison CHECK (comparison IN ('UNKNOWN', 'UNCHANGED', 'CHANGED', 'FIXED', 'NEW_FAILURE')),
    CONSTRAINT ck_replay_plan_scenarios_source CHECK (evidence_source IN ('BASELINE_CAPTURE', 'RECORDED'))
);

CREATE INDEX idx_replay_plan_scenarios_plan ON replay_plan_scenarios (plan_id);
