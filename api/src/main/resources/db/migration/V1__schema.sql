-- Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
-- Columns called person_id, or ending in _id for a person, hold an id from Entra ID that never changes. They decide what belongs to
-- whom and who did what. The names beside them are only for reading, because a name can change or be given to someone else.

-- Tools, shared lists and all kinds of content.
CREATE TABLE item (
    id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT pk_item PRIMARY KEY,
    kind        VARCHAR(10)      NOT NULL CONSTRAINT ck_item_kind CHECK (kind IN ('TOOL', 'LIST', 'GUIDE', 'ARTICLE', 'QUESTIONS', 'LINK', 'TOUR')),
    name        NVARCHAR(100)    NOT NULL,
    description NVARCHAR(500)    NOT NULL,
    CONSTRAINT uq_item_name UNIQUE (kind, name)
);

-- A cancelled version was given up before it reached production. It is kept, because its test runs refer to it.
CREATE TABLE item_version (
    item_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT fk_version_item REFERENCES item (id),
    version     INT              NOT NULL,
    stage       VARCHAR(10)      NOT NULL CONSTRAINT ck_version_stage CHECK (stage IN ('DRAFT', 'SANDBOX', 'LIVE', 'RETIRED', 'CANCELLED')),
    definition  NVARCHAR(MAX)    NOT NULL CONSTRAINT ck_version_json CHECK (ISJSON(definition) = 1),
    search_text NVARCHAR(MAX)    NULL, -- the words of content without any formatting
    revision    INT              NOT NULL CONSTRAINT df_version_revision DEFAULT 1,
    author      NVARCHAR(255)    NOT NULL,
    created_at  DATETIME2(3)     NOT NULL CONSTRAINT df_version_created DEFAULT SYSUTCDATETIME(),
    changed_at  DATETIME2(3)     NOT NULL CONSTRAINT df_version_changed DEFAULT SYSUTCDATETIME(),
    promoted_by NVARCHAR(255)    NULL,
    promoted_at DATETIME2(3)     NULL,
    CONSTRAINT pk_item_version PRIMARY KEY (item_id, version)
);
-- At most one draft, one version in test and one in production of each item.
CREATE UNIQUE INDEX ux_version_stage ON item_version (item_id, stage) WHERE stage IN ('DRAFT', 'SANDBOX', 'LIVE');

-- Everyone who changed a version of a tool, so that someone else can be asked to release it.
CREATE TABLE version_editor (
    item_id   UNIQUEIDENTIFIER NOT NULL,
    version   INT              NOT NULL,
    person_id NVARCHAR(100)    NOT NULL,
    CONSTRAINT pk_version_editor PRIMARY KEY (item_id, version, person_id),
    CONSTRAINT fk_editor_version FOREIGN KEY (item_id, version) REFERENCES item_version (item_id, version)
);

-- Data sources are configured in the functions, which publish what the application needs to know about them.
CREATE TABLE data_source (
    name         VARCHAR(40)   NOT NULL,
    environment  VARCHAR(10)   NOT NULL CONSTRAINT ck_source_environment CHECK (environment IN ('SANDBOX', 'LIVE')),
    type         VARCHAR(20)   NOT NULL CONSTRAINT ck_source_type CHECK (type IN ('SQLSERVER', 'ANALYSIS_SERVICES', 'STORAGE')),
    description  NVARCHAR(500) NOT NULL,
    published_at DATETIME2(3)  NOT NULL CONSTRAINT df_source_published DEFAULT SYSUTCDATETIME(),
    CONSTRAINT pk_data_source PRIMARY KEY (name, environment)
);

CREATE TABLE run (
    id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT pk_run PRIMARY KEY,
    item_id       UNIQUEIDENTIFIER NOT NULL,
    version       INT              NOT NULL,
    environment   VARCHAR(10)      NOT NULL CONSTRAINT ck_run_environment CHECK (environment IN ('SANDBOX', 'LIVE')),
    definition    NVARCHAR(MAX)    NOT NULL,
    inputs        NVARCHAR(MAX)    NOT NULL,
    scenario      NVARCHAR(100)    NULL,
    status        VARCHAR(10)      NOT NULL CONSTRAINT ck_run_status
        CHECK (status IN ('QUEUED', 'RUNNING', 'CANCELLING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    outcome       VARCHAR(10)      NULL CONSTRAINT ck_run_outcome CHECK (outcome IN ('PASSED', 'WARNING', 'UNKNOWN', 'BREACHED')),
    limit_results NVARCHAR(MAX)    NULL,
    owner_id      NVARCHAR(100)    NOT NULL,
    requested_by  NVARCHAR(255)    NOT NULL,
    private_run   BIT              NOT NULL CONSTRAINT df_run_private DEFAULT 0,
    reuse_since   DATETIME2(3)     NULL, -- a stored result may be used again if its data was read after this
    requested_at  DATETIME2(3)     NOT NULL CONSTRAINT df_run_requested DEFAULT SYSUTCDATETIME(),
    started_at    DATETIME2(3)     NULL,
    finished_at   DATETIME2(3)     NULL,
    seen_at       DATETIME2(3)     NULL, -- when the owner first saw how it ended
    keep_until    DATETIME2(3)     NULL, -- set when it ends. After that its results are deleted, but not this row
    results_locked     BIT          NOT NULL CONSTRAINT df_run_locked DEFAULT 0, -- the storage account stops everyone from changing them
    results_deleted_at DATETIME2(3) NULL,
    CONSTRAINT fk_run_version FOREIGN KEY (item_id, version) REFERENCES item_version (item_id, version)
);
CREATE INDEX ix_run_requested ON run (requested_at DESC);
CREATE INDEX ix_run_version ON run (item_id, version, status);
CREATE INDEX ix_run_owner ON run (owner_id, requested_at DESC);
CREATE INDEX ix_run_keep ON run (keep_until) WHERE results_deleted_at IS NULL;

-- reuse_key stands for everything that a result depends on, and data_at is when its data was read.
CREATE TABLE run_step (
    run_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT fk_step_run REFERENCES run (id),
    step_id     VARCHAR(40)      NOT NULL,
    position    INT              NOT NULL,
    status      VARCHAR(10)      NOT NULL CONSTRAINT ck_step_status
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED')),
    source      VARCHAR(60)      NULL, -- the data source that it reads, or is waiting for
    query       NVARCHAR(MAX)    NULL, -- the query or file path that was used, with its values written in
    row_count   BIGINT           NULL,
    byte_count  BIGINT           NULL,
    result_path VARCHAR(200)     NULL,
    error       NVARCHAR(4000)   NULL, -- what everyone sees
    error_detail NVARCHAR(4000)  NULL, -- the technical reason, only for Tool Admins
    reuse_key   CHAR(64)         NULL,
    data_at     DATETIME2(3)     NULL,
    started_at  DATETIME2(3)     NULL,
    finished_at DATETIME2(3)     NULL,
    CONSTRAINT pk_run_step PRIMARY KEY (run_id, step_id)
);
CREATE INDEX ix_step_result ON run_step (result_path) WHERE result_path IS NOT NULL;
CREATE INDEX ix_step_source ON run_step (source, run_id) WHERE status = 'RUNNING' AND source IS NOT NULL;
CREATE INDEX ix_step_reuse ON run_step (reuse_key, data_at DESC) WHERE reuse_key IS NOT NULL;

-- Notes are never changed. The latest one that is a decision says whether the run is signed off.
CREATE TABLE run_note (
    id         BIGINT IDENTITY  NOT NULL CONSTRAINT pk_run_note PRIMARY KEY,
    run_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT fk_note_run REFERENCES run (id),
    kind       VARCHAR(10)      NOT NULL CONSTRAINT ck_note_kind CHECK (kind IN ('NOTE', 'SIGNED_OFF', 'SENT_BACK')),
    body       NVARCHAR(4000)   NOT NULL,
    author_id  NVARCHAR(100)    NOT NULL,
    author     NVARCHAR(255)    NOT NULL,
    written_at DATETIME2(3)     NOT NULL CONSTRAINT df_note_written DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_note_run ON run_note (run_id, id);

-- Named choices for a tool. next_run_at is set while the scenario runs by itself, as its schedule says. waiting_since is set while
-- one that is due cannot start yet, for example because a list is still loading.
CREATE TABLE scenario (
    id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT pk_scenario PRIMARY KEY,
    item_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT fk_scenario_item REFERENCES item (id),
    name          NVARCHAR(100)    NOT NULL,
    inputs        NVARCHAR(MAX)    NOT NULL CONSTRAINT ck_scenario_json CHECK (ISJSON(inputs) = 1),
    owner_id      NVARCHAR(100)    NOT NULL,
    owner         NVARCHAR(255)    NOT NULL,
    shared        BIT              NOT NULL,
    changed_at    DATETIME2(3)     NOT NULL CONSTRAINT df_scenario_changed DEFAULT SYSUTCDATETIME(),
    schedule      NVARCHAR(400)    NULL CONSTRAINT ck_scenario_schedule CHECK (ISJSON(schedule) = 1),
    next_run_at   DATETIME2(3)     NULL,
    waiting_since DATETIME2(3)     NULL,
    last_problem  NVARCHAR(1000)   NULL,
    CONSTRAINT uq_scenario_name UNIQUE (item_id, owner_id, name)
);
CREATE INDEX ix_scenario_next ON scenario (next_run_at) WHERE next_run_at IS NOT NULL;

-- Pictures in guides and articles. The id is the SHA-256 of the data, so the same picture is kept once.
CREATE TABLE content_image (
    id       CHAR(64)       NOT NULL CONSTRAINT pk_content_image PRIMARY KEY,
    type     VARCHAR(20)    NOT NULL,
    data     VARBINARY(MAX) NOT NULL,
    added_at DATETIME2(3)   NOT NULL CONSTRAINT df_image_added DEFAULT SYSUTCDATETIME()
);

-- What each person has done with an item. So far, how far they are through a guided tour.
CREATE TABLE user_item_state (
    person_id        NVARCHAR(100)    NOT NULL,
    item_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT fk_user_item_state_item REFERENCES item (id),
    tour_stop        INT              NOT NULL,
    tour_finished_at DATETIME2(3)     NULL,
    CONSTRAINT pk_user_item_state PRIMARY KEY (person_id, item_id)
);

CREATE TABLE audit_event (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_audit_event PRIMARY KEY,
    occurred_at DATETIME2(3)     NOT NULL CONSTRAINT df_audit_occurred DEFAULT SYSUTCDATETIME(),
    actor_id    NVARCHAR(100)    NOT NULL,
    actor       NVARCHAR(255)    NOT NULL,
    action      VARCHAR(40)      NOT NULL,
    subject     NVARCHAR(200)    NOT NULL,
    detail      NVARCHAR(1000)   NULL
);
CREATE INDEX ix_audit_occurred ON audit_event (occurred_at DESC);
GO
-- Data that tools and lists may read from this database. The application's own tables stay out of their reach.
IF SCHEMA_ID('reference') IS NULL EXEC('CREATE SCHEMA reference');
