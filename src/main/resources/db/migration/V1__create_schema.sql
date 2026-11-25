-- Core schema. Every tenant-owned table carries tenant_id, and child tables use
-- composite foreign keys (tenant_id, parent_id) so a row can never point at a
-- parent that belongs to a different tenant, even if application code had a bug.

CREATE TABLE tenants (
    id          uuid PRIMARY KEY,
    name        varchar(120) NOT NULL,
    slug        varchar(60)  NOT NULL UNIQUE,
    created_at  timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE users (
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL REFERENCES tenants (id),
    email          varchar(254) NOT NULL,
    display_name   varchar(120) NOT NULL,
    password_hash  varchar(100) NOT NULL,
    role           varchar(30)  NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_tenant_email UNIQUE (tenant_id, email),
    CONSTRAINT uq_users_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_users_role CHECK (role IN ('EMPLOYEE', 'MANAGER', 'FINANCE', 'DIRECTOR', 'ADMIN'))
);

CREATE TABLE workflows (
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    name          varchar(120) NOT NULL,
    request_type  varchar(40)  NOT NULL,
    active        boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_workflows_tenant_name UNIQUE (tenant_id, name),
    CONSTRAINT uq_workflows_tenant_id UNIQUE (tenant_id, id)
);

CREATE TABLE workflow_steps (
    id             uuid PRIMARY KEY,
    tenant_id      uuid          NOT NULL,
    workflow_id    uuid          NOT NULL,
    step_order     int           NOT NULL,
    name           varchar(120)  NOT NULL,
    approver_role  varchar(30)   NOT NULL,
    min_amount     numeric(14, 2) NOT NULL DEFAULT 0,
    CONSTRAINT fk_workflow_steps_workflow FOREIGN KEY (tenant_id, workflow_id)
        REFERENCES workflows (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT uq_workflow_steps_order UNIQUE (workflow_id, step_order),
    CONSTRAINT ck_workflow_steps_min_amount CHECK (min_amount >= 0)
);

CREATE TABLE approval_requests (
    id                  uuid PRIMARY KEY,
    tenant_id           uuid           NOT NULL,
    workflow_id         uuid           NOT NULL,
    request_type        varchar(40)    NOT NULL,
    requester_id        uuid           NOT NULL,
    title               varchar(200)   NOT NULL,
    description         text,
    amount              numeric(14, 2) NOT NULL,
    currency            varchar(3)     NOT NULL,
    status              varchar(20)    NOT NULL,
    current_step_order  int,
    version             bigint         NOT NULL DEFAULT 0,
    created_at          timestamptz    NOT NULL DEFAULT now(),
    updated_at          timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT uq_requests_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_requests_workflow FOREIGN KEY (tenant_id, workflow_id) REFERENCES workflows (tenant_id, id),
    CONSTRAINT fk_requests_requester FOREIGN KEY (tenant_id, requester_id) REFERENCES users (tenant_id, id),
    CONSTRAINT ck_requests_amount CHECK (amount > 0),
    CONSTRAINT ck_requests_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED'))
);

CREATE INDEX ix_requests_tenant_requester ON approval_requests (tenant_id, requester_id, created_at DESC);
CREATE INDEX ix_requests_tenant_status ON approval_requests (tenant_id, status);

-- The route a request must follow, copied from the workflow when the request is
-- created. Editing a workflow later never changes requests already in flight.
CREATE TABLE request_steps (
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL,
    request_id     uuid         NOT NULL,
    step_order     int          NOT NULL,
    name           varchar(120) NOT NULL,
    approver_role  varchar(30)  NOT NULL,
    status         varchar(20)  NOT NULL,
    decided_by     uuid,
    decided_at     timestamptz,
    comment        varchar(1000),
    CONSTRAINT fk_request_steps_request FOREIGN KEY (tenant_id, request_id)
        REFERENCES approval_requests (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_request_steps_decider FOREIGN KEY (tenant_id, decided_by) REFERENCES users (tenant_id, id),
    CONSTRAINT uq_request_steps_order UNIQUE (request_id, step_order),
    CONSTRAINT ck_request_steps_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'SKIPPED'))
);

CREATE INDEX ix_request_steps_pending ON request_steps (tenant_id, approver_role, status);

-- Append-only history of every action taken on a request.
CREATE TABLE audit_events (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id    uuid         NOT NULL,
    request_id   uuid         NOT NULL,
    actor_id     uuid         NOT NULL,
    action       varchar(30)  NOT NULL,
    from_status  varchar(20),
    to_status    varchar(20)  NOT NULL,
    step_order   int,
    comment      varchar(1000),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_audit_request FOREIGN KEY (tenant_id, request_id) REFERENCES approval_requests (tenant_id, id),
    CONSTRAINT fk_audit_actor FOREIGN KEY (tenant_id, actor_id) REFERENCES users (tenant_id, id)
);

CREATE INDEX ix_audit_request ON audit_events (tenant_id, request_id, id);

-- Idempotency keys for POST /api/requests. The primary key makes the database,
-- not the application, decide which of two concurrent retries wins.
CREATE TABLE idempotency_keys (
    tenant_id     uuid         NOT NULL,
    user_id       uuid         NOT NULL,
    idem_key      varchar(100) NOT NULL,
    request_hash  varchar(64)  NOT NULL,
    request_id    uuid,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, user_id, idem_key),
    CONSTRAINT fk_idem_user FOREIGN KEY (tenant_id, user_id) REFERENCES users (tenant_id, id),
    CONSTRAINT fk_idem_request FOREIGN KEY (tenant_id, request_id) REFERENCES approval_requests (tenant_id, id)
);
