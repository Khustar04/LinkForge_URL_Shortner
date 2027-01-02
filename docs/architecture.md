# LinkForge architecture

## System

```mermaid
flowchart LR
    Client["HTTP client or browser"]
    subgraph App["LinkForge Spring Boot application"]
        Health["HealthController"]
        Create["UrlController"]
        Redirect["RedirectController"]
        Advice["GlobalExceptionHandler"]
        Service["UrlService"]
        Generator["ShortCodeGenerator"]
        Repository["UrlRepository / Spring Data JPA"]
        Bootstrap["Flyway migration and Hibernate validation"]
    end
    DB[("PostgreSQL")]
    Destination["Destination website"]
    Client -->|GET health| Health
    Client -->|POST URL| Create
    Client -->|GET short code| Redirect
    Create --> Service
    Redirect --> Service
    Create -. request errors .-> Advice
    Redirect -. request errors .-> Advice
    Advice -->|ProblemDetail| Client
    Service --> Generator
    Service --> Repository
    Repository --> DB
    Bootstrap --> DB
    Client -->|Follows Location after 302| Destination
```

`CreateUrlRequest` models the JSON input. `CreateUrlResponse` carries the original URL, generated code, complete short URL, and creation timestamp. `Url` is the persistence entity. Controllers use constructor injection and leave URL validation and persistence decisions to the service.

## URL creation before Phase 3

```mermaid
sequenceDiagram
    actor Client
    participant Controller as UrlController
    participant Service as UrlService
    participant Generator as ShortCodeGenerator
    participant Repository as UrlRepository
    participant DB as PostgreSQL
    Client->>Controller: POST /api/v1/urls with originalUrl
    Controller->>Service: create(originalUrl)
    Service->>Service: Validate the destination
    Service->>Generator: Generate seven Base62 characters
    Generator-->>Service: Candidate short code
    Service->>Repository: saveAndFlush in a new transaction
    Repository->>DB: Insert destination, code and timestamp
    DB-->>Repository: Insert accepted with generated ID
    Repository-->>Service: Saved entity
    Service->>DB: Commit through transaction manager
    Service-->>Controller: CreateUrlResponse
    Controller-->>Client: 201 Created with JSON
```

The generator uses `SecureRandom.nextInt(62)` once per character. Codes can repeat by chance. PostgreSQL serializes conflicting writes through the unique constraint so only one request can commit a given code. The service joins the configured `APP_BASE_URL` with the committed code.

## URL redirection

```mermaid
sequenceDiagram
    actor Browser
    participant Controller as RedirectController
    participant Service as UrlService
    participant Repository as UrlRepository
    participant DB as PostgreSQL
    participant Advice as GlobalExceptionHandler
    participant Destination as Destination website
    Browser->>Controller: GET /{shortCode}
    Controller->>Service: resolveOriginalUrl(shortCode)
    Service->>Repository: findByShortCode(shortCode)
    Repository->>DB: Select using the exact code
    alt Code exists with a valid stored destination
        DB-->>Service: Stored destination via repository
        Service-->>Controller: Validated destination URI
        Controller-->>Browser: 302 Found, Location, Cache-Control no-store
        Browser->>Destination: Follow Location
    else Code is absent
        DB-->>Service: No row
        Service-->>Advice: UrlNotFoundException
        Advice-->>Browser: 404 URL_NOT_FOUND ProblemDetail
    end
```

Spring routing accepts 3–16 ASCII letters, digits, hyphens, or underscores in the short-code segment. An unmatched route is a resource 404. The service revalidates a stored destination before returning it. If stored data is invalid, the handler returns a generic 500. A temporary redirect and `no-store` avoid instructing clients to remember a permanent destination. The redirect itself does not change the row.

## Collision retry and transactions

```mermaid
flowchart TD
    Begin["Validate URL, then generate a candidate"] --> Tx["Start REQUIRES_NEW transaction"]
    Tx --> Insert["Insert and flush"]
    Insert --> Outcome{"PostgreSQL result"}
    Outcome -->|Accepted| Commit["Commit and return the short URL"]
    Outcome -->|"23505 on urls_short_code_key"| Rollback["Roll back this attempt"]
    Outcome -->|Other database failure| Propagate["Roll back and propagate"]
    Rollback --> Retry{"Fewer than five attempts used?"}
    Retry -->|Yes| Candidate["Generate another code"]
    Candidate --> Tx
    Retry -->|No| Exhausted["Raise ShortCodeGenerationException"]
```

A PostgreSQL statement error leaves its transaction in a failed state until rollback. A fresh transaction lets the next insert run after the previous attempt has rolled back. The service checks both SQLSTATE and the constraint name before retrying. Other failures go to the centralized exception handler.

## Database entity

```mermaid
erDiagram
    URLS {
        bigint id PK "Generated identity"
        text original_url "Required"
        varchar short_code UK "Required, length 16, C collation"
        timestamptz created_at "Required"
    }
```

`V1__create_urls_table.sql` creates the table and its unique constraint. The `C` collation preserves case-sensitive lookup. The entity sets `createdAt` on first persistence, and the application uses UTC for JDBC time handling. Hibernate validates the mapping against the migrated schema on startup.

## Errors and configuration

`GlobalExceptionHandler` maps application and Spring MVC failures to RFC 9457 ProblemDetail and preserves framework headers such as `Allow`. It maps connection failures to 503, exhausted collisions to 503, and unexpected faults to a generic 500. Responses omit submitted values, query parameters, and internal diagnostics.

`DB_URL`, `DB_USERNAME`, and `DB_PASSWORD` configure the application datasource. The startup guard rejects missing or blank credentials before datasource beans start. `APP_BASE_URL` controls the short URL prefix. Keep passwords in local environment configuration.

Full-context tests override both datasource and Flyway connections. If all `TEST_DB_*` variables are absent and Docker is available, the JDBC Testcontainers driver provisions PostgreSQL for the test JVM. Explicit configuration requires all three values and a dedicated database named `linkforge_test_db`. The helper rejects the development database name and role if configured for both connections. Use a test role with access only to its separate database. Repository tests roll back their inserts, while committed-write tests delete rows using their own unique destinations. Unit and MVC tests run without a database.

## V2 Phase 1 registration

```mermaid
sequenceDiagram
    actor Client
    participant Controller as AuthController
    participant Service as AuthService
    participant Crypto as PasswordEncoder
    participant Repository as UserRepository
    participant DB as PostgreSQL
    Client->>Controller: POST /api/v1/auth/register
    Controller->>Service: RegisterRequest
    Service->>Service: Validate input and normalize name and email
    Service->>Repository: Check normalized email
    Repository->>DB: Look up email
    alt No existing email found
        Service->>Crypto: Encode exact password with BCrypt cost 12
        Crypto-->>Service: Salted hash
        Service->>Repository: saveAndFlush in a new transaction
        Repository->>DB: Insert user with password hash
        alt Insert accepted
            DB-->>Service: Insert succeeds through repository
            Service->>DB: Commit through transaction manager
            Service-->>Controller: RegisterResponse with public fields
            Controller-->>Client: 201 Created
        else Named email unique violation
            DB-->>Service: SQLSTATE 23505 on users_email_key
            Service->>DB: Roll back through transaction manager
            Service-->>Client: 409 ProblemDetail through GlobalExceptionHandler
        end
    else Existing email found
        Service-->>Client: 409 ProblemDetail through GlobalExceptionHandler
    end
```

`RegisterRequest` accepts the name, email, and password. Its string representation omits all fields and the password is write-only for JSON. `RegisterResponse` exposes the generated ID and timestamp with the normalized name and email. The controller returns this DTO. The stored hash is excluded from entity JSON.

Flyway V2 creates `users` with a generated `BIGINT` ID, required `VARCHAR(100)` name, required `VARCHAR(254)` email, required `VARCHAR(255)` password hash, and required `TIMESTAMPTZ` creation time. Email uses the `C` collation. A check constraint rejects uppercase and non-ASCII storage, so a regular unique constraint on the canonical email prevents case variants even when an insert bypasses the API.

The service trims name and email whitespace and lowercases ASCII email addresses with `Locale.ROOT`. It validates names up to 100 Unicode code points and emails up to 254 characters. The password is passed unchanged to the encoder after checking for at least 15 Unicode code points and no more than 72 UTF-8 bytes. The upper limit comes from BCrypt and is checked before encoding.

The existence check avoids expensive hashing for known duplicates. Two requests can both read before either inserts. Hashing runs before the insert transaction, and the named unique constraint resolves concurrent inserts. Only SQLSTATE `23505` on `users_email_key` is translated to a conflict. Other database exceptions retain the existing centralized handling.

Registration errors use the same ProblemDetail contract as the V1 API. Validation returns `INVALID_NAME`, `INVALID_EMAIL`, or `INVALID_PASSWORD` with HTTP 400. Duplicates return `EMAIL_ALREADY_EXISTS` with HTTP 409 and omit existing account details. This distinction reveals whether an account exists and requires an enumeration and abuse strategy before public deployment.

The [README registration example](../README.md#register-a-user) and [smoke check](../README.md#smoke-check) show how to exercise the endpoint manually. Integration tests reuse the dedicated PostgreSQL configuration and scope cleanup to fixture rows.

## V2 Phase 2 authentication

```mermaid
sequenceDiagram
    actor Client
    participant Filter as Spring Security filter chain
    participant API as LoginController
    participant Service as LoginService
    participant Provider as DaoAuthenticationProvider
    participant DB as PostgreSQL
    participant JWT as Nimbus JWT encoder / decoder
    Client->>Filter: POST /api/v1/auth/login with JSON
    Filter->>API: Allow public route
    API->>Service: LoginRequest
    Service->>Provider: Authenticate normalized email and exact password
    Provider->>DB: Load account by email
    Provider->>Provider: Verify BCrypt password
    Provider-->>Service: Authenticated principal with immutable user ID
    Service->>JWT: Sign access claims with HS256
    Service-->>Client: 200, Bearer access token and lifetime
    Client->>Filter: GET /api/v1/auth/me with Authorization Bearer
    Filter->>JWT: Verify signature and validate claims
    Filter->>API: Verified JWT principal
    API->>Service: Read the verified subject as the user ID
    Service->>DB: Load public profile by primary key
    Service-->>Client: 200 public profile with no-store
```

The login endpoint trims and normalizes email with the registration policy and passes the original password to the existing BCrypt encoder through `AuthenticationManager` and `DaoAuthenticationProvider`. The provider performs its built-in unknown-user timing mitigation. Incorrect passwords and unknown emails return the same `INVALID_CREDENTIALS` response. The account lookup completes before password verification. The provider does not update the stored hash on login.

JWTs have a header, payload, and signature. The header identifies HS256 and the access-token type `at+jwt`. The payload contains only `sub`, `iss`, `aud`, `iat`, and `exp`. A JWT signature protects the integrity of these fields. Anyone holding the token can read the encoded header and payload. The subject is a positive numeric user ID encoded as a string. An internal ID is stable even if an email changes, and it keeps personal information out of the token.

Nimbus verifies the signature using the locally configured key and a pinned HS256 algorithm. The validator requires the access-token type, configured issuer and audience, canonical subject, issuance time, and expiration. It checks an optional not-before time and rejects nonpositive or excessively long validity intervals. The allowance for clock skew is 30 seconds. Tokens past that allowance fail even when their signatures are valid. The issuance lifetime defaults to 900 seconds and can be configured between 60 and 3,600 seconds. The decoder also treats the configured lifetime as the maximum accepted interval.

Spring Security authenticates Bearer headers before controllers run. The chain is stateless, disables form login, HTTP Basic, and request caching, and grants no administrative authorities. It never sets an authentication cookie. CSRF protection is disabled because browsers do not automatically add the application's explicitly supplied Bearer header. Revisit this decision before accepting authentication in cookies. Cross-origin requests receive no application-wide CORS permission.

The [endpoint access list](../README.md#api-reference) names the public methods and protected profile route. For other requests, the chain checks which MVC handler would run. It allows the existing redirect controller for GET and lets MVC produce its standard routing errors. A mapped route outside the allowlist is denied, even if its path resembles a short code. Internal error dispatches can still render a response.

`AuthenticationEntryPoint` writes 401 ProblemDetail responses and Bearer challenges when authentication is missing or invalid. `AccessDeniedHandler` writes 403 when a verified identity cannot access a mapped endpoint. `GlobalExceptionHandler` handles errors after MVC receives the request, including login validation, incorrect credentials, database failures, and tokens that reference a missing account. Both layers use the same ProblemDetail fields.

The application keeps no token or session table. A token can be presented again until it expires unless the account is gone or the signing key changes. There is no refresh or per-token revocation mechanism. Keep the symmetric key private and use HTTPS outside local development; anyone with the key can sign tokens and anyone with a valid token can act as its subject during the validity window.

## V2 Phase 3 ownership

```mermaid
erDiagram
    USERS |o..o{ URLS : owns
    USERS {
        bigint id PK "Generated identity"
        varchar name
        varchar email UK
        varchar password_hash
        timestamptz created_at
    }
    URLS {
        bigint id PK "Generated identity"
        bigint user_id FK "Null for anonymous legacy rows"
        text original_url
        varchar short_code UK "Case-sensitive"
        timestamptz created_at
    }
```

Flyway V3 adds `urls.user_id`, the `urls_user_id_fkey` foreign key, and the `urls_owner_created_id_idx` index on `(user_id, created_at DESC, id DESC)`. The nullable column preserves anonymous rows that predate V3. Application writes require an existing user even though the database can store a null owner for legacy data. The foreign key prevents a non-null owner from referencing a missing account. The index starts with the owner ID and then matches the fixed list order. Existing migrations and short-code uniqueness are unchanged. JPA maps a lazy relationship from each URL to its owner, with no cascade or reverse collection.

### Authenticated creation

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security
    participant Controller as UrlController
    participant Service as UrlService
    participant Account as CurrentAccountService
    participant DB as PostgreSQL
    Client->>Security: POST /api/v1/urls with Bearer token
    Security->>Controller: Verify token and supply its subject
    Controller->>Service: Create with subject ID and originalUrl
    Service->>Account: Require existing account
    Account->>DB: Check account by ID
    loop Up to five attempts
        Service->>Service: Generate Base62 code and start REQUIRES_NEW
        Service->>Account: Obtain a JPA owner reference in this transaction
        Service->>DB: Insert URL and owner ID
        alt Candidate succeeds
            DB-->>Service: Commit
            Service-->>Client: 201 with URL metadata
        else Short-code unique constraint rejects insert
            DB-->>Service: Roll back and retry with same owner ID
        end
    end
```

Creation requires a Bearer token as of Phase 3. Only the verified JWT subject supplies the owner ID. Any client-supplied ownership field has no effect. Each attempt gets a fresh managed JPA reference in the new transaction. Only SQLSTATE `23505` on `urls_short_code_key` triggers a retry. Foreign-key and other database failures follow the existing error mapping.

### Owner-scoped retrieval

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security
    participant URL as UrlController and UrlService
    participant Repository as UrlRepository
    participant DB as PostgreSQL
    Client->>Security: GET /api/v1/urls or /api/v1/urls/{shortCode}
    Security->>URL: Verify token and supply its subject
    URL->>DB: Confirm the account still exists
    alt Personal listing
        URL->>Repository: List by owner with page and size
        Repository->>DB: Owner filter, fixed order, offset and limit
        DB-->>URL: Owner-scoped page and totals
        URL-->>Client: 200 page DTO with no-store
    else Private metadata
        URL->>Repository: Find by short code and owner ID
        Repository->>DB: Query with both predicates
        DB-->>URL: Owned row or no match
        URL-->>Client: 200 metadata or 404 URL_NOT_FOUND
    end
```

The service checks account existence for both reads and uses read-only transactions. A verified token for a missing account receives 401 `INVALID_TOKEN`. Ownership is part of the database predicate, so changing the code cannot return another account's metadata. This prevents insecure direct object references and broken object-level authorization. A foreign, unknown, or legacy code produces the same not-found status and error code. DTO mapping leaves the lazy account reference untouched.

Pages start at 0 and default to a size of 20. Page numbers through 10,000 and sizes from 1 to 100 are supported. Invalid values return 400 `INVALID_PAGINATION`. The query sorts by creation time descending and database ID descending. A page past the last result is empty and still reports the owner's totals. Large offsets take more work to skip, and concurrent writes can move records between pages.

### Public redirect flow

```mermaid
flowchart LR
    Browser["GET /{shortCode} without authentication"] --> Security["Security confirms the redirect controller is selected"]
    Security --> Lookup["Look up exact case-sensitive code"]
    Lookup --> DB[("PostgreSQL: owned and legacy rows")]
    DB --> Outcome{"Valid stored destination?"}
    Outcome -->|Yes| Redirect["302 with exact Location and no-store"]
    Outcome -->|Missing| NotFound["404 URL_NOT_FOUND"]
    Outcome -->|Invalid stored URL| Error["Existing server error response"]
```

The public redirect does a code-only lookup and returns an empty body. The private API uses a separate query and never loads a foreign or anonymous link into its response.

## V2 Phase 4 custom aliases

```mermaid
flowchart TD
    Request["Authenticated POST /api/v1/urls"] --> Owner["Resolve JWT subject and check account exists"]
    Owner --> URL["Validate originalUrl"]
    URL --> Alias{"customAlias string present?"}
    Alias -->|Omitted or null| Random["Draw a seven-character Base62 code and skip reserved names"]
    Random --> RandomInsert["Insert in REQUIRES_NEW"]
    RandomInsert -->|Code collision| Retry{"An insertion attempt remains?"}
    Retry -->|Yes| Random
    Retry -->|No| Exhausted["503 SHORT_CODE_GENERATION_FAILED"]
    Alias -->|Present| Policy["Check reserved names and alias format"]
    Policy -->|Invalid or reserved| Bad["400 INVALID_ALIAS or RESERVED_ALIAS"]
    Policy -->|Valid| CustomInsert["Insert exact alias once in REQUIRES_NEW"]
    CustomInsert -->|Code collision| Conflict["409 ALIAS_ALREADY_EXISTS"]
    RandomInsert -->|Committed| Created["201 URL metadata"]
    CustomInsert -->|Committed| Created
```

Jackson accepts a JSON string or null for `customAlias`. Other types reach the existing `MALFORMED_JSON` handler. Alias validation is separate from destination validation and preserves case and spelling. `AliasPolicy` keeps the allocation rules in one place. Comparison with reserved names uses `Locale.ROOT`. Lookup uses the format rule and retains case sensitivity. Random allocation allows five draws per insertion slot to skip reserved names and at most five insertion attempts.

```mermaid
sequenceDiagram
    actor A as Account A
    actor B as Account B
    participant Service as UrlService
    participant DB as PostgreSQL unique constraint
    A->>Service: Request My-Link
    B->>Service: Request My-Link
    Service->>DB: Insert exact alias in transaction A
    Service->>DB: Insert exact alias in transaction B
    DB-->>Service: One insert commits
    Service-->>A: Example winner receives 201
    DB-->>Service: Other insert fails on urls_short_code_key and rolls back
    Service-->>B: Example loser receives 409 ALIAS_ALREADY_EXISTS
```

Both paths use `urls.short_code`, the existing `VARCHAR(16)` column with the `C` collation. Every insert resolves the owner reference in its own transaction. PostgreSQL enforces the shared namespace, including collisions between old random codes and custom aliases. Only SQLSTATE `23505` from `urls_short_code_key` becomes an alias conflict. The custom path ends after that failure, while the random path can draw a different candidate. No schema change or alias flag is needed.

```mermaid
flowchart LR
    Public["GET /{shortCode}"] --> MVC["Spring Security checks the selected MVC controller"]
    MVC -->|RedirectController| Exact["Find exact short_code"]
    MVC -->|Other protected controller| Denied["Apply its existing security rules"]
    Exact --> Redirect["302 with exact Location, no-store and empty body"]
    Private["GET /api/v1/urls/{shortCode}"] --> Verify["Verify Bearer token and existing account"]
    Verify --> Scoped["Find by exact short_code and JWT owner ID"]
    Scoped -->|Owned| Metadata["200 URL metadata with no-store"]
    Scoped -->|No owned row| NotFound["404 URL_NOT_FOUND"]
```

Both route shapes use the same alias pattern. MVC checks the decoded segment, and Spring Security retains its firewall and handler-based public redirect decision. A protected controller at a matching root name keeps its existing authorization. The private route shares the controller's route constant with the security matcher and preserves filtering by owner. The application keeps public redirects for preexisting reserved codes when the redirect controller owns the route. Conventional infrastructure names, including Springdoc's `swagger-ui` and `v3` prefixes, are reserved for new allocation.

## V2 Phase 5 link lifecycle

```mermaid
stateDiagram-v2
    [*] --> ACTIVE
    ACTIVE --> EXPIRED: expiresAt is reached
    ACTIVE --> DELETED: owner requests deletion
    EXPIRED --> DELETED: owner requests deletion
    DELETED --> DELETED: repeated DELETE
```

The shared UTC clock supplies the current time. The service derives status from the timestamps whenever needed. Deletion takes precedence over expiration. Expiration begins at exact equality and requires no scheduled task. The application normalizes dates with explicit offsets to UTC and truncates them to microseconds before checking the future boundary. Expiration is bounded to 3,650 days ahead. Each insertion attempt keeps the same normalized expiration and owner. For an expiring link, the service checks time again after the insert flush so a wait on the database can still cause a rollback before commit.

```mermaid
flowchart TD
    Request["Public GET /{shortCode}"] --> Lookup["Exact case-sensitive code lookup"]
    Lookup --> Found{"Row exists?"}
    Found -->|No| Missing["404 URL_NOT_FOUND"]
    Found -->|Yes| Deleted{"deleted_at is set?"}
    Deleted -->|Yes| GoneDeleted["410 URL_DELETED, no-store"]
    Deleted -->|No| Expired{"expires_at is set and now is at or past it?"}
    Expired -->|Yes| GoneExpired["410 URL_EXPIRED, no-store"]
    Expired -->|No| Redirect["Validate destination, then return 302 with exact Location"]
```

Spring Security keeps the existing controller-aware public rule. Lifecycle errors omit the destination, owner, and Location header. A redirect already delivered before a concurrent deletion cannot be taken back.

```mermaid
sequenceDiagram
    actor Owner
    participant Security as Spring Security
    participant Service as UrlService
    participant DB as PostgreSQL
    Owner->>Security: DELETE /api/v1/urls/{code} with Bearer token
    Security->>Service: Verified owner ID and code
    Service->>DB: Check account exists
    Service->>DB: Set deleted_at by exact code and owner where deleted_at is null
    alt One row updated
        DB-->>Service: Deletion recorded
        Service-->>Owner: 204 No Content
    else No row updated
        Service->>DB: Check whether the same owner holds the code
        alt Already deleted by owner
            Service-->>Owner: 204 No Content and timestamp preserved
        else No owned row
            Service-->>Owner: 404 URL_NOT_FOUND
        end
    end
```

The conditional update and fallback ownership check run in one transaction. Concurrent updates contend on the same row. Once the first update commits, PostgreSQL rechecks the waiting update's predicate, so a later request cannot overwrite the first timestamp. Private listings and their counts use the same owner and undeleted-row predicates. One clock snapshot supplies the status of every item in the returned page. Private detail includes an owned expired link and hides deleted rows.

```mermaid
erDiagram
    USERS |o..o{ URLS : owns
    USERS {
        bigint id PK
    }
    URLS {
        bigint id PK
        bigint user_id FK "Null for legacy rows"
        varchar short_code UK "Shared case-sensitive namespace"
        text original_url
        timestamptz created_at
        timestamptz expires_at "Nullable"
        timestamptz deleted_at "Nullable"
    }
```

Flyway V4 adds both timestamp columns as nullable, preserving the ownership relationship, index, and existing uniqueness rule. A retained row reserves its short code even after expiration or deletion. Reassigning that code could send someone following an old link to a different destination. Future retention planning needs to balance stored destination data and continued code reservation. Phase 8 counts eligible 302 responses and excludes 410 responses.


## V2 Phase 6 redirect cache

```mermaid
flowchart LR
    Client --> Security["Spring Security"]
    Security --> Public["Public redirect"]
    Security --> Private["Authenticated management"]
    Public --> Service["UrlService and striped coordination"]
    Service --> Redis["Optional internal Redis"]
    Service --> PG["Authoritative PostgreSQL"]
    Private --> PG
```

### Cache hit

```mermaid
sequenceDiagram
    participant C as Client
    participant S as URL service
    participant R as Redis
    C->>S: GET /shortCode
    S->>S: Acquire code stripe
    S->>R: Read value and positive PTTL
    R-->>S: JSON for current generation
    S->>S: Validate destination and expiration against UTC clock
    S-->>C: 302 and no-store
```

### Cache miss

```mermaid
sequenceDiagram
    participant S as URL service
    participant R as Redis
    participant P as PostgreSQL
    S->>R: Read code
    R-->>S: Miss or unusable entry
    S->>P: Resolve exact code
    P-->>S: Authoritative URL and lifecycle fields
    opt Active valid destination
        S->>R: Atomic SET with finite PXAT
    end
    S->>S: Return existing redirect or lifecycle outcome
```

The exact code is appended to `linkforge:redirect:v2:`. The JSON holds `urlId`, `originalUrl`, nullable `expiresAt`, and random process `generation`. All responses still use the same URL validation. Redis TTL keeps temporary copies finite. The service floors the earlier of the link expiration and the configured cache deadline to milliseconds and uses an absolute Redis expiration to avoid extending lifetime during a network delay. Missing or nonpositive Redis TTL is a miss. Link expiration is a separate PostgreSQL lifecycle field, checked again on cached reads. Reached expiration forces a database lookup so deletion keeps precedence.

### Deletion

```mermaid
sequenceDiagram
    participant O as Owner
    participant S as URL service
    participant P as PostgreSQL
    participant R as Redis
    O->>S: Authenticated DELETE
    S->>S: Acquire code stripe
    S->>P: Verify owner and perform conditional update
    P-->>S: Commit
    S->>R: Delete cached copy
    S->>S: Release stripe
    S-->>O: 204
```

The lookup and fill hold one of 256 stripes until completion. A delete acquires that same stripe before its database work and holds it through commit and invalidation. A fill that read before deletion finishes before the delete can invalidate it. A later fill reads the deleted database row. Rollbacks and rejected deletes do not evict. A redirect already resolved before deletion can still reach its client.

### Redis outage

```mermaid
flowchart TD
    A["Redis command fails"] --> B["Disable cache for this process"]
    B --> C["Use authoritative PostgreSQL"]
    C --> D["Redis returns while bypass remains"]
    D --> E["Restart LinkForge with fresh generation"]
    E --> F["Old entries become misses"]
```

A read, write, or invalidation failure starts process-wide bypass. A committed delete remains successful. Lettuce automatic reconnection and disconnected command queuing are disabled. A Redis server becoming available or answering PING never clears bypass. Restart uses a fresh generation so any old finite entries are ignored. During normal operation a valid hit can serve even while PostgreSQL is unavailable. A database miss continues to surface the existing PostgreSQL error contract.

This consistency model assumes one LinkForge process writing URL lifecycle state, one standalone Redis authority, and synchronized clocks. Parallel application instances, direct database writes and restores, or Redis failover to previously acknowledged stale data need additional coordination. Use PostgreSQL-only mode in those deployments until that is addressed. No Flyway migration is needed. Rate limiting has its own failure policy.


## Phase 7 request limits

### Request flow

```mermaid
flowchart LR
    Security[Spring Security] --> MVC[Selected MVC handler]
    MVC --> Policy{Initial request with policy?}
    Policy -->|No| Controller
    Policy -->|Yes| Lua[Consume quota]
    Lua -->|Allowed| Controller
    Lua -->|Exhausted| Reject[429 with Retry-After]
    Lua -->|Unavailable| Outage[Apply endpoint outage policy]
```

An MVC preHandle interceptor runs after JWT verification and authorization. It matches the actual controller, method and verb. A request marker and dispatcher check exclude duplicate execution. Rejection ends processing before JSON binding, BCrypt, repository access and redirect caching.

### Atomic quota consumption

```mermaid
flowchart TD
    Start[Read PTTL in Lua] --> State{Counter state}
    State -->|Missing| First[SET 1 PX window]
    State -->|Invalid| Failure[Unavailable decision]
    State -->|Valid| Count{Below maximum?}
    Count -->|Yes| Increment[INCR preserving TTL]
    Count -->|No| Reject[Reject without writes]
    First --> Result[Decision, remaining count, milliseconds]
    Increment --> Result
    Reject --> Result
```

Redis executes the short single-key script atomically. Separate INCR and EXPIRE commands could leave a permanent key if the client fails between them. SET with PX starts the window and subsequent INCR preserves its deadline. A persistent key is quarantined as invalid with a finite window. Corruption follows the outage policy until expiry. Counter keys use `linkforge:ratelimit:v1:<policy>:<ip|user>:<identity>`. IP identity is lowercase hexadecimal address bytes, with IPv4-mapped IPv6 normalized to IPv4. Redis counters survive an ordinary application restart while their TTL lasts.

Fixed windows need one integer per active identity and policy. A burst just before and after a boundary can approach twice the quota. Sliding windows track a moving interval, token buckets replenish an allowance for controlled bursts, and leaky buckets drain work at a steady rate. The fixed window keeps storage and admission logic simple for this phase.

### Login abuse prevention

```mermaid
sequenceDiagram
    Client->>MVC: POST login
    MVC->>Redis: Consume login quota by socket IP
    alt Exhausted
        MVC-->>Client: 429
    else Available and allowed
        MVC->>LoginService: Parse body and verify credentials
        LoginService-->>Client: Success or credential error
    else Unavailable
        MVC-->>Client: 503
    end
```

### User identity

```mermaid
flowchart LR
    Token[Bearer token] --> Check{Verified?}
    Check -->|No| Unauthorized[401]
    Check -->|Yes| Subject[Immutable subject]
    Subject --> Counter[Policy and subject counter]
    Counter -->|Admitted| Owner[Account and ownership checks]
```

### Redis failure policies

```mermaid
flowchart TD
    Failure[No trustworthy decision] --> Sensitive[Registration, login, creation]
    Sensitive --> Closed[503 RATE_LIMITER_UNAVAILABLE]
    Failure --> Other[Private reads, deletion, public redirects]
    Other --> Open[Continue normal checks]
    Failure --> Reset[Reset limiter connection after transport failure]
    Reset --> Later[Later request after cooldown]
```

Closing expensive writes protects resources during outages. Continuing reads and deletion preserves access and lets owners disable links. A lost reply may consume an attempt. There is no automatic replay. A later request may reconnect after one second. Invalid counter state is handled per key. Service diagnostics log the policy and decision without request data.

### System architecture

```mermaid
flowchart TD
    Client --> Security --> MVC
    MVC --> Limiter[Rate limiter]
    Limiter -->|Independent connection| Counters[Redis counters]
    MVC -->|Admitted| Controllers --> Services
    Services --> PostgreSQL
    Services -->|Public redirects| Cache[Redirect cache]
    Cache --> Entries[Redis redirect entries]
```

The limiter copies the existing standalone configuration and shares Lettuce resources and bounded timeouts. Its connection can reset independently of the cache. Rate counters use their own TTL and omit the cache generation. The cache keeps its restart-only recovery, absolute link deadlines, striped locks and post-commit eviction. Both namespaces share Redis capacity. Eviction and data loss can weaken quotas. The existing single-application cache consistency limit still applies. Phase 7 required no schema changes.


## Phase 8 click analytics

### Redirect completion

```mermaid
sequenceDiagram
    participant Client
    participant MVC
    participant UrlService
    participant ClickRecorder
    Client->>MVC: Public GET
    MVC->>UrlService: Resolve eligible code
    UrlService-->>MVC: ID, destination and UTC instant
    MVC-->>Client: 302 with Location and no-store
    MVC->>ClickRecorder: afterCompletion
    ClickRecorder->>ClickRecorder: Consume resolution once on successful initial GET
```

Only the redirect controller attaches the resolution to the servlet request. After MVC processes the response, the recorder checks the dispatch type, method, exception and status. It consumes the marker before submission. A 302 is a server decision. LinkForge cannot verify delivery to the client or a visit to another site. Rate-limited requests never reach the controller.

### One event path for both sources

```mermaid
flowchart TD
    A[GET within quota] --> B{Usable v2 cache hit?}
    B -->|Valid TTL, ID, generation and lifetime| C[Validate destination]
    B -->|Miss or bypass| D[PostgreSQL lookup]
    D -->|Active| E[Validate and optionally cache with ID]
    D -->|Missing or inactive| F[404 or 410 without event]
    C -->|Valid| G[Resolution with URL ID and Clock instant]
    C -->|Invalid cache| D
    E --> G
    G --> H[302 eligible for recording]
```

Old v1 keys expire independently. In v2 the immutable positive URL ID travels with the destination. Hits avoid a second lookup. The timestamp comes from the application clock on the redirect thread. Existing striped locks, generation validation, bounded TTL and post-commit invalidation still govern caching. Analytics runs outside those locks. It never refreshes cache entries or changes limiter recovery.

### Bounded persistence

```mermaid
flowchart LR
    A[Sanitize on request thread] --> B[Immutable ClickEventData]
    B --> C[Spring Async proxy]
    C -->|Capacity| D[clickExecutor]
    C -->|Rejected| E[Dropped counter]
    D --> F[Worker transaction]
    F -->|Commit| G[Persisted counter]
    F -->|Failure| H[Failed counter]
```

The recorder calls a separate Spring bean through its named Async executor. No self-invocation or request object crosses the thread boundary. The worker uses a TransactionTemplate and a parameterized JDBC insert. JDBC also supports PostgreSQL aggregates without creating managed entities for every event. There is no synchronous insert or caller-runs fallback. With the defaults two core workers accept tasks, the queue can hold 1000 more, then the pool can grow to four workers before rejection. A shared datasource still means writes compete with reads for connections.

Enable `logging.level.com.linkforge.analytics=DEBUG` locally for process totals. Submitted counts accepted tasks, persisted counts commits, dropped covers submission and parsing failures, and failed covers worker failures. Snapshots can race. Loss warnings are sampled. No raw headers or visitor identities are logged by these diagnostics. The executor waits up to five seconds for graceful draining. Daemon threads, database shutdown, queue saturation, transaction errors or abrupt termination can lose events. There is no retry, exactly-once guarantee or durable queue. A future durable broker with event IDs and idempotent writes could address crash loss at additional operational cost.

Only HTTP(S) DNS-style hosts survive parsing. The parser drops user information, IP literals, paths, queries and fragments, rejects credentials and single-label hosts, bounds Referer to 2048 characters and User-Agent to 1024, and uses Unknown on unsupported input. No DNS lookup occurs. Browser, OS and device labels use coarse substring rules. Hosts can contain identifying subdomains and timestamps can correlate with other records. Treat these fields as sensitive, spoofable observations. There is no IP column, fingerprinting, bot detection or unique visitor measure.

### Authorization and aggregation

```mermaid
flowchart TD
    A[GET analytics route] --> B{Verified JWT?}
    B -->|No| C[401]
    B -->|Yes| D{Shared analytics quota}
    D -->|Exhausted| E[429]
    D -->|Allowed or Redis unavailable| F[Check account and visible URL ID by owner and code]
    F -->|Hidden| G[404]
    F -->|Owned and undeleted| H[Read-only PostgreSQL aggregates]
    H --> I[Private no-store response]
```

The analytics quota is independent of management and redirect budgets. Redis failure opens only the quota gate. The existing account check and exact owner query still run. Expired links are included. An in-flight read authorized before deletion may finish. The summary uses one aggregate query with filtered counts and a maximum timestamp. Calendar ranges include both dates via UTC midnight at the start and exclusive midnight after the end. Today, today minus six days and today minus 29 days start the three windows. Daily grouping explicitly converts to UTC, then Java fills at most the configured number of dates. A closed list selects the SQL dimension. A window sum includes all groups before the top 50 limit. Bytewise label order breaks count ties.

### Schema

```mermaid
erDiagram
    USERS o|--o{ URLS : owns
    URLS ||--o{ CLICK_EVENTS : receives
    USERS {
        bigint id PK
    }
    URLS {
        bigint id PK
        bigint user_id FK
        varchar short_code UK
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

Flyway V5 creates an empty event table with a non-cascading foreign key. Legacy redirects may record events, but have no personal report owner. Soft deletion retains the row and historical events. The (url_id, clicked_at) index supports one-link time scans. Exact lifetime counts still grow in cost with traffic. No automatic retention policy exists. Plan a retention period, partitioning or daily rollups before large deployments. Deleting raw history would change lifetime counts unless retained aggregates account for it.

### System

```mermaid
flowchart LR
    Client --> Security[Spring Security and MVC]
    Security --> Limits[Selected route quotas]
    Limits --> Redis
    Limits --> Management[Accounts and URL management]
    Limits --> Redirect[Public redirect]
    Limits --> Reports[Owner analytics]
    Redirect --> Redis
    Redirect --> PostgreSQL
    Management --> PostgreSQL
    Management -->|Invalidate after deletion| Redis
    Reports --> PostgreSQL
    Redirect -->|Successful GET only| Queue[Bounded executor]
    Queue --> PostgreSQL
```


## Phase 9 OpenAPI and Swagger UI

OpenAPI provides a versioned, machine-readable description for integration clients. Swagger UI is the interactive HTML client. Springdoc WebMVC UI 3.2.1 is within the [Springdoc compatibility matrix](https://springdoc.org/faq.html) for Boot 4.1.x. LinkForge keeps Boot's managed Spring Framework 7 and Jackson 3. The release label V2 does not change the v1 route prefix or the health payload.

### Generation

```mermaid
flowchart LR
    M[MVC mappings] --> S[Springdoc controller scan]
    A[Operation and DTO annotations] --> S
    S --> C[OpenApiConfiguration customizer]
    R[ReportSchemas and ProblemDetail extension] --> C
    C --> J[OpenAPI JSON]
    C --> Y[OpenAPI YAML]
    J --> UI[Swagger UI]
```

The scan is restricted to com.linkforge.controller. Springdoc derives request schemas from the DTOs. The customizer documents framework errors, headers and explicit public parameters. It expands the existing report handler's constrained group parameter into five concrete paths alongside the summary. ReportSchemas describes the corresponding projections, health map and RFC 9457 extension. This avoids serializing entities, injected principals or servlet objects into the contract. Runtime validation remains in the existing services and deserializers. The schema describes examples and defaults, which may differ from deployment settings. UTF-8 byte limits and database uniqueness still require server-side checks.

### Bearer authorization

```mermaid
sequenceDiagram
    actor Developer
    participant UI as Swagger UI
    participant API as LinkForge
    Developer->>UI: Enter disposable registration data
    UI->>API: POST register then POST login
    API-->>UI: Profile then signed accessToken
    Developer->>UI: Authorize with token value only
    UI->>API: Private request with Authorization Bearer
    API->>API: Verify JWT, enforce quota and ownership
    API-->>UI: Real response
    Developer->>UI: Logout or reload to clear UI authorization
```

Only protected operations have bearerAuth requirements. Public health, registration, login and redirects require no authorization. An invalid explicitly supplied bearer token can still fail verification. The relative server URL / targets the same origin at the root context. Review the server path if mounting behind a prefix. Never use a third-party Swagger viewer with real credentials. Persistence, URL configuration overrides and the external validator are disabled. Logging out of the UI clears local authorization and does not revoke the JWT.

### Request handling

```mermaid
flowchart TD
    A[Incoming request] --> B{Documentation request?}
    B -->|No| C[Existing business security rules]
    B -->|Yes| D{API_DOCS_ENABLED at startup}
    D -->|false by default| E[No Springdoc mappings or UI assets]
    D -->|true| F[Allow listed GET paths]
    F --> G[Springdoc spec, configuration or UI assets]
    C --> H[Existing quotas and controller selection]
    H --> I[Only public redirect controller can mark a click]
```

Set `$env:API_DOCS_ENABLED = "true"` in PowerShell before startup or set the variable in IntelliJ. Restart with false to disable. GET /swagger-ui.html redirects to /swagger-ui/index.html. The UI reads /v3/api-docs/swagger-config and /v3/api-docs. YAML is at /v3/api-docs.yaml. Only the HTML, required scripts, styles and icons are granted public GET access when enabled. Static resource auto-mappings remain disabled. The single-segment /swagger-ui is still a possible legacy code lookup. New aliases swagger, swagger-ui, v3 and webjars already have reservation checks. There is no new alias restriction.

Controller-specific quota selection excludes the documentation handlers. The UI entry point's 302 carries no redirect resolution marker and cannot create a click. Requests made through Try it out reach business handlers with normal quotas, writes, lifecycle and privacy implications. Browser redirect following and CORS may obscure the original 302.

OpenApiDisabledTests checks the disabled surface. OpenApiIT exercises enabled docs with real Redis and PostgreSQL, compares the operation inventory, verifies schema references and checks isolation. Reproduce with the [suite commands](environment-configuration.md#isolation-and-troubleshooting). Update the operation annotations, report expansion, quotas and tests together whenever a route or wire shape changes. CI cannot infer every business rule or guarantee that future UI assets still match the explicit allowlist.

## Phase 10 container topology

The [deployment guide](deployment.md) describes the optional Compose runtime. The host launcher and IDE still use their own settings. Docker builds the same modular monolith using the Maven Wrapper and Java 21.

```mermaid
flowchart LR
    Host[Loopback client] -->|Published HTTP port| App
    subgraph Project[Compose backend network]
        App[One non-root JVM on port 8080]
        App -->|JDBC postgres:5432| PG[(PostgreSQL 18)]
        App -->|Lettuce redis:6379| Redis[(Ephemeral Redis)]
        App -->|Bounded click worker| PG
    end
    PG --> Data[Project pgdata volume]
```

Compose waits for an authenticated SQL check and Redis PONG before starting Java. Flyway and Hibernate initialize inside the JVM. The application health route measures HTTP availability only. JVM-local cache stripes require one active application instance. Redis counters can reset when Redis restarts. Persistent user, URL and click data belong to PostgreSQL.
