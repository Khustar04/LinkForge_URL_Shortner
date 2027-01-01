# LinkForge

**A Java backend for sharing short links, controlling their lifetime and measuring redirects without identifying individual visitors.**

The [frontend foundation](frontend/README.md) includes the React design system through Phase 3F, development previews and browser verification. The production UI still uses route placeholders. Backend setup remains independent.

![Java](https://img.shields.io/badge/Java-21%20%7C%2025-355C7D)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.3-437C31)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-18-336791)
![Redis](https://img.shields.io/badge/Redis-8-B52820)
![OpenAPI](https://img.shields.io/badge/OpenAPI-3.1-405B73)

**V2 · Phase 10** | Docker Compose implementation and local regression complete on `develop/v2`. The security review covers isolated local use only. See [hosted CI for develop/v2](https://github.com/Khustar04/LinkForge_URL_Shortner/actions/workflows/ci.yml?query=branch%3Adevelop%2Fv2).

A short link may outlive the campaign that created it. LinkForge keeps its code reserved after expiration or deletion so an old message can never be redirected to a new owner's destination through alias reuse. PostgreSQL enforces that rule across generated codes and custom aliases. Redis can serve repeat redirects, while the owner retains control over private data and deletion.

## Engineering Highlights

- **15 REST operations** documented in OpenAPI 3.1 and available through opt-in Swagger UI.
- **320 distinct Java tests** and **21 PowerShell configuration checks** passed [locally](#testing-and-quality).
- **Security** combines BCrypt password hashing, stateless JWT authentication and owner-scoped database queries.
- **Redis** caches active redirects until the earlier of cache expiry and link expiry. An atomic Lua script enforces separate IP and account quotas.
- **Asynchronous analytics** records successful redirects through a bounded queue and powers six owner-only reports.

**Table of contents** · [Docker](#docker-quick-start) · [Overview](#overview) · [Getting started](#getting-started) · [API](#api-reference) · [Stack](#technology-decisions) · [Architecture](#system-architecture) · [Flows](#request-flows) · [Database](#database-architecture) · [Security](#security-architecture) · [Reliability](#performance-and-reliability) · [Testing](#testing-and-quality) · [Scaling](#scalability-roadmap) · [Evolution](#project-evolution) · [Engineering](#engineering-concepts) · [Author](#author)

## Docker quick start

Use Docker Desktop with Linux containers or Docker Engine with BuildKit and a current Compose plugin. From the repository root, follow [first-time credential setup](docs/deployment.md#first-time-credential-setup) to create a private `.env.compose` from [.env.compose.example](.env.compose.example). No host JDK, Maven, PostgreSQL or Redis is needed.

```powershell
$env:COMPOSE_ENV_FILES = (Resolve-Path .env.compose).Path
docker compose up -d --build
docker compose ps
Invoke-RestMethod http://127.0.0.1:8080/api/v1/health
```

Wait for all three services to become healthy. For an occupied port, set `LF_PORT=18080` in `.env.compose` and use that port in the URL. For local [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html), set `LF_API_DOCS_ENABLED=true` and rerun the startup command. Documentation defaults off.

Use `docker compose down` to remove containers and retain the PostgreSQL volume. **Adding `-v` deletes persisted database data.** See [deployment and troubleshooting](docs/deployment.md) or [run without containers](#getting-started).

## Overview

LinkForge explores two different workloads in one service. A reader needs a public redirect with very little work on the request path. A publisher needs authenticated management, consistent ownership rules and enough feedback to decide which content to distribute next.

A marketing team can publish a memorable campaign alias that expires after an event. A creator can share a resource across channels and compare daily redirects and referring domains. An individual can manage a private list of links while anyone with a code can follow it.

### Problems and implemented features

| Problem | How LinkForge handles it |
|---|---|
| Long URLs are difficult to share | Generate seven Base62 characters with SecureRandom or claim a case-sensitive alias. |
| Knowing a code should not grant management rights | Register with BCrypt, sign in with JWT and query paginated links by verified owner ID. |
| Two writers might claim the same name | A single database constraint decides the winner. Only random allocation retries. |
| Old links can outlive their purpose | Check UTC expiration on access. Soft deletion is idempotent and retains the code. |
| Popular destinations can dominate database reads | Optional Redis cache-aside stores active redirects with finite lifetimes and post-commit invalidation. |
| Repeated requests can exhaust application resources | Optional shared Redis quotas use one atomic Lua decision per applicable request. |
| Counting clicks can slow redirects | A bounded worker pool records eligible redirects for six owner-only reports. |
| Dependencies can fail independently | Explicit outage policies preserve reads where safe and reject sensitive writes when quotas cannot be checked. |
| Client expectations drift from implementation | Opt-in Swagger UI, OpenAPI schemas, structured errors and CI contract tests describe the same routes. |

## Getting started

Use JDK **21 or 25**, Git and PostgreSQL 18.7. Maven comes from the wrapper. The Windows launcher supports PowerShell 5.1 or 7. Docker is optional for an existing database and useful for disposable test services. Redis is optional when both caching and rate limiting are off.

```powershell
git clone --branch develop/v2 https://github.com/Khustar04/LinkForge_URL_Shortner.git
Set-Location LinkForge_URL_Shortner
java -version
.\mvnw.cmd -version
```

### Prepare PostgreSQL

For a fresh local PostgreSQL installation, use an authorized administrator in `psql` to create a development role and database once. Skip this step if already provisioned. The password prompt keeps the value out of SQL history.

```text
CREATE ROLE linkforge_app LOGIN;
\password linkforge_app
CREATE DATABASE linkforge_db OWNER linkforge_app;
```

Flyway applies the migrations at startup. Hibernate validates the result. Use a separate least-privilege service account and migration permissions for deployment.

### Configure and run

1. From the folder containing `pom.xml`, run `Copy-Item .env.example .env` **only on a fresh clone**. Keep the private file out of Git.
2. Set `DB_USERNAME=linkforge_app` or your existing role. The default database URL is `jdbc:postgresql://localhost:5432/linkforge_db`.
3. Follow [First run on Windows](docs/environment-configuration.md#first-run-on-windows) to fill `DB_PASSWORD` and generate a fresh `JWT_SECRET_BASE64` locally. Both are required. Keep the signing key stable between runs.
4. Start the application and leave the terminal open.

```powershell
$env:SERVER_ADDRESS = '127.0.0.1'
.\scripts\run-local.ps1
```

The launcher gives explicit process variables priority over the file. Omitted optional settings use application defaults. It excludes test settings from the child. Plain Maven and the JAR do not load this file automatically. With credentials already exported, use `sh ./mvnw spring-boot:run` on Unix or `.\mvnw.cmd spring-boot:run` on Windows. See [IntelliJ and environment setup](docs/environment-configuration.md).

### Smoke check

In another terminal run `Invoke-RestMethod http://127.0.0.1:8080/api/v1/health`. Expect HTTP 200 with `application` equal to `LinkForge`, `status` equal to `UP` and the original `version` value `1.0`. This endpoint does not probe PostgreSQL or Redis.

### Optional Redis and click recording

For isolated local development with Docker, use a free loopback port. The image matches the [CI workflow](.github/workflows/ci.yml).

```powershell
$image = 'redis@sha256:1a83f8503a70bf0197c8a1dbf96a12ade5954714e9170955cc6e9159431b7a71'
docker run -d --name linkforge-redis -p 127.0.0.1:6379:6379 $image
docker exec linkforge-redis redis-cli PING
```

After `PONG`, set `REDIS_HOST=127.0.0.1` and enable `REDIS_CACHE_ENABLED` or `RATE_LIMIT_ENABLED` independently in the file. Set `ANALYTICS_ENABLED=true` to record clicks even without caching. Restart after changes. All three features default off. Keep unauthenticated Redis confined to isolated development.

## API reference

The V2 project retains its `/api/v1` contract. **15 operations** are documented. Bearer means an access token in the Authorization header. Owner operations also require an existing account and scope link access to it.

| Group | Method | Path | Access | Result |
|---|---|---|---|---|
| Health | GET | `/api/v1/health` | Public | Application status |
| Authentication | POST | `/api/v1/auth/register` | Public | 201 · Create account |
| Authentication | POST | `/api/v1/auth/login` | Public | 200 · Issue access token |
| Authentication | GET | `/api/v1/auth/me` | Bearer | Current profile |
| Management | POST | `/api/v1/urls` | Bearer | 201 · Create random or custom link |
| Management | GET | `/api/v1/urls` | Owner | Paginated visible links |
| Management | GET | `/api/v1/urls/{shortCode}` | Owner | Active or expired metadata |
| Management | DELETE | `/api/v1/urls/{shortCode}` | Owner | 204 · Soft delete |
| Redirect | GET | `/{shortCode}` | Public | 302 · Follow an active link |
| Analytics | GET | `/api/v1/urls/{shortCode}/analytics` | Owner | Summary and last click |
| Analytics | GET | `/api/v1/urls/{shortCode}/analytics/daily` | Owner | Daily counts including zeros |
| Analytics | GET | `/api/v1/urls/{shortCode}/analytics/referrers` | Owner | Referring domains |
| Analytics | GET | `/api/v1/urls/{shortCode}/analytics/browsers` | Owner | Browser families |
| Analytics | GET | `/api/v1/urls/{shortCode}/analytics/os` | Owner | Operating systems |
| Analytics | GET | `/api/v1/urls/{shortCode}/analytics/devices` | Owner | Device categories |

### Interactive API documentation

Documentation defaults **off**. For a local session, stop the application and run the following in the project directory.

```powershell
$env:SERVER_ADDRESS = '127.0.0.1'
$env:API_DOCS_ENABLED = 'true'
.\scripts\run-local.ps1
```

Open [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html) or fetch [OpenAPI JSON](http://127.0.0.1:8080/v3/api-docs) or [YAML](http://127.0.0.1:8080/v3/api-docs.yaml). Documentation requests have no business quota. **Try it out** executes real requests, including writes. After stopping, remove the override with `Remove-Item Env:API_DOCS_ENABLED` and restart with documentation disabled.

### Register a user

Send JSON to `POST /api/v1/auth/register`. Replace the password placeholder privately. Registration returns the account ID, name, normalized email and creation timestamp.

```json
{
  "name": "Alex Rivera",
  "email": "alex@example.test",
  "password": "<your locally chosen passphrase>"
}
```

### Sign in and retrieve the current user

Send the same email and password fields to `POST /api/v1/auth/login`. Copy only the returned `accessToken` into Swagger's **Authorize** dialog. Run `GET /api/v1/auth/me` to check the profile. The client adds the Bearer prefix. Authorization persistence is disabled. Do not paste live tokens into third-party viewers.

### Create and follow a link

Send a Bearer-authenticated `POST /api/v1/urls` with `Content-Type: application/json`. Omit `customAlias` for a generated code. Omit `expiresAt` for a permanent link. Explicit null has the same effect for either field.

```json
{
  "originalUrl": "https://example.org/events/spring?source=guide",
  "customAlias": "Spring_26",
  "expiresAt": "2030-05-01T12:00:00Z"
}
```

Example **201 Created** with the default public base URL.

```json
{
  "originalUrl": "https://example.org/events/spring?source=guide",
  "shortCode": "Spring_26",
  "shortUrl": "http://localhost:8080/Spring_26",
  "createdAt": "2026-12-20T10:00:00Z",
  "expiresAt": "2030-05-01T12:00:00Z",
  "status": "ACTIVE"
}
```

`GET /Spring_26` returns an empty 302 with the exact destination in `Location` and `Cache-Control: no-store`. Browsers usually follow it automatically. Use `curl.exe -i http://127.0.0.1:8080/Spring_26` to inspect the first response.

- **Lists** use `?page=0&size=20` by default. Page ranges from 0 to 10,000 and size from 1 to 100. The response includes `content`, `page`, `size`, `totalElements` and `totalPages`.
- **Reports** count UTC calendar days. Summary returns total, today, last 7 days, last 30 days and the last click time. Other reports accept inclusive `from` and `to` dates such as `?from=2026-01-01&to=2026-01-07`. The default is seven days ending today with a configurable 90-day maximum. Future, reversed or malformed ranges return 400. Breakdowns include up to 50 groups plus `otherClicks`.
- **Errors** use RFC 9457 `application/problem+json` with a path-only `instance` and stable `errorCode`. Examples include 400 `INVALID_ALIAS`, 401 `INVALID_TOKEN`, 404 `URL_NOT_FOUND`, 409 `ALIAS_ALREADY_EXISTS`, 410 `URL_EXPIRED` or `URL_DELETED`, 429 `RATE_LIMIT_EXCEEDED` and 503 `DATABASE_UNAVAILABLE`.

## Technology decisions

| Technology | Purpose | Why it fits |
|---|---|---|
| Java 21 target, JDK 21 or 25 runtime | Build and run the backend | Compiling with release 21 keeps one JAR usable on both tested JDKs. |
| Spring Boot 4.1.3 and Spring MVC | Application wiring and HTTP | Controllers expose DTOs while interceptors handle quotas and completed redirects. |
| Spring Security 7.1.3, BCrypt and JWT | Account and request authentication | Established password and resource-server components handle verification without login sessions. |
| Spring Data JPA and Hibernate 7.4.15.Final | Account and link persistence | Repository queries keep ownership in SQL and expose explicit transaction boundaries. |
| PostgreSQL 18.7 and Flyway 12.4.0 | Durable data and migration history | Constraints arbitrate concurrent writes. JDBC report queries aggregate events in the database. |
| Redis 8.12.2, Spring Data Redis 4.1.3 and Lettuce 7.5.2.RELEASE | Shared short-lived state | TTLs bound cache lifetime. Lua combines counter checks and updates atomically. |
| Springdoc 3.2.1, OpenAPI 3.1 and Swagger UI | Machine-readable contract and interactive client | The schema follows controller mappings and can be tested against the operation inventory. |
| Maven 3.9.15 and Wrapper 3.3.4 | Reproducible builds | The project pins the build tool and uses Boot dependency management. |
| JUnit, Mockito and MockMvc | Unit and HTTP contract testing | Isolated tests cover failure paths without starting external services. |
| Testcontainers and Docker | Integration dependencies | Real PostgreSQL semantics and dedicated Redis instances exercise behavior that mocks cannot establish. |
| PowerShell and GitHub Actions | Local configuration and CI | Child-process settings and separate CI services keep development credentials out of the automated suites. |

See the [Maven build](pom.xml), [configuration template](.env.example) and [engineering notes](docs/architecture.md).

## System architecture

LinkForge is a **modular monolith**. A single Spring Boot process owns HTTP handling, security, link management, reporting and the click worker. PostgreSQL holds authoritative data. Redis is an optional dependency with separate responsibilities for caching and quotas.

```mermaid
flowchart LR
    Client[API client or browser] --> Security
    subgraph App[Spring Boot REST API]
        Security[Security filters and JWT validation] --> MVC[MVC handler selection]
        MVC --> Docs[Optional OpenAPI and Swagger UI]
        MVC --> Limit[Endpoint quota interceptor]
        Limit --> Accounts[Account services]
        Limit --> Links[URL management]
        Limit --> Redirect[Public redirect]
        Limit --> Reports[Analytics queries]
        Redirect --> Cache[Redirect cache]
        Redirect -->|Completed GET 302| Worker[Bounded click executor]
    end
    Limit -->|Lua| Redis[(Redis)]
    Cache --> Redis
    Links -->|After deletion commit| Cache
    Accounts --> DB[(PostgreSQL)]
    Links --> DB
    Redirect -->|Miss or bypass| DB
    Worker --> DB
    Reports --> DB
```

## Request flows

The sequences show the relevant service boundaries after routing and any applicable quota check. Optional components are shown enabled.

### 1. Registration

```mermaid
sequenceDiagram
    Client->>AuthService: Register with name, email and password
    AuthService->>DB: Check normalized email
    AuthService->>BCrypt: Encode exact password with cost 12
    BCrypt-->>AuthService: Salted password hash
    AuthService->>DB: Insert and flush in a fresh transaction
    alt Unique email
        AuthService-->>Client: 201 public profile
    else Concurrent duplicate
        AuthService-->>Client: 409 EMAIL_ALREADY_EXISTS
    end
```

The initial check avoids unnecessary hashing for known duplicates. Hashing runs outside the insert transaction. Only the unique constraint can settle concurrent claims.

### 2. Login and authenticated requests

```mermaid
sequenceDiagram
    Client->>LoginService: Email and password
    LoginService->>Provider: Authenticate normalized email
    Provider->>DB: Load account and stored hash
    Provider->>BCrypt: Verify password
    Provider-->>LoginService: Authenticated account ID
    LoginService->>Tokens: Sign access token
    LoginService-->>Client: 200 Bearer token and lifetime
    Client->>Security: Protected GET with token
    Security->>Security: Verify signature and claims
    Security->>Accounts: Resolve verified subject
    Accounts->>DB: Check current account
    Accounts-->>Client: 200 profile
```

Unknown accounts and incorrect passwords share a generic 401. The immutable account ID stays stable if profile data changes.

### 3. Authenticated creation

```mermaid
sequenceDiagram
    Client->>Service: POST URL and optional alias and expiry
    Service->>DB: Confirm account from JWT subject
    Service->>Service: Validate destination and allocation inputs
    loop One custom claim or up to five random attempts
        Service->>DB: Fresh transaction with owner reference
        alt Unique code
            DB-->>Service: Commit new link
            Service-->>Client: 201 link metadata
        else Code constraint conflict
            DB-->>Service: Roll back attempt
            Service->>Service: Retry random code or return 409 for alias
        end
    end
```

Each insert uses `REQUIRES_NEW` so a failed PostgreSQL transaction cannot poison a later attempt. The first success ends allocation. Only SQLSTATE 23505 for `urls_short_code_key` qualifies. Exhausting the random budget returns 503.

### 4. Public redirect on a cache hit

```mermaid
sequenceDiagram
    Reader->>Service: GET exact code
    Service->>Cache: Acquire stripe and read
    Cache->>Redis: Check positive TTL and fetch JSON
    Redis-->>Cache: URL ID, destination, expiry and generation
    Cache-->>Service: Current generation entry
    Service->>Service: Validate destination and remaining lifetime
    Service-->>Reader: 302 Location with no-store
```

The cached URL ID lets analytics record the event without a synchronous destination lookup.

### 5. Public redirect on a cache miss

```mermaid
sequenceDiagram
    Reader->>Service: GET exact code
    Service->>Cache: Read under the code stripe
    Cache-->>Service: Miss or expired entry
    Service->>DB: Find by exact code
    alt Active and valid
        Service->>Cache: Store with finite TTL if safe
        Service-->>Reader: 302 Location
    else Inactive
        Service-->>Reader: 410 deleted or expired
    else Missing
        Service-->>Reader: 404
    end
```

The database resolves expired cache entries again because deletion takes precedence over expiration. Missing, invalid and inactive destinations are never cached.

### 6. Asynchronous recording

```mermaid
sequenceDiagram
    Controller->>Request: Attach URL ID and resolution time
    Controller-->>Reader: 302 response
    Recorder->>Request: Check completed GET and consume marker
    Recorder->>Recorder: Reduce headers to domain and family labels
    Recorder-)Executor: Submit immutable event
    alt Accepted
        Executor->>DB: Insert in worker transaction
        Executor->>Counters: Record persistence or failure
    else Queue saturated
        Recorder->>Counters: Record dropped submission
    end
```

A click represents successful server-side resolution. It cannot establish page loading, a unique person or a human visit. Private reads, rejected requests, HEAD and repeat dispatches do not count.

### 7. Owner deletion

```mermaid
sequenceDiagram
    Owner->>Service: DELETE with verified subject
    Service->>Cache: Acquire same stripe as redirect
    Service->>DB: Set deleted_at for owner and code if null
    alt Deleted or already deleted by this owner
        DB-->>Service: Commit
        Service->>Cache: Invalidate or enter safe bypass
        Service-->>Owner: 204 empty body
    else Foreign or missing
        Service-->>Owner: 404 without invalidation
    end
```

The conditional update preserves the first timestamp. Repeating the request invalidates again without changing ownership or the original deletion time. Previously delivered redirects cannot be recalled.

## Database architecture

```mermaid
erDiagram
    USERS o|--o{ URLS : owns
    URLS ||--o{ CLICK_EVENTS : receives
    USERS {
        bigint id PK
        varchar name
        varchar email UK
        varchar password_hash
        timestamptz created_at
    }
    URLS {
        bigint id PK
        bigint user_id FK
        text original_url
        varchar short_code UK
        timestamptz created_at
        timestamptz expires_at
        timestamptz deleted_at
    }
    CLICK_EVENTS {
        bigint id PK
        bigint url_id FK
        timestamptz clicked_at
        varchar referrer_domain
        varchar browser
        varchar operating_system
        varchar device_type
    }
```

The five [Flyway migrations](src/main/resources/db/migration) evolve the schema in order. All primary keys are database-generated BIGINT identities.

| Migration | Invariant and access pattern |
|---|---|
| V1 · URLs | `short_code VARCHAR(16) COLLATE "C"` is globally unique and case-sensitive. |
| V2 · Users | A check requires lowercase printable ASCII email without spaces. A unique constraint prevents duplicate normalized identities. |
| V3 · Ownership | Nullable `user_id` preserves anonymous legacy redirects. New writes require a verified account. The owner index orders by `user_id, created_at DESC, id DESC`. |
| V4 · Lifecycle | Nullable timestamps derive status at read time. Deletion wins, then expiry at or after the deadline, otherwise active. No scheduler is required. |
| V5 · Events | Each event references a URL. An index on `url_id, clicked_at` supports range aggregation. Soft deletion retains historical rows while hiding reports. |

Neither foreign key cascades deletion. Add new migrations for schema changes and keep applied files immutable.

## Security architecture

- **Credentials.** Registration requires 15 or more Unicode code points within BCrypt's 72-byte UTF-8 input limit. Passwords retain spaces and Unicode. BCrypt uses fresh salts. A duplicate registration returns 409, which can reveal account existence.
- **Tokens.** Spring Security validates HS256, access-token type, issuer, audience, subject and time claims with 30 seconds of clock skew. Access tokens default to 900 seconds. Bearer headers replace login sessions. Revisit CSRF protection if authentication moves to cookies. There is no immediate per-token revocation, refresh flow, MFA or email verification.
- **Resource boundaries.** Private queries combine the verified owner ID with the exact code. Foreign, unknown, deleted and ownerless records produce the same private 404. This limits broken object-level authorization and enumeration. Public redirects still distinguish inactive codes, and a 409 alias response reveals occupancy.
- **Input boundaries.** HTTP(S) destinations require a host, exclude embedded credentials and have a 2,048-character limit. Syntax checks cannot guarantee destination safety. Aliases match `[A-Za-z0-9_-]{3,16}` without trimming. Reserved infrastructure names are checked case-insensitively on allocation. Expiration requires a future timestamp with an explicit offset, at most 3,650 days ahead.
- **Data minimization.** Click rows omit IP addresses, full referrers, raw user agents, cookies and tokens. Domain and device labels are approximate, spoofable and potentially sensitive. Protect Redis too, since redirect destinations may contain query parameters.
- **Exposure.** Security permits the selected public redirect controller and specific public methods. Other mapped handlers default to denial. Keep credentials external, restrict documentation to trusted environments and use HTTPS outside local development.

## Performance and reliability

### Redirect cache

The [redirect cache](src/main/java/com/linkforge/cache/RedirectCache.java) stores JSON under `linkforge:redirect:v2:{shortCode}`. Entries expire after the shorter of the configured TTL (300 seconds by default) and remaining link lifetime. A positive Redis TTL, matching process generation, valid destination and live expiration are required. The HTTP response still instructs clients not to store it.

A warm hit removes the PostgreSQL destination lookup. Recording a click can still write to PostgreSQL asynchronously. On a miss, an unavailable database can produce 503. On Redis failure, the process bypasses the redirect cache and uses PostgreSQL. Restarting creates a new generation that rejects pre-restart entries.

**Consistency boundary:** 256 JVM-local lock stripes coordinate cache fills with deletion through commit and invalidation. This prevents a slow reader from repopulating an entry after a supported deletion in the same process. Codes sharing a stripe may wait for each other. These locks cannot coordinate multiple replicas or direct database edits.

### Traffic protection

When enabled, an MVC interceptor runs after Spring Security and before controller work. The [Lua script](src/main/resources/redis/consume.lua) starts a window on the first request, attaches an expiry atomically and increments only while below quota. Redis serializes each script, so concurrent callers sharing a key cannot independently spend the same remaining slot.

| Policy | Default per 60 seconds | Identity | Limiter unavailable |
|---|---:|---|---|
| Register, login | 5 each | Client IP | 503 |
| Create | 20 | Account | 503 |
| List, details | 60 each | Account | Continue |
| Delete | 20 | Account | Continue |
| All analytics routes together | 30 | Account | Continue |
| All public redirects together | 120 | Client IP | Continue |

These are configurable defaults. Health and current profile have no policy. A verified account keeps its quota across tokens. Changing aliases or query parameters cannot reset the counter. The direct peer address is used for public policies, so review proxy handling and shared NAT before deployment.

Rejected requests return **429** with a positive `Retry-After` rounded up to seconds. Rejections do not extend the window. Bursts across window boundaries remain possible. Redis eviction can discard counters. Fail-closed operations return `RATE_LIMITER_UNAVAILABLE` when no reliable decision is possible. Fail-open operations still enforce authentication, ownership and lifecycle rules. Quota recovery is independent of redirect-cache recovery.

### Database and worker pressure

- Indexed owner queries paginate at the database with a stable ID tie-breaker. Offset pagination becomes more expensive on deep pages and can shift between requests during writes.
- The click executor defaults to two core threads, four maximum and 1,000 queued tasks. Saturation drops submissions instead of moving database work onto the redirect thread. Counters distinguish submitted, persisted, failed and dropped events.
- Reports are eventually consistent. A five-second shutdown wait cannot guarantee delivery after a crash. Disabling recording leaves historical reads available. Raw event growth requires a future retention and aggregation policy.

## Testing and quality

The [test tree](src/test/java/com/linkforge) combines deterministic clock and validation tests, Mockito service tests, MockMvc security checks and signed-token workflows with PostgreSQL. Integration cases cover collision retries, concurrent alias claims, owner isolation, lifecycle boundaries, cache lookup counts, limiter contention, outage behavior, worker failures and OpenAPI contracts.

**Local regression passed on Java 21.0.11 and 25.0.2.** Both runtimes ran the same 320 test identities with zero failures, errors or skips. The standard and OpenAPI suites cover 302 tests. The remaining 18 exercise Redis and analytics with isolated services.

| Verification group | Passing cases |
|---|---:|
| Maven clean verify | 296 |
| RedisRedirectIT and RateLimitIT | 4 + 5 |
| AnalyticsIT, AnalyticsFallbackIT and ClickWorkerIT | 9 |
| OpenApiIT | 6 |
| **Distinct Maven tests** | **320** |

**Configuration verification** passed all 19 default Windows launcher checks, including precedence, redaction and environment isolation, plus two checks for Java 25 selection through `JAVA_HOME` and PATH.

**Executable JAR smoke test.** With documentation enabled, the packaged application started on Java 25 against isolated PostgreSQL and Redis. Health, OpenAPI JSON, OpenAPI YAML and the Swagger UI entry page each returned HTTP 200. Earlier compatibility runs also passed the Maven inventory on JDK 21.0.11 and verified health and OpenAPI JSON with the Java 25 build running on Java 21. Repeated runs do not increase the test count.

**Phase 10 local verification.** After the Tomcat and Redis updates, all 107 Compose checks passed against disposable services, including database recreation, outages, cache recovery and teardown. The 21 earlier PowerShell checks still apply to the unchanged launcher. A warm redirect can succeed during a database outage even when its analytics write fails.

The developer reported 169 manual checks across experiments 1–5. The [deployment security review](docs/deployment.md#image-security-review) covers the Tomcat 11.0.30 patch, Redis 8.12.2 rebuild and remaining PostgreSQL and Redis findings.

**Hosted verification.** [Phase 9 CI run 16](https://github.com/Khustar04/LinkForge_URL_Shortner/actions/runs/52347989744) passed for `be54a7d`. Check [hosted CI for develop/v2](https://github.com/Khustar04/LinkForge_URL_Shortner/actions/workflows/ci.yml?query=branch%3Adevelop%2Fv2) for the result on each commit. The Compose job depends on both Java and Windows matrices. Run `node scripts/verify-compose.mjs` with Node.js 22+ and Docker to exercise the isolated stack locally.

### Maintainer commands

Use a clean shell with Docker running. Leave all `TEST_DB_*` variables unset for Testcontainers or configure a separate `linkforge_test_db` as described in the [isolation guide](docs/environment-configuration.md#isolation-and-troubleshooting). The standard run needs no development secrets.

```powershell
.\mvnw.cmd -B clean verify
.\scripts\test-run-local.ps1 -ExpectedJava 25
```

Use `-ExpectedJava 21` when Java 21 is first on PATH. For the dedicated suites, use a **different** Redis instance on an unused loopback port. In a fresh terminal, use the same pinned image as above.

```powershell
$image = 'redis@sha256:1a83f8503a70bf0197c8a1dbf96a12ade5954714e9170955cc6e9159431b7a71'
docker run -d --name linkforge-env-test-redis -p 127.0.0.1:6380:6379 $image
docker port linkforge-env-test-redis
docker exec linkforge-env-test-redis redis-cli PING
```

Only after confirming the dedicated mapping and PONG, run the [suite commands](docs/environment-configuration.md#isolation-and-troubleshooting). CI defines Linux jobs for the complete Maven inventory and Windows launcher jobs for Java 21 and 25. See [workflow configuration](.github/workflows/ci.yml).

## Scalability roadmap

**From 0 to 1 million users is a planning exercise.** LinkForge has no measured user-capacity or latency claim. Registered accounts, daily active users, simultaneous requests and requests per second measure different things. One widely shared alias can dominate traffic even with very few registered owners.

| Illustrative stage | Decisions to evaluate |
|---|---|
| **0–1,000** | Begin with the current single Spring Boot process, PostgreSQL and optional Redis on a simple deployment. Establish backups, a restore drill and a baseline for cold and warm redirects. |
| **1,000–10,000** | Inspect query plans and indexes, connection-pool waits, cache eligibility, deep offsets, throttling and worker drops. Monitor saturation and scale vertically where measurements justify it. |
| **10,000–100,000** | Before adding a load balancer and stateless replicas, redesign cache invalidation across nodes or bypass caching. Coordinate shared Redis quotas. Use read replicas only for lag-tolerant queries. Centralize logs, metrics and traces. |
| **100,000–500,000** | Separate redirect capacity from analytics. Evaluate durable queues, replay-safe workers, time-partitioned events, rollups, Redis high availability and tested disaster recovery. |
| **500,000–1,000,000** | Consider orchestration, autoscaling, regional failure isolation, replicated databases and multi-region routing. Shard only with a design for global alias uniqueness. Edge acceleration must respect deletion, expiration, quotas and click semantics before changing the current no-store policy. |

### Possible future deployment

```mermaid
flowchart LR
    Clients --> Edge[Regional routing and optional edge controls]
    Edge --> LB[Load balancer]
    LB --> API[Autoscaled application replicas]
    API --> RedisHA[(Shared Redis with coordinated invalidation)]
    API --> Primary[(Authoritative PostgreSQL)]
    Primary --> Replica[(Read replicas)]
    API --> Queue[Durable click stream]
    Queue --> Workers[Independent analytics workers]
    Workers --> Events[(Partitioned events and rollups)]
    API --> Events
    API --> Telemetry[Metrics logs and traces]
    Workers --> Telemetry
    Primary --> Recovery[Backups and regional recovery]
```

A capacity study would model hot aliases, cache hit rate, read/write mix, geographic distribution and event volume on specified hardware. Load tests should measure throughput, errors and median and tail latency at target traffic. Stress tests should locate saturation and observe recovery. Soak tests should track memory, pool contention, queue growth and storage over time. Validate network partitions, failover, stale reads and restores against explicit recovery objectives before making availability claims.

## Project evolution

| Milestone | Scope |
|---|---|
| V1 | PostgreSQL-backed shortening, random codes, transactional collision retries, public redirects and structured errors. |
| V2 phases 1–5 | Registration, JWTs, ownership, aliases, pagination, expiration and idempotent soft deletion. Legacy links remain public. |
| V2 phases 6–8 | Lifecycle-aware caching, atomic quotas and asynchronous analytics with private reports. |
| V2 phase 9 · hosted CI passed | OpenAPI and Swagger UI, contract checks and local runtime tooling. |
| V2 phase 10 · local deployment | Multi-stage image, Compose deployment and isolated container checks. |

The [commit history](https://github.com/Khustar04/LinkForge_URL_Shortner/commits/develop/v2/) records implementation milestones. The Maven artifact version, health payload and API prefix are separate from the project milestone.

### Future work

The existing V3 direction is to evaluate operational monitoring and abuse controls. The following are design proposals without release commitments.

- **Near term** — benchmark realistic traffic, evaluate Prometheus and Grafana, improve local container orchestration and plan key rotation, email verification and account recovery.
- **Medium term** — consider a responsive owner dashboard with analytics charts, QR codes, bulk creation and custom domains. Evaluate API keys, OAuth2 and roles against concrete use cases.
- **Long term** — evaluate distributed tracing, durable event processing and the high-availability options above as operational needs emerge.

## Engineering concepts

| Concept | Where to see it |
|---|---|
| Object design and inversion of control | Spring injects a clock, repositories and encoders. Separate alias, token and lifecycle policies keep rules independently testable. |
| Layered REST design | Controllers expose DTOs and HTTP semantics. Services coordinate work. Repository predicates enforce resource boundaries. |
| Relational modeling | URLs reference an account once. Event rows reference a link instead of duplicating its destination or owner. |
| Transactions and concurrency | Unique constraints arbitrate writes, fresh transactions isolate retries and conditional updates make deletion idempotent. |
| Distributed state and fault tolerance | Redis executes atomic quotas while the local cache coordinator protects a narrower consistency boundary. Each failure path has an explicit fallback. |
| Asynchronous programming | An immutable event crosses a bounded executor into a separate transaction. The user sees a redirect before reports necessarily reflect it. |
| Contract verification | OpenAPI inventory tests and CI exercise the public surface across both supported runtimes. |

## Author

[Khustar Hussain](https://github.com/Khustar04) · [LinkForge repository](https://github.com/Khustar04/LinkForge_URL_Shortner)

A backend engineering portfolio project exploring Java and Spring Boot, PostgreSQL data integrity, API security and the trade-offs of shared state and asynchronous processing.
