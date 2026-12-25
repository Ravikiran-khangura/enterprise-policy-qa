CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

CREATE TABLE system_state (
    state_key   varchar(64) PRIMARY KEY,
    bigint_val  bigint      NOT NULL DEFAULT 1,
    updated_at  timestamptz NOT NULL DEFAULT now()
);

INSERT INTO system_state (state_key, bigint_val)
VALUES ('corpus_epoch', 1)
ON CONFLICT (state_key) DO NOTHING;

CREATE TABLE policies (
    id                uuid PRIMARY KEY DEFAULT uuid_generate_v4(),
    policy_code       varchar(64)  NOT NULL UNIQUE,
    title             varchar(256) NOT NULL,
    department        varchar(64)  NOT NULL,
    tenant_id         varchar(64)  NOT NULL DEFAULT 'global',
    access_scope      varchar(64)  NOT NULL DEFAULT 'all_employees',
    active_version_id uuid,
    status            varchar(24)  NOT NULL DEFAULT 'ACTIVE'
                      CHECK (status IN ('ACTIVE', 'RETIRED')),
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE policy_versions (
    id                uuid PRIMARY KEY DEFAULT uuid_generate_v4(),
    policy_id         uuid         NOT NULL REFERENCES policies(id),
    version_number    int          NOT NULL,
    lifecycle_status  varchar(24)  NOT NULL DEFAULT 'DRAFT'
                      CHECK (lifecycle_status IN (
                          'DRAFT', 'INGESTING', 'STAGED', 'ACTIVE', 'SUPERSEDED', 'FAILED', 'ARCHIVED'
                      )),
    source_filename   varchar(512) NOT NULL,
    mime_type         varchar(128) NOT NULL,
    storage_uri       text         NOT NULL,
    file_sha256       char(64)     NOT NULL,
    effective_from    date         NOT NULL DEFAULT CURRENT_DATE,
    effective_to      date,
    embedding_model   varchar(64)  NOT NULL,
    embedding_dims    int          NOT NULL,
    chunk_count       int          NOT NULL DEFAULT 0,
    uploaded_by       varchar(128) NOT NULL,
    activated_at      timestamptz,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (policy_id, version_number)
);

ALTER TABLE policies
    ADD CONSTRAINT fk_policies_active_version
    FOREIGN KEY (active_version_id) REFERENCES policy_versions(id);

CREATE INDEX idx_policy_versions_dedup
    ON policy_versions (policy_id, file_sha256)
    WHERE lifecycle_status IN ('STAGED', 'ACTIVE');

CREATE TABLE ingestion_jobs (
    id                uuid PRIMARY KEY DEFAULT uuid_generate_v4(),
    policy_version_id uuid         NOT NULL REFERENCES policy_versions(id),
    status            varchar(24)  NOT NULL DEFAULT 'QUEUED'
                      CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    stage             varchar(24)  NOT NULL DEFAULT 'PARSE'
                      CHECK (stage IN ('PARSE', 'CHUNK', 'EMBED', 'STAGE', 'ACTIVATE')),
    attempt_count     int          NOT NULL DEFAULT 0,
    total_chunks      int          NOT NULL DEFAULT 0,
    embedded_chunks   int          NOT NULL DEFAULT 0,
    error_message     text,
    idempotency_key   varchar(128) NOT NULL UNIQUE,
    started_at        timestamptz,
    finished_at       timestamptz,
    created_at        timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE policy_chunks (
    id                uuid PRIMARY KEY DEFAULT uuid_generate_v4(),
    policy_id         uuid         NOT NULL REFERENCES policies(id),
    policy_version_id uuid         NOT NULL REFERENCES policy_versions(id) ON DELETE CASCADE,
    chunk_index       int          NOT NULL,
    section_path      text         NOT NULL,
    page_start        int,
    page_end          int,
    content           text         NOT NULL,
    token_count       int          NOT NULL,
    chunk_sha256      char(64)     NOT NULL,
    embedding_model   varchar(64)  NOT NULL,
    embedding         vector(1536) NOT NULL,
    search_vector     tsvector GENERATED ALWAYS AS (
                          setweight(to_tsvector('english', coalesce(section_path, '')), 'A') ||
                          setweight(to_tsvector('english', coalesce(content, '')), 'B')
                      ) STORED,
    metadata          jsonb        NOT NULL DEFAULT '{}'::jsonb,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (policy_version_id, chunk_index)
);

CREATE INDEX idx_policy_chunks_version ON policy_chunks (policy_version_id, chunk_index);
CREATE INDEX idx_policy_chunks_policy  ON policy_chunks (policy_id);
CREATE INDEX idx_policy_chunks_hash    ON policy_chunks (policy_id, chunk_sha256, embedding_model);

-- HNSW cosine index (use halfvec(3072) + halfvec_cosine_ops if migrating to 3072 dims)
CREATE INDEX idx_policy_chunks_hnsw
    ON policy_chunks
    USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 128);

-- GIN indexes for hybrid lexical FTS & JSONB metadata filtering
CREATE INDEX idx_policy_chunks_fts  ON policy_chunks USING gin (search_vector);
CREATE INDEX idx_policy_chunks_meta ON policy_chunks USING gin (metadata jsonb_path_ops);
