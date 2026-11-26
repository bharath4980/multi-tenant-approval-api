# Multi-Tenant Approval Workflow API

[![CI](https://github.com/bharath4980/multi-tenant-approval-api/actions/workflows/ci.yml/badge.svg)](https://github.com/bharath4980/multi-tenant-approval-api/actions/workflows/ci.yml)

A REST API where companies (tenants) define multi-step approval flows, such as expense or discount
approvals. Each request is routed to the right approvers by **amount and role**, every action is kept in
an **append-only audit history**, and tenants are isolated from each other **inside PostgreSQL** with
row-level security.

**Stack:** Java 21 · Spring Boot 3.5 · Spring Security (JWT resource server) · Spring Data JPA / Hibernate ·
PostgreSQL 16 · Flyway · Micrometer + Prometheus + Grafana · JUnit 5 · Testcontainers · JaCoCo · Docker · GitHub Actions

---

## Contents

- [What it does](#what-it-does)
- [Architecture](#architecture)
- [Run it locally](#run-it-locally)
- [Deploy (Render + Neon)](#deploy-render--neon)
- [API](#api)
- [Design decisions](#design-decisions)
- [Testing](#testing)
- [Observability](#observability)
- [Configuration](#configuration)
- [Project layout](#project-layout)
- [Known limitations and next steps](#known-limitations-and-next-steps)

## What it does

1. A company signs up (`POST /api/tenants`) and gets its first **ADMIN** user.
2. The admin adds users with roles: `EMPLOYEE`, `MANAGER`, `FINANCE`, `DIRECTOR`, `ADMIN`.
3. The admin defines a **workflow**: ordered steps, each with an approver role and an amount threshold.
   Example "Expense approval": MANAGER from 0, FINANCE from 1,000, DIRECTOR from 10,000.
4. An employee submits a request with an `Idempotency-Key` header. The API plans the route from the amount:

   | Amount | Route |
   |---|---|
   | 250 | MANAGER |
   | 4,200 | MANAGER → FINANCE |
   | 25,000 | MANAGER → FINANCE → DIRECTOR |
   | below every threshold | auto-approved |

5. Each approver sees the request in their inbox (`?view=pending`) and approves or rejects it, sending the
   `version` they last read. The request moves step by step to `APPROVED`, or ends as `REJECTED` / `CANCELLED`.
6. Every action is written to the audit history (`GET /api/requests/{id}/audit`).

## Architecture

```mermaid
flowchart LR
    client([Client]) -->|Bearer JWT| sec

    subgraph app [Spring Boot app]
        sec[Security filter chain<br/>verify JWT signature, exp, iss] --> tf[TenantContextFilter<br/>tid claim → TenantContext]
        tf --> ctl[Controllers<br/>validation, @PreAuthorize]
        ctl --> svc[Services<br/>routing, state machine,<br/>idempotency, audit]
        svc --> repo[JPA repositories]
        repo --> ds[TenantAwareDataSource<br/>set_config app.tenant_id<br/>on every borrowed connection]
        ds --> pool[(Hikari pool)]
    end

    pool -->|role approvals_app<br/>no BYPASSRLS| pg[(PostgreSQL<br/>RLS policies on every tenant table)]
    flyway[Flyway, as schema owner] --> pg
    prom[Prometheus] -->|/actuator/prometheus| app
    graf[Grafana] --> prom
```

The request path for "approve request X":

1. `BearerTokenAuthenticationFilter` verifies the HS256 token and its `exp`/`iss`, plus that `sub`, `tid` and `role` are well formed.
2. `TenantContextFilter` puts the token's `tid` into a thread-local `TenantContext` and clears it after the request.
3. The service starts a transaction; Hikari hands out a connection, and `TenantAwareDataSource` runs
   `select set_config('app.tenant_id', '<tid>', false)` on it.
4. `findById(X)` runs a normal `SELECT`. PostgreSQL adds `tenant_id = app_current_tenant()`, so another tenant's X is simply not found (404).
5. The domain object checks the rules (pending? current approver role? not the requester?), Hibernate updates the row
   with `WHERE version = ?`, and an audit row is inserted in the same transaction.

## Run it locally

Requirements: Docker. (Java 21 is only needed to run the tests outside Docker.)

```bash
docker compose up --build -d
```

| Service | URL |
|---|---|
| API | http://localhost:8080 |
| Prometheus | http://localhost:9090 |
| Grafana | http://localhost:3000 (opens the "Approval API" dashboard read-only; `admin` / `admin` to edit) |

Walk through a full flow (needs `curl` and `jq`): register a tenant, create users and a workflow, submit,
retry with the same idempotency key, approve, hit a stale version, read the audit history, and check that a
second tenant gets 404:

```bash
./scripts/demo.sh
```

Interactive API docs (Swagger UI): http://localhost:8080 redirects to `/swagger-ui.html`.

Run the test suite (needs Docker for Testcontainers):

```bash
./mvnw verify
```

Stop everything (`-v` also deletes the database volume):

```bash
docker compose down -v
```

## Deploy (Render + Neon)

The app runs on Render's free plan from the [Dockerfile](Dockerfile), with PostgreSQL on Neon's free plan.

1. **Neon:** create a project (region *AWS US West 2 / Oregon*, next to Render's Oregon region) and copy the
   **direct** connection string with *Connection pooling turned off*. It looks like
   `postgresql://neondb_owner:...@ep-xxxx.us-west-2.aws.neon.tech/neondb?sslmode=require`.
2. **Render:** open [Deploy to Render](https://render.com/deploy?repo=https://github.com/bharath4980/multi-tenant-approval-api),
   paste the string into `DATABASE_URL`, and apply. [render.yaml](render.yaml) generates `JWT_SECRET` and
   `DB_APP_PASSWORD`.

On first start, Flyway connects as the Neon owner and its
[beforeMigrate](src/main/resources/db/callback/beforeMigrate.sql) script creates the `approvals_app` login role
(no superuser, no `BYPASSRLS`). The app then connects as that role, exactly as it does locally, so row-level
security applies in the deployment too.

**Why not the pooled connection?** The tenant id is stored as a session setting on each borrowed connection. A
transaction-mode pooler like PgBouncer can run the next transaction on a different server session, where the
setting could be missing or belong to another client. The app refuses `-pooler` hosts at startup
([DatabaseUrlEnvironmentPostProcessor](src/main/java/io/github/bharath4980/approvals/config/DatabaseUrlEnvironmentPostProcessor.java))
rather than risk mixing tenants.

Free-plan behaviour: the service sleeps after about 15 minutes without traffic, so the first request afterwards
takes up to a minute while it starts. Visiting the root URL opens the interactive Swagger UI.

## API

All endpoints except sign-up, login and health/metrics need `Authorization: Bearer <token>`.
Errors use RFC 9457 `application/problem+json` with a stable `code` field, for example:

```json
{ "status": 409, "title": "Conflict", "code": "STALE_VERSION",
  "detail": "Request has changed (current version 1). Reload and try again." }
```

| Method | Path | Who | Notes |
|---|---|---|---|
| POST | `/api/tenants` | public | Create tenant + first admin |
| POST | `/api/auth/login` | public | `{tenant, email, password}` → `{accessToken, expiresIn}` |
| GET | `/api/me` | any user | |
| POST / GET | `/api/users` | ADMIN | Create / list users of your tenant |
| POST | `/api/workflows` | ADMIN | Name, request type, 1–10 steps with `approverRole` and `minAmount` |
| GET | `/api/workflows`, `/api/workflows/{id}` | any user | |
| POST | `/api/workflows/{id}/deactivate` | ADMIN | New requests rejected; in-flight requests unaffected |
| POST | `/api/requests` | any user | **Requires `Idempotency-Key` header** (8–100 chars) |
| GET | `/api/requests?view=mine\|pending\|all&page=&size=` | any user (`all`: ADMIN) | `pending` = your approval inbox |
| GET | `/api/requests/{id}` | requester, ADMIN, roles on the route | otherwise 404 |
| POST | `/api/requests/{id}/approve` | current step's role | body `{version, comment?}` |
| POST | `/api/requests/{id}/reject` | current step's role | body `{version, comment}` (comment required) |
| POST | `/api/requests/{id}/cancel` | requester | body `{version, comment?}` |
| GET | `/api/requests/{id}/audit` | same as GET request | |
| GET | `/actuator/health`, `/actuator/prometheus` | public | |
| GET | `/swagger-ui.html`, `/v3/api-docs` | public | Interactive docs; `/` redirects here |

## Design decisions

Each section says what problem the choice solves, where it lives in the code, and what it costs.

### 1. Tenant isolation with PostgreSQL row-level security

**Problem.** In a shared-schema multi-tenant app, one forgotten `WHERE tenant_id = ?` leaks another company's
data. Code review and tests can't guarantee every future query has it.

**Solution.** The database enforces it.
- Every tenant-owned table has `tenant_id` and an RLS policy
  `USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant())`
  ([V2__row_level_security.sql](src/main/resources/db/migration/V2__row_level_security.sql)).
  `USING` hides other tenants' rows from SELECT/UPDATE/DELETE; `WITH CHECK` rejects writing another tenant's id.
- [`TenantAwareDataSource`](src/main/java/io/github/bharath4980/approvals/tenant/TenantAwareDataSource.java) wraps the
  Hikari pool and sets `app.tenant_id` **every time a connection is borrowed**, including to an empty string when
  there is no tenant. So a pooled connection can never carry the previous user's tenant, and "no tenant" sees zero
  rows (fail closed) instead of everything.
- The app connects as `approvals_app`, which does not own the tables and has no `BYPASSRLS`. Flyway runs as the
  owner with a separate connection. `FORCE ROW LEVEL SECURITY` makes the policies apply to the owner too.
- Child tables use **composite foreign keys** `(tenant_id, parent_id) → parent(tenant_id, id)`, so even a superuser
  insert can't attach a step to another tenant's request.
- Repositories have no tenant filters at all (`findById`, `findByEmail`); RLS adds them.

**Proof.** [`RowLevelSecurityTest`](src/test/java/io/github/bharath4980/approvals/db/RowLevelSecurityTest.java) uses
plain JDBC as the app role: no setting → 0 rows; `select *` → only own tenant; inserting or moving a row into
another tenant → `row-level security` error; the composite FK blocks a cross-tenant child.
[`TenantIsolationApiTest`](src/test/java/io/github/bharath4980/approvals/api/TenantIsolationApiTest.java) does the
same through the API with two tenants that have identical roles.

**Trade-off.** One extra `set_config` round trip per connection checkout. The `tenants` table itself has no RLS
on purpose: login must look up a slug before any tenant is known, and it only holds id, name and slug.

### 2. Tenant-scoped JWT login

The same email can exist in two companies, so login takes `{tenant, email, password}`. The user lookup runs with
that tenant bound, so RLS limits it to that tenant's users
([`AuthService`](src/main/java/io/github/bharath4980/approvals/auth/AuthService.java)). Wrong password, unknown user
and unknown tenant all return the same 401, and a BCrypt comparison runs even when the user doesn't exist, so the
response doesn't reveal which tenants or emails exist.

The token carries `sub` (user id), `tid` (tenant id) and `role`, signed with HS256. Because `tid` is signed, a
client can't switch tenants by editing a header or URL. Spring Security's resource server verifies signature,
expiry and issuer; extra validators reject tokens whose `tid`/`sub` aren't UUIDs or whose role is unknown
([`SecurityConfig`](src/main/java/io/github/bharath4980/approvals/auth/SecurityConfig.java)).

**Trade-off.** Stateless tokens can't be revoked early, and a role change takes effect when the token expires (1 hour).

### 3. Routing by amount and role, with a snapshot of the route

[`RoutePlanner`](src/main/java/io/github/bharath4980/approvals/request/RoutePlanner.java) is a pure function:
keep the workflow steps whose `minAmount <= amount`, in step order. Thresholds must not decrease, so a higher
level never applies to amounts that skipped a lower one.

When a request is created its route is **copied** into `request_steps`. Editing or deactivating the workflow
later doesn't change requests already in flight (tested in `inFlightRequestKeepsItsRouteAfterWorkflowIsDeactivated`).

### 4. Authorization rules in the domain model

[`ApprovalRequest`](src/main/java/io/github/bharath4980/approvals/request/ApprovalRequest.java) is a small state
machine (`PENDING → APPROVED | REJECTED | CANCELLED`) that enforces:
- only the **current step's role** may approve/reject (`403 NOT_CURRENT_APPROVER`);
- **no self-approval**, even if the requester has the right role (`403 SELF_APPROVAL_NOT_ALLOWED`);
- ADMIN is not a wildcard approver;
- only the requester can cancel; finished requests can't change (`409 REQUEST_NOT_PENDING`).

Users who aren't the requester, an admin, or on the route get **404, not 403**, so request ids can't be probed.
Admin-only endpoints use `@PreAuthorize("hasRole('ADMIN')")`.

### 5. Idempotency keys on create

**Problem.** A client times out and retries `POST /api/requests`; without protection that creates two requests.

**Solution** ([`IdempotencyStore`](src/main/java/io/github/bharath4980/approvals/idempotency/IdempotencyStore.java),
[`ApprovalRequestService.create`](src/main/java/io/github/bharath4980/approvals/request/ApprovalRequestService.java)):
1. `INSERT INTO idempotency_keys ... ON CONFLICT DO NOTHING` with primary key `(tenant_id, user_id, key)` and a
   SHA-256 of the request body.
2. Inserted → create the request and link it to the key, in the **same transaction**.
3. Not inserted → same body hash: return the original request (`201`, header `Idempotent-Replayed: true`);
   different hash: `422 IDEMPOTENCY_KEY_REUSED`.

If two identical calls arrive at the same moment, PostgreSQL makes the second `INSERT` wait for the first
transaction to commit, then reports the conflict, so the second caller reads the committed row. The database
decides; there are no app-level locks. If creation fails (e.g. unknown workflow), the key claim rolls back and the
client can retry with the same key. Tested with 8 concurrent identical calls → exactly one request.

### 6. Optimistic locking

Two layers, both returning `409`:
- **Stale reads.** Approve/reject/cancel require the `version` the client last saw. If the request has changed
  since (e.g. another approver acted), the service refuses with `STALE_VERSION` instead of applying a decision made
  on old information.
- **Races.** `@Version` on `ApprovalRequest` makes Hibernate run `UPDATE ... WHERE id = ? AND version = ?`. If two
  approvers pass the first check at the same moment, only one update matches; the other gets
  `ObjectOptimisticLockingFailureException`, mapped to `CONCURRENT_UPDATE`, and its transaction (including its audit
  row) rolls back. Tested with 5 managers approving the same step concurrently → one success, one audit entry.

No row locks are held while a user is deciding, which suits a workload where conflicts are rare.

### 7. Append-only audit history

Every state change inserts an `audit_events` row in the same transaction as the change
(`@Transactional(propagation = MANDATORY)` on `AuditService.record`, so it can't run outside one). Tampering is blocked three ways:
the app role has only `SELECT, INSERT` on the table, a trigger rejects `UPDATE`/`DELETE` even for the owner, and
the entity is `@Immutable`. Both database guards are covered by tests.

### 8. Errors

[`GlobalExceptionHandler`](src/main/java/io/github/bharath4980/approvals/common/GlobalExceptionHandler.java) turns
everything into problem+json with a machine-readable `code`, and counts each error in a metric. Unexpected
exceptions return a generic 500 without internals.

## Testing

```bash
./mvnw verify      # unit + integration tests, then the JaCoCo coverage gate
```

| | Count |
|---|---|
| Test cases executed by `mvn verify` | **187** (175 test methods; 2 are parameterized) |
| Integration tests (Spring Boot + PostgreSQL in Testcontainers) | 118 |
| Unit tests (no Spring, no database) | 69 |
| Line coverage (JaCoCo) | 98.1% (the build fails below 80%) |
| Branch coverage | 86.7% |

- One PostgreSQL 16 container and one Spring context are shared by all integration tests. Each test creates its
  own tenant with a random slug, so tests are independent without cleanup.
- The tests connect as the same **non-superuser role** as production. Connecting as the container's superuser
  would bypass RLS and make the isolation tests meaningless.
- Concurrency is tested for real: parallel HTTP calls for idempotency and for optimistic locking.
- GitHub Actions ([ci.yml](.github/workflows/ci.yml)) runs `./mvnw verify` on every push and pull request, uploads the
  JaCoCo report, and builds the Docker image.

The HTML coverage report is at `target/site/jacoco/index.html` after a build.

## Observability

Micrometer exports to `/actuator/prometheus`:
- `http_server_requests_seconds` with histogram buckets, so Grafana computes p50/p95/p99 latency per endpoint;
- `approvals_requests_submitted_total{type, auto_approved}`, `approvals_decisions_total{decision}`,
  `approvals_idempotency_replays_total`, `approvals_api_errors_total{status, code}`;
- JVM and Hikari pool metrics.

Grafana is provisioned with the "Approval API" dashboard
([approval-api.json](docker/grafana/dashboards/approval-api.json)): p95 latency, throughput, 4xx/5xx ratio, errors
by code (e.g. how often `STALE_VERSION` happens), requests and decisions over time, idempotent replays, connection
pool and heap.

![Grafana dashboard after running the demo script locally](docs/grafana-dashboard.jpg)

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `DATABASE_URL` | unset | Optional. A `postgresql://owner:password@host/db` connection string (Neon/Render style). When set, it supplies `DB_URL` and the owner credentials. |
| `DB_URL` | `jdbc:postgresql://localhost:5432/approvals` | |
| `DB_APP_USER` / `DB_APP_PASSWORD` | `approvals_app` | Runtime role (RLS applies) |
| `DB_OWNER_USER` / `DB_OWNER_PASSWORD` | `approvals_owner` | Flyway migrations |
| `JWT_SECRET` | dev value | HS256 key, at least 32 characters. Set a real secret outside local dev. |
| `JWT_TTL` | `PT1H` | Token lifetime |
| `DB_POOL_SIZE` | `10` | Hikari max pool size |
| `PORT` | `8080` | HTTP port (Render sets this) |

To run the app from an IDE against the compose database: `docker compose up -d postgres`, then start
`ApprovalsApplication` (the defaults match the compose file).

## Project layout

```
src/main/java/io/github/bharath4980/approvals
├── tenant/        TenantContext, TenantAwareDataSource (RLS wiring), sign-up
├── auth/          JWT issue/verify, login, security config, TenantContextFilter
├── user/          users and roles
├── workflow/      workflows and their steps
├── request/       ApprovalRequest state machine, RoutePlanner, service, API
├── idempotency/   key store (INSERT ... ON CONFLICT) and request fingerprint
├── audit/         append-only audit events
├── metrics/       business counters
├── config/        DATABASE_URL parsing, OpenAPI/Swagger, "/" redirect
└── common/        error model, paging
src/main/resources/db/migration   V1 schema, V2 RLS + audit trigger, V3 grants
src/main/resources/db/callback    beforeMigrate: creates the app role on a fresh database
render.yaml                       Render Blueprint (free web service)
docker/                           Postgres init (app role), Prometheus, Grafana
scripts/demo.sh                   end-to-end walkthrough with curl
```

## Known limitations and next steps

- Idempotency keys are kept forever; a scheduled job should delete keys older than ~24 hours.
- No refresh tokens or token revocation; role changes apply at token expiry.
- No rate limiting on sign-up and login.
- Workflows can't be edited, only created and deactivated (in-flight requests keep their snapshot either way).
- `/actuator/prometheus` is public; in production it would sit on a separate management port.
- Sign-up is open on the demo deployment, so anyone can create a tenant.
- Amounts are compared without currency conversion; a workflow assumes one currency.
