# LinkForge V1 architecture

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

## URL creation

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

