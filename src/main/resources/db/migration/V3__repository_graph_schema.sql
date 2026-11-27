CREATE TABLE repository_projects (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name VARCHAR(255) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    archive_sha256 VARCHAR(64) NOT NULL,
    archive_size_bytes BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    file_count INTEGER NOT NULL DEFAULT 0,
    java_file_count INTEGER NOT NULL DEFAULT 0,
    node_count INTEGER NOT NULL DEFAULT 0,
    edge_count INTEGER NOT NULL DEFAULT 0,
    error_code VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_repository_projects_status CHECK (status IN ('PROCESSING', 'READY', 'FAILED'))
);

CREATE INDEX idx_repository_projects_user_created
    ON repository_projects (user_id, created_at DESC);
CREATE INDEX idx_repository_projects_status
    ON repository_projects (status);

CREATE TABLE repository_files (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    path VARCHAR(1024) NOT NULL,
    language VARCHAR(32) NOT NULL,
    size_bytes BIGINT NOT NULL,
    line_count INTEGER NOT NULL,
    content_sha256 VARCHAR(64) NOT NULL,
    is_test BOOLEAN NOT NULL DEFAULT FALSE,
    content TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_repository_files_path UNIQUE (project_id, path)
);

CREATE INDEX idx_repository_files_project ON repository_files (project_id, path);

CREATE TABLE code_nodes (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    file_id UUID NOT NULL REFERENCES repository_files(id) ON DELETE CASCADE,
    parent_id UUID REFERENCES code_nodes(id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED,
    kind VARCHAR(32) NOT NULL,
    name VARCHAR(512) NOT NULL,
    qualified_name VARCHAR(2000) NOT NULL,
    package_name VARCHAR(512),
    annotations VARCHAR(2000),
    start_line INTEGER NOT NULL,
    end_line INTEGER NOT NULL,
    is_test BOOLEAN NOT NULL DEFAULT FALSE,
    signature VARCHAR(2000),
    return_type VARCHAR(512),
    http_method VARCHAR(16),
    route VARCHAR(512),
    table_name VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_code_nodes_project_kind ON code_nodes (project_id, kind);
CREATE INDEX idx_code_nodes_project_package ON code_nodes (project_id, package_name);
CREATE INDEX idx_code_nodes_parent ON code_nodes (parent_id);
CREATE INDEX idx_code_nodes_file ON code_nodes (file_id);
CREATE INDEX idx_code_nodes_name_lower ON code_nodes (project_id, lower(name));

CREATE TABLE code_edges (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES repository_projects(id) ON DELETE CASCADE,
    source_node_id UUID NOT NULL REFERENCES code_nodes(id) ON DELETE CASCADE,
    target_node_id UUID REFERENCES code_nodes(id) ON DELETE CASCADE,
    target_label VARCHAR(2000),
    kind VARCHAR(32) NOT NULL,
    resolution VARCHAR(20) NOT NULL,
    file_id UUID NOT NULL REFERENCES repository_files(id) ON DELETE CASCADE,
    line_number INTEGER NOT NULL,
    evidence VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_code_edges_project_kind ON code_edges (project_id, kind);
CREATE INDEX idx_code_edges_source ON code_edges (source_node_id);
CREATE INDEX idx_code_edges_target ON code_edges (target_node_id);
CREATE INDEX idx_code_edges_file ON code_edges (file_id);
