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

Spring routing accepts seven Base62 characters in the short-code segment. A malformed route is a resource 404. The service revalidates a stored destination before returning it. If stored data is invalid, the handler returns a generic 500. A temporary redirect and `no-store` avoid instructing clients to remember a permanent destination. The redirect itself does not change the row.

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

The [endpoint access list](../README.md#sign-in-and-retrieve-the-current-user) names the public methods and protected profile route. For other requests, the chain checks which MVC handler would run. It allows the existing redirect controller for GET and lets MVC produce its standard routing errors. A mapped route outside the allowlist is denied, even if its path resembles a short code. Internal error dispatches can still render a response.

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

