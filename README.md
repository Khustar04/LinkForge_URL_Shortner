# LinkForge

**V2 Phase 8 — Click analytics**

LinkForge is a Java backend that stores HTTP and HTTPS destinations in PostgreSQL and gives each one a short link. Following a short link returns a temporary redirect to the original destination.

## Features and stack

- Create short links with a random seven-character Base62 code or a case-sensitive custom alias.
- Set optional expiration, view derived status, and soft-delete links you own.
- Optionally record successful GET redirects and query six owner-only analytics reports.
- Persist links in PostgreSQL and resolve them with HTTP `302 Found` and `Cache-Control: no-store`.
- Validate destinations and return RFC 9457 ProblemDetail responses with stable error codes.
- Generate short URLs from a configured base URL and expose a simple health endpoint.
- Register users with unique normalized emails and salted BCrypt password hashes.
- Sign in with email and password and use a signed access token to retrieve the current account.
- Create owned links and browse or retrieve their metadata through an authenticated, owner-scoped API.

Built with Java 21, Spring Boot 4.1.3, Spring MVC, Spring Data JPA, Hibernate, Flyway, and PostgreSQL 18.7. Spring Boot manages Spring Security 7.1.3, including BCrypt password hashing and the Nimbus-backed JWT resource server. The Maven Wrapper 3.3.4 uses Maven 3.9.15. Tests use JUnit, Mockito, MockMvc, and PostgreSQL through a dedicated database or Testcontainers.

## Architecture and storage

Controllers map HTTP requests and responses. `UrlService` validates destinations, coordinates inserts and resolves codes. `UrlRepository` uses Spring Data JPA to access PostgreSQL. The centralized exception handler maps domain, framework, and database errors to ProblemDetail. See the [architecture diagrams](docs/architecture.md).

The `urls` table stores a generated `BIGINT` primary key, a required `TEXT` destination, a required unique `VARCHAR(16)` short code with PostgreSQL's `C` collation, and a required `TIMESTAMPTZ` creation time. Random codes and custom aliases share the same `short_code` column and global unique constraint. The existing schema supports both, so Phase 4 requires no migration. Flyway applies the existing migrations and Hibernate validates the schema at startup.

For each random candidate, `SecureRandom.nextInt(62)` selects one of 62 digits or letters for each of seven positions. Each `saveAndFlush` runs in a fresh `REQUIRES_NEW` transaction. If PostgreSQL rejects a random code with SQLSTATE `23505` on `urls_short_code_key`, the attempt rolls back and the service tries again. There are at most five insertion attempts, with at most five draws per attempt to skip reserved codes without looping indefinitely. A custom alias gets one insertion attempt. A collision returns 409, including when two accounts request the same alias concurrently.

A redirect performs a case-sensitive lookup and preserves the destination's path, query, percent escapes, and fragment. The temporary status and `no-store` instruct clients and caches to check LinkForge again on later requests.

Flyway V3 adds nullable `urls.user_id`. The `urls_user_id_fkey` foreign key points to `users.id` without cascading deletes. Existing rows retain a null owner and still redirect publicly. New API writes require an existing account. The composite index on `(user_id, created_at DESC, id DESC)` supports owner-scoped listing in the API's fixed order.

Flyway V4 adds nullable `expires_at` and `deleted_at` columns with type `TIMESTAMPTZ`. Existing rows start with both values null. The schema keeps its ownership index, foreign key, and case-sensitive uniqueness constraint. Expired and deleted codes remain occupied.

## API

### Health

`GET /api/v1/health` returns `200 OK` and the following body. This endpoint confirms the application is responding.

```
{"application":"LinkForge","status":"UP","version":"1.0"}
```

### Create a short URL

`POST /api/v1/urls` accepts `Content-Type: application/json` and requires `Authorization: Bearer <access token>`. This is an intentional change from Phase 2, when creation was public. The verified token determines the owner. Client-supplied owner IDs, emails, and usernames have no effect.

```json
{"originalUrl":"https://example.com/a%2Fb?q=a%2Bb&lang=en#part"}
```

A successful response returns `201 Created`. The short code and timestamp below are examples.

```json
{
  "originalUrl": "https://example.com/a%2Fb?q=a%2Bb&lang=en#part",
  "shortCode": "aB7xK9p",
  "shortUrl": "http://localhost:8080/aB7xK9p",
  "createdAt": "2026-12-06T08:00:00Z",
  "expiresAt": null,
  "status": "ACTIVE"
}
```

The destination must be an absolute HTTP or HTTPS URL of up to 2,048 characters. URL user information and unsafe control characters are rejected. LinkForge stores the destination as submitted.

Use a custom alias to make a short link easier to recognize or share.

```json
{"originalUrl":"https://example.com/resume","customAlias":"My-Resume_1"}
```

On success, the same 201 response has `shortCode: "My-Resume_1"` and ends `shortUrl` with `/My-Resume_1`. The alias must match `^[A-Za-z0-9_-]{3,16}$`. LinkForge preserves its exact spelling and case so a published URL matches what was requested. `My-Resume_1` and `my-resume_1` are distinct.

- An omitted or explicit JSON `null` alias requests a random seven-character code.
- Empty, whitespace-only, or otherwise invalid strings return 400 `INVALID_ALIAS`.
- Numbers, booleans, arrays, and objects return 400 `MALFORMED_JSON`.
- The case-insensitive reserved names are `api`, `auth`, `admin`, `login`, `register`, `logout`, `health`, `actuator`, `swagger`, `swagger-ui`, `v3`, `webjars`, `error`, `assets`, `static`, and `favicon`. They protect current and conventional infrastructure paths. Requests for a reserved name return 400 `RESERVED_ALIAS`, including the two-character `v3`. Legacy codes remain eligible for lookup wherever MVC selects the redirect controller.
- A taken code returns 409 `ALIAS_ALREADY_EXISTS`. This reveals occupancy and supplies no owner or destination details.

### Set link expiration

Add an optional `expiresAt` value when creating a random link or custom alias.

```json
{"originalUrl":"https://example.com/event","customAlias":"college-event","expiresAt":"2027-01-01T12:00:00Z"}
```

Use an ISO-8601 date and time with an explicit offset, such as `2027-01-01T12:00:00Z` or `2027-01-01T17:30:00+05:30`. Use a future timestamp for your run. Both examples represent the same instant. The application stores and returns UTC instants and truncates fractional seconds to PostgreSQL's microsecond precision. After normalization, expiration must be strictly in the future and at most 3,650 days ahead. This bound keeps API dates in a practical range. Omitted and null fields mean the link has no expiration. Invalid timestamps, missing offsets, and unsupported JSON types return 400 `INVALID_EXPIRATION`. A broken JSON document returns 400 `MALFORMED_JSON`. Ownership comes from the verified token. Client-supplied `deletedAt`, `status`, or owner fields have no effect.

The creation and private metadata responses add `expiresAt` and `status` to the four existing fields. The service derives status on demand. A deletion timestamp means `DELETED`. Otherwise an expiration equal to or earlier than the current time means `EXPIRED`. All other links are `ACTIVE`.

### List and retrieve your links

`GET /api/v1/urls?page=0&size=20` is an authenticated endpoint that was unavailable in Phase 2. Pages are zero-based. `page` defaults to 0 and accepts 0–10,000. `size` defaults to 20 and accepts 1–100. Invalid values return 400 `INVALID_PAGINATION`. Responses use `Cache-Control: no-store`.

```json
{
  "content": [{
    "originalUrl": "https://example.com/article",
    "shortCode": "aB7xK9p",
    "shortUrl": "http://localhost:8080/aB7xK9p",
    "createdAt": "2026-12-06T08:00:00Z",
    "expiresAt": null,
    "status": "ACTIVE"
  }],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

PostgreSQL filters rows and totals by the verified owner. The order is newest creation time first, then highest database ID for tied timestamps. A supported page past the end returns 200 with an empty `content` array and the owner's totals. Offset pagination skips `page × size` rows. Large offsets can cost more, and inserts between requests can shift page boundaries.

`GET /api/v1/urls/{shortCode}` returns metadata for an owned active or expired link, with `Cache-Control: no-store`. Listings and their totals include active and expired links and exclude deleted rows. Deleted links, unknown valid codes, links owned by someone else, and anonymous legacy links all return 404 `URL_NOT_FOUND` on private detail. Malformed codes follow the standard unmatched-route response. The repository looks up links by both code and owner, preventing a caller from reading another account's metadata by changing a code. This is protection against insecure direct object references, also called broken object-level authorization.

### Delete an owned link

Send `DELETE /api/v1/urls/{shortCode}` with your Bearer token. An owner can delete an active or expired link and receives **204 No Content**. The database sets `deleted_at` once and retains the row. Repeating the request returns 204 with the original deletion timestamp preserved. Unknown, foreign, and anonymous legacy links return 404. Missing or invalid tokens return 401. The deleted code remains reserved by the original row, so references shared in the past cannot be redirected to a new destination.

### Resolve a short URL

`GET /{shortCode}` returns `302 Found` for an active link, with the original destination in `Location`, `Cache-Control: no-store`, and an empty body. Expired or deleted links return **410** ProblemDetail with `URL_EXPIRED` or `URL_DELETED`, `no-store`, and no `Location`. Deletion takes priority when both apply. This is checked on each request. A 302 already delivered before deletion cannot be revoked. The route remains public when MVC selects the redirect controller. A well-formed but unallocated code returns `URL_NOT_FOUND`. Unmatched paths retain `RESOURCE_NOT_FOUND`. Use `curl -i` without `-L` to inspect the response.

### Register a user

`POST /api/v1/auth/register` accepts `Content-Type: application/json`. Use a disposable account in a local test environment.

```json
{"name":"Example Person","email":"Person.Name+demo@example.test","password":"example-only-passphrase"}
```

The API returns `201 Created` with a generated ID and timestamp.

```json
{"id":1,"name":"Example Person","email":"person.name+demo@example.test","createdAt":"2026-12-06T07:30:00Z"}
```

- The name is required, supports Unicode, and is limited to 100 Unicode code points after trimming surrounding whitespace. Control characters are rejected.
- The email is required. LinkForge trims surrounding whitespace and lowercases the address with `Locale.ROOT`. It accepts ASCII dot-atom addresses with a dotted domain, up to 254 characters overall. Dots and plus tags are preserved. Email delivery and ownership verification are outside this phase.
- The password is required and must have at least 15 Unicode code points and at most 72 UTF-8 bytes. The byte limit comes from BCrypt. LinkForge rejects oversized passwords before hashing and preserves spaces and Unicode exactly as submitted. There are no character-class rules.

Flyway V2 adds `users` with a generated `BIGINT` ID, `VARCHAR(100)` name, `VARCHAR(254)` email, `VARCHAR(255)` password hash, and `TIMESTAMPTZ` creation time. All fields are required. A check constraint requires lowercase ASCII email storage. The named `users_email_key` constraint enforces uniqueness for that canonical form.

Registration checks for an existing address before hashing with BCrypt cost 12 and a fresh salt. Hashing completes before the short insert transaction starts. If two requests race, PostgreSQL decides which insert succeeds. Only a violation of `users_email_key` becomes a duplicate-email response. Registration creates an account without a login session or token.

### Sign in and retrieve the current user

Send `POST /api/v1/auth/login` with `Content-Type: application/json` and the credentials of a registered test account.

```json
{"email":"Person.Name+demo@example.test","password":"example-only-passphrase"}
```

On success, HTTP 200 includes `Cache-Control: no-store` and `Pragma: no-cache`.

```json
{"accessToken":"<signed access token>","tokenType":"Bearer","expiresIn":900}
```

Send `GET /api/v1/auth/me` with `Authorization: Bearer <access token>`. HTTP 200 returns the ID, name, email, and creation timestamp of the account named by the verified token subject and sets `Cache-Control: no-store`.

| Method and path | Access |
| --- | --- |
| `POST /api/v1/auth/register` | Public |
| `POST /api/v1/auth/login` | Public |
| `GET /api/v1/health` | Public |
| `POST /api/v1/urls` | Valid Bearer access token |
| `GET /api/v1/urls` | Valid Bearer access token, own links only |
| `GET /api/v1/urls/{shortCode}` | Valid Bearer access token, link owner only |
| `DELETE /api/v1/urls/{shortCode}` | Valid Bearer access token, link owner only |
| `GET /{shortCode}` | Public when MVC selects the redirect for a random code or custom alias |
| `GET /api/v1/auth/me` | Valid Bearer access token |
| Other mapped endpoints | Denied by default |

Unmapped paths and normal MVC routing errors still receive their usual HTTP errors. Use the listed methods for public access. The filter chain does not grant automatic public access to HEAD, OPTIONS, or static resources.

### HTTP errors

Errors use `application/problem+json` with the RFC 9457 fields and a stable `errorCode` extension.

- **400** — `INVALID_URL` for rejected destinations or `MALFORMED_JSON` for missing or unreadable request bodies.
- **400** — `INVALID_NAME`, `INVALID_EMAIL`, or `INVALID_PASSWORD` for a rejected registration field.
- **400** — `INVALID_LOGIN_REQUEST` for missing or invalid login fields.
- **400** — `INVALID_PAGINATION` for invalid or out-of-range pagination parameters.
- **400** — `INVALID_ALIAS` for invalid alias strings or `RESERVED_ALIAS` for reserved names.
- **400** — `INVALID_EXPIRATION` for unsupported, malformed, non-future or out-of-range expiration values.
- **401** — `INVALID_CREDENTIALS` for an unknown login email or incorrect password. The response is identical in both cases.
- **401** — `AUTHENTICATION_REQUIRED` for a protected request without a token, or `INVALID_TOKEN` for an invalid, expired, or unusable token. Bearer failures carry a `WWW-Authenticate` challenge.
- **403** — `ACCESS_DENIED` when a recognized identity requests a mapped endpoint it cannot access.
- **404** — `URL_NOT_FOUND` for a valid code or alias unavailable to the endpoint or caller, or `RESOURCE_NOT_FOUND` for an unmatched route.
- **405** — `METHOD_NOT_ALLOWED`, with the supported methods in `Allow`.
- **409** — `EMAIL_ALREADY_EXISTS` when the normalized email is already registered.
- **409** — `ALIAS_ALREADY_EXISTS` when the exact requested alias is already occupied.
- **410** — `URL_EXPIRED` or `URL_DELETED` for an inactive public short link.
- **415** — `UNSUPPORTED_MEDIA_TYPE` for an unsupported request content type.
- **Other MVC client errors** — `REQUEST_ERROR`, including HTTP 406.
- **503** — `SHORT_CODE_GENERATION_FAILED` after five collisions or `DATABASE_UNAVAILABLE` for a JDBC connection failure.
- **500** — `INTERNAL_ERROR` for unexpected failures, including an invalid stored destination.

```json
{
  "type": "about:blank",
  "title": "Not Found",
  "status": 404,
  "detail": "No URL exists for this short code.",
  "instance": "/NoRow42",
  "errorCode": "URL_NOT_FOUND"
}
```

## Local setup

Use JDK 21 and PostgreSQL 18.7. The wrapper can download the pinned Maven distribution on first use. Run the commands below from the directory containing `pom.xml`.

### Create development and test databases

Connect with a PostgreSQL administrator account using `psql -h localhost -p 5432 -U postgres -d postgres -W`. On Windows, the executable is typically at `C:\Program Files\PostgreSQL\18\bin\psql.exe`.

Run the following in `psql` for a new local setup. The two `\password` commands prompt for separate passwords. Create the test role and database only if you intend to run integration tests without Docker.

```sql
CREATE ROLE linkforge_app LOGIN;
\password linkforge_app
CREATE DATABASE linkforge_db OWNER linkforge_app;

CREATE ROLE linkforge_test LOGIN;
\password linkforge_test
CREATE DATABASE linkforge_test_db OWNER linkforge_test;
```

### Environment variables

- `DB_URL` defaults to `jdbc:postgresql://localhost:5432/linkforge_db`.
- `DB_USERNAME` and `DB_PASSWORD` are required for the packaged application.
- `APP_BASE_URL` defaults to `http://localhost:8080`. It controls generated links and is independent of server binding or network exposure.
- `JWT_SECRET_BASE64` is required. Supply a standard Base64-encoded key of at least 32 random bytes. Key length alone cannot establish randomness.
- `JWT_ISSUER` defaults to `linkforge`. `JWT_AUDIENCE` defaults to `linkforge-api`. Set `JWT_ACCESS_TOKEN_TTL_SECONDS` between 60 and 3,600. Its default is 900 seconds.
- `TEST_DB_URL`, `TEST_DB_USERNAME`, and `TEST_DB_PASSWORD` are used together when selecting a dedicated integration database. Its JDBC URL must point to the exact database name `linkforge_test_db` and use a single host without URL options. Keep the test role and database separate from development.

[.env.example](.env.example) lists the variables. Spring Boot does not automatically load a standard `.env` file. Set variables in the launching shell or specify them in a local IDE run configuration.

### Windows PowerShell

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -version

$env:DB_URL = 'jdbc:postgresql://localhost:5432/linkforge_db'
$env:DB_USERNAME = 'linkforge_app'
$env:DB_PASSWORD = (Get-Credential -UserName $env:DB_USERNAME -Message 'Development database password').GetNetworkCredential().Password
$env:APP_BASE_URL = 'http://localhost:8080'
$jwtBytes = New-Object byte[] 32
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $rng.GetBytes($jwtBytes)
    $env:JWT_SECRET_BASE64 = [Convert]::ToBase64String($jwtBytes)
} finally {
    $rng.Dispose()
    [Array]::Clear($jwtBytes, 0, $jwtBytes.Length)
}
.\mvnw.cmd spring-boot:run
```

To run the JAR after verification, use `java -jar target/linkforge-1.0.0.jar` in the same shell. Use Ctrl+C to stop the application. A localhost address is reachable from the machine that opens it.

### Linux and macOS

Set `JAVA_HOME` to your JDK 21 directory and run these commands from Bash or Zsh. Using `sh ./mvnw` also works if the executable bit was lost in a Windows copy.

```sh
export JAVA_HOME='/path/to/jdk-21'
export PATH="$JAVA_HOME/bin:$PATH"
sh ./mvnw -version

export DB_URL='jdbc:postgresql://localhost:5432/linkforge_db'
export DB_USERNAME='linkforge_app'
if [ -n "${ZSH_VERSION-}" ]; then
  read -rs 'DB_PASSWORD?Development database password: '
else
  read -rs -p 'Development database password: ' DB_PASSWORD
fi
printf '\n'
export DB_PASSWORD
export APP_BASE_URL='http://localhost:8080'
export JWT_SECRET_BASE64="$(openssl rand -base64 32)"
sh ./mvnw spring-boot:run
```

### IntelliJ IDEA

1. Open this directory as a Maven project. In **File > Project Structure > Project**, select JDK 21 as the Project SDK and Java 21 as the language level.
2. In **Settings > Build, Execution, Deployment > Build Tools > Maven**, select the wrapper as Maven home. Under **Runner**, select JDK 21 for the JRE.
3. In **Run > Edit Configurations**, create or edit an Application configuration for `com.linkforge.LinkForgeApplication`. Select the project module and JDK 21 JRE. Supply `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, and `JWT_SECRET_BASE64` in **Environment variables**, or launch IntelliJ from a shell with those variables set. `APP_BASE_URL` and JWT claim settings are optional. Leave **Store as project file** off to keep any local values out of the shared configuration.
4. For a Maven test run with dedicated PostgreSQL, set `TEST_DB_*` in its own local run configuration and use JDK 21.

### Smoke check

From another terminal on Windows, while the application is running:

```powershell
$base = 'http://localhost:8080'
curl.exe -i "$base/api/v1/health"
$body = @{ originalUrl = 'https://example.com/a%2Fb?q=a%2Bb&lang=en#part' } | ConvertTo-Json
# Set $accessToken from your login response in this local session.
$headers = @{ Authorization = "Bearer $accessToken" }
$link = Invoke-RestMethod -Uri "$base/api/v1/urls" -Method Post -Headers $headers -ContentType 'application/json' -Body $body
Invoke-RestMethod -Uri "$base/api/v1/urls?page=0&size=20" -Headers $headers
curl.exe -i "$base/$($link.shortCode)"
curl.exe -i "$base/bad.code"
```

In Postman, send the registration example as raw JSON to `http://localhost:8080/api/v1/auth/register`. Check the four public fields in the 201 response. Resend with the same email and then with different capitalization. Both should return 409. Try an invalid name, email, and short password separately, followed by malformed JSON. Check the 400 error codes and confirm the response omits sensitive values. Repeat the V1 health, URL creation, and redirect checks above.

For authentication, send the login example with **Authorization > No Auth**. In a separate GET request to `/api/v1/auth/me`, choose **Authorization > Bearer Token** and paste the access token in the token field. Check the current account and `no-store`. Repeat without a token, with a changed token, and after expiration plus the 30-second clock-skew allowance. Expect 401 with a Bearer challenge. Compare incorrect-password and unknown-email login responses. Keep the token local to Postman and out of shared collections and exports.

Register and log in as two disposable accounts. Create at least two links with A and one with B. List links under each token and compare the owner-scoped totals. Set `size=1` for A and check pages 0 and 1, then try `size=0` for `INVALID_PAGINATION`. Fetch one of A's links through the private endpoint using both tokens. Expect 200 for A and 404 for B. Remove authorization and confirm that creation and private reads return 401, while both public short links still return 302. Disable automatic redirects to inspect the original response.

For Phase 4, use A's token to create a random link with the field omitted and another with `"customAlias": null`. Create a link with a fresh mixed-case alias such as `My-Resume_1` and confirm the exact spelling in the response. Resubmit it as A and B and try claiming the first random code as an alias. Each duplicate should return 409. Try an empty alias, a path containing a slash, a non-string alias, and `SwAgGeR` to compare the three 400 error contracts. Open the exact alias publicly with redirects disabled, then fetch its private details as both users. Confirm that A's listing includes random and custom links.

For Phase 5, create a link without expiration and a custom alias that expires shortly. Inspect the public response before and after its timestamp with redirect following disabled. As B, try to delete A's link and expect 404. As A, delete it twice and expect an empty 204 both times. Verify the public 410, private 404, listing totals, and a 409 when attempting to reclaim an expired or deleted alias.

## Automated tests

With all `TEST_DB_*` variables absent, integration tests use Docker and a disposable Testcontainers PostgreSQL 18.7 server. Without Docker, explicitly set all three variables for a dedicated PostgreSQL database.

```powershell
$env:TEST_DB_URL = 'jdbc:postgresql://localhost:5432/linkforge_test_db'
$env:TEST_DB_USERNAME = 'linkforge_test'
$env:TEST_DB_PASSWORD = (Get-Credential -UserName $env:TEST_DB_USERNAME -Message 'Test database password').GetNetworkCredential().Password
.\mvnw.cmd -B clean verify
```

On Linux or macOS, export the corresponding variables and use `sh ./mvnw -B clean verify`. Unit and MVC tests can run independently without PostgreSQL or Docker.

```powershell
.\mvnw.cmd '-Dtest=PostgresTestDatabaseTests,ShortCodeGeneratorTests,UrlServiceTests,UrlControllerTests,HealthControllerTests,RedirectControllerTests,GlobalExceptionHandlerTests' test
```

Integration tests apply Flyway and validate the JPA schema. Repository tests roll back their writes. Tests that exercise committed transactions or real HTTP requests clean up by their own unique destination values. Keep the dedicated test database exclusive to the suite during verification.

If the wrapper cannot use the cache or download Maven, select JDK 21 and invoke an existing Maven 3.9.15 installation or the exact `bin\mvn.cmd` from a trusted cached 3.9.15 distribution:

```powershell
& 'C:\path\to\apache-maven-3.9.15\bin\mvn.cmd' -B clean verify
```

[GitHub Actions](.github/workflows/ci.yml) uses Java 21 and a PostgreSQL 18.7 service with throwaway job credentials. Those credentials exist only to initialize and use the service container for one job. Application credentials remain private and are never needed by CI.

## V2 Phase 8 click analytics

A click means LinkForge resolved a public GET to 302. Repeats, bots and link previews can count. A click says nothing about a human visitor or a completed page load. Both Redis hits and PostgreSQL lookups qualify. HEAD, private reads, creation, rejected requests and lifecycle errors do not count.

V5 adds an empty click_events table. Recording defaults off. Reads remain available for earlier events. Set these variables in the application environment or IntelliJ run configuration, then restart.

| Variable | Default | Bounds |
|---|---:|---|
| ANALYTICS_ENABLED | false | true or false |
| ANALYTICS_ASYNC_CORE_POOL_SIZE | 2 | 1–16 |
| ANALYTICS_ASYNC_MAX_POOL_SIZE | 4 | core–16 |
| ANALYTICS_ASYNC_QUEUE_CAPACITY | 1000 | 1–10000 |
| ANALYTICS_MAX_RANGE_DAYS | 90 | 1–366 |
| RATE_LIMIT_ANALYTICS_MAX_REQUESTS | 30 | 1–1000000 |

Use a Bearer token on all six GET routes under `/api/v1/urls/{shortCode}/analytics`. Active and expired links are visible only to their owner. Missing or invalid authentication gives 401. Unknown, foreign, deleted and ownerless links give 404. Database connection failures give 503 DATABASE_UNAVAILABLE. With RATE_LIMIT_ENABLED all reports share one per-account quota per window. A 429 includes Retry-After. Redis outages allow reads through to normal authorization and PostgreSQL.

| Suffix | Result |
|---|---|
| none | Lifetime total and latest time, plus UTC calendar counts ending today |
| /daily | Ascending dates including days with zero clicks |
| /referrers, /devices, /browsers, /os | Top 50 labels ordered by descending clicks then ascending label, with the omitted sum in otherClicks |

Example summary for a link with two recorded clicks

```json
{"shortCode":"Event-1","totalClicks":2,"todayClicks":1,"last7DaysClicks":2,"last30DaysClicks":2,"lastClickedAt":"2026-12-19T10:00:00Z"}
```

With no clicks every count is zero and lastClickedAt is null. Only daily and breakdown routes filter dates. Use inclusive YYYY-MM-DD parameters, for example `/daily?from=2026-12-18&to=2026-12-19`. The end defaults to today. An omitted start covers seven days ending on that end, capped by the configured maximum. Invalid, reversed, future and excessive ranges give 400 INVALID_DATE_RANGE.

```json
[{"date":"2026-12-18","clicks":1},{"date":"2026-12-19","clicks":1}]
```

Example devices response

```json
{"totalClicks":2,"items":[{"label":"Desktop","clicks":1},{"label":"Unknown","clicks":1}],"otherClicks":0}
```

Writes are asynchronous and best effort. Poll for visibility. A full queue drops work, and failures or crashes can lose events. Domains and broad device labels are approximate, unverified and potentially sensitive. No visitor identity is derived. The cache now uses v2 keys with a URL ID so a hit needs no database lookup for the destination. See [architecture](docs/architecture.md) for the pipeline and [the manual guide](docs/phase8-verification.md) for setup, tests and limitations.

Run the additional integration suite with the same isolated TEST_DB_* and TEST_REDIS_PORT as the other Redis suites.

```powershell
.\mvnw.cmd -B "-Dtest=AnalyticsIT,AnalyticsFallbackIT,ClickWorkerIT" test
```

## V2 Phase 7 request limits

Authentication identifies the caller. Rate limiting bounds how often the caller can reach expensive operations, including BCrypt and link creation. Enable it explicitly with `RATE_LIMIT_ENABLED=true` (default false). `RATE_LIMIT_WINDOW_SECONDS` defaults to 60 and accepts 1–86400. Each maximum accepts 1–1000000. All four combinations of the cache and limiter switches are supported.

| Method and path | Identity | Requests per window | Variable | Redis unavailable |
| --- | --- | ---: | --- | --- |
| POST /api/v1/auth/register | IP | 5 | RATE_LIMIT_REGISTER_MAX_REQUESTS | 503 |
| POST /api/v1/auth/login | IP | 5 | RATE_LIMIT_LOGIN_MAX_REQUESTS | 503 |
| POST /api/v1/urls | User | 20 | RATE_LIMIT_CREATE_MAX_REQUESTS | 503 |
| GET /api/v1/urls | User | 60 | RATE_LIMIT_LIST_MAX_REQUESTS | Continue |
| GET /api/v1/urls/{shortCode} | User | 60 | RATE_LIMIT_DETAILS_MAX_REQUESTS | Continue |
| DELETE /api/v1/urls/{shortCode} | User | 20 | RATE_LIMIT_DELETE_MAX_REQUESTS | Continue |
| GET /{shortCode} | IP | 120 | RATE_LIMIT_REDIRECT_MAX_REQUESTS | Continue |
| GET /api/v1/health and GET /api/v1/auth/me | — | Unlimited | — | Continue |

The first admitted request starts the fixed window for that policy and identity. The smaller authentication quotas limit password work, writes have a moderate budget, and reads have more room. These initial values require workload-specific tuning. A selected request consumes quota before body parsing, including malformed JSON, bad credentials, validation failures, unknown aliases and business conflicts. Success never resets the counter. Security rejects missing or invalid credentials first. Unmatched paths and unsupported methods retain their MVC errors. Once exhausted, the limit takes precedence over controller validation, redirects and lifecycle errors.

A rejection returns 429 `RATE_LIMIT_EXCEEDED` with `Retry-After` rounded up to at least one second. An unavailable decision for registration, login or creation returns 503 `RATE_LIMITER_UNAVAILABLE`. Both use path-only ProblemDetail, no-store and no Location. Other operations continue with normal ownership and lifecycle checks. A Redis timeout can consume quota even if the result is lost. LinkForge never replays that attempt. After a one-second cooldown a later request can reconnect. The redirect cache retains its separate process-wide bypass until restart.

Public quotas use the direct socket peer. Forwarding headers are ignored. Clients behind NAT share a quota, while rotating addresses can evade IP limits. Behind a proxy, deploy trusted source restrictions and strip spoofable headers at the boundary before configuring trusted address resolution. Without that setup the proxy itself shares one quota. User quotas use the verified JWT subject across tokens, aliases and query strings.

### Local limiter checks

Use a dedicated loopback Redis as described below. Set the same variables in IntelliJ under **Run → Edit Configurations → Environment variables** or in PowerShell. Keep the existing PostgreSQL and JWT settings.

```powershell
$env:RATE_LIMIT_ENABLED = 'true'
$env:RATE_LIMIT_WINDOW_SECONDS = '15'
$env:RATE_LIMIT_LOGIN_MAX_REQUESTS = '2'
$env:RATE_LIMIT_CREATE_MAX_REQUESTS = '1'
$env:RATE_LIMIT_REDIRECT_MAX_REQUESTS = '3'
.\mvnw.cmd spring-boot:run
```

In Postman disable redirect following. Send two failed logins, then a third with a changed forwarding header. Expect 401, 401, then 429. Inspect the countdown and retry after expiry. Create one link per account and verify a renewed token for the first account still receives 429 during its window. Request four valid aliases from one peer and confirm the fourth response has no Location. On an isolated instance, stop Redis and verify 503 on login while public redirects and authorized deletion continue. Restore Redis, allow the cooldown to pass and repeat. Check that the deleted link still returns 410.

```powershell
docker exec linkforge-redis redis-cli --scan --pattern 'linkforge:ratelimit:v1:*'
docker exec linkforge-redis redis-cli GET 'linkforge:ratelimit:v1:login:ip:7f000001'
docker exec linkforge-redis redis-cli PTTL 'linkforge:ratelimit:v1:login:ip:7f000001'
```

For automated verification use a dedicated PostgreSQL test database and a dedicated Redis test service. Set `TEST_REDIS_PORT` to its loopback port. The Redis suites run separately from standard verification. Run from the project directory.

```powershell
$env:RATE_LIMIT_ENABLED = 'false'
$env:REDIS_CACHE_ENABLED = 'false'
.\mvnw.cmd -B clean verify
.\mvnw.cmd -B "-Dtest=RedisRedirectIT" test
.\mvnw.cmd -B "-Dtest=RateLimitIT" test
```

Before production use, enable limits explicitly, restrict Redis network and credential access, plan capacity and eviction, verify proxy topology, and tune quotas against actual traffic. Shared Redis memory pressure, eviction, failover and data loss can shorten windows. A counter key encodes the client address reversibly. Treat it as sensitive operational data.


## V2 Phase 6 Redis redirect caching

Redis is an optional in-memory cache. A public redirect checks Redis first. A usable hit avoids the PostgreSQL lookup. A miss reads PostgreSQL and stores only an active link with a valid destination. Missing, expired, deleted, and invalid links are never cached. Private endpoints and authentication always use their existing paths. The HTTP response contract is unchanged, including `Cache-Control: no-store`.

| Environment variable | Default and supported values |
| --- | --- |
| `REDIS_CACHE_ENABLED` | `false`. Enable explicitly with `true` |
| `REDIS_HOST` | `localhost`. Must be nonblank. |
| `REDIS_PORT` | `6379` (1–65535) |
| `REDIS_PASSWORD` | Empty for isolated local development. Supply through the environment when needed |
| `REDIS_DATABASE` | `0`. Must be nonnegative and available on the server |
| `REDIS_CONNECT_TIMEOUT` | `200ms` (1ms–2s) |
| `REDIS_TIMEOUT` | `200ms` (1ms–2s) |
| `REDIS_CACHE_TTL_SECONDS` | `300` (1–3600) |

### Windows setup

Use an existing Docker installation in engine mode. This digest identifies the Redis 8.12.2 image used for verification.

```powershell
docker version
docker run -d --name linkforge-redis -p 127.0.0.1:6379:6379 redis@sha256:e490f9a6ba3361161b216cfd6f2fc4126c6e41d63b4c3611fb36dd3f14757030
docker exec linkforge-redis redis-cli PING
docker stop linkforge-redis
docker start linkforge-redis
docker restart linkforge-redis
```

Expect `PONG` when Redis is ready. Unauthenticated Redis is for isolated loopback development only. Add `REDIS_CACHE_ENABLED=true` to the IntelliJ run configuration environment or set it in the PowerShell session that launches LinkForge. Keep existing database and JWT environment settings. Set the flag to `false` for PostgreSQL-only startup. If connection failures trigger bypass, check Docker, port mapping, credentials, and `PING`, then restart **LinkForge** to create a fresh cache generation. Redis recovery by itself leaves the running application in bypass.

```powershell
$env:REDIS_CACHE_ENABLED = 'true'
$env:REDIS_HOST = '127.0.0.1'
.\mvnw.cmd spring-boot:run
```

### Verification

Run the baseline suite with the dedicated PostgreSQL test database as usual. Run the Redis suite separately with the same test database and a **dedicated** local Redis instance. The explicit test fails if the Redis test port is absent or its server cannot be reached. CI runs both commands.

```powershell
.\mvnw.cmd -B clean verify
$env:TEST_REDIS_PORT = '6379'
.\mvnw.cmd -B "-Dtest=RedisRedirectIT" test
```

In Postman, disable automatic redirect following. Create a permanent custom alias, request its public URL twice, and expect the same empty 302 with exact `Location`. Enable DEBUG for `com.linkforge.cache` and `com.linkforge.service.UrlService` to compare cache events with PostgreSQL lookups. The integration suite also verifies the repository lookup count directly. Inspect your own keys in local Redis only.

```powershell
docker exec linkforge-redis redis-cli --scan --pattern 'linkforge:redirect:v2:*'
docker exec linkforge-redis redis-cli PTTL 'linkforge:redirect:v2:your-test-alias'
docker exec linkforge-redis redis-cli DEL 'linkforge:redirect:v2:your-test-alias'
```

Repeat with a short-lived link and compare its lower PTTL. Warm a permanent link, attempt deletion as a different owner, then delete as its owner and verify public 410. Stop your isolated Redis instance, delete a warmed fixture, restore Redis, and check the 410 again before and after restarting LinkForge. Use only disposable links for these experiments.

To measure performance, use the same dataset, JVM, database, request sequence, and concurrency for enabled and disabled runs. Warm the JVM separately from cache priming. Record database lookup counts, errors, and median and tail latency for matched request counts. PostgreSQL lookup reduction alone does not establish a latency improvement.



## V2 Phase 8 local verification

On Java 21.0.11, Maven 3.9.15, PostgreSQL 18.7 and Redis 8.12.2, the standard suite passed 288 tests. The four RedisRedirectIT, five RateLimitIT and nine analytics integration cases also passed. This gives 306 distinct passing tests with zero failures, errors or skips. Hosted CI and independent manual verification remain pending.

The packaged upgrade preserved a V4 link and began with zero events. Six successful GET requests including four concurrent requests produced six rows with one redirect lookup. A simulated insert failure left the redirect intact and incremented the worker failure counter. These are correctness observations. No latency benchmark was run.

## V2 Phase 7 verification

On Windows with Java 21.0.11, Maven 3.9.15, PostgreSQL 18.7 and Redis 8.12.2, clean verify passed 273 cases, RedisRedirectIT passed 4 and RateLimitIT passed 5. All 282 passed with zero failures, errors or skips. A packaged run admitted three of nine concurrent redirects under a quota of three. It verified quota expiry, cross-account isolation, independent recovery after Redis outages and continued rejection of a deleted link despite a restored cache entry. Hosted CI and manual Phase 7 checks are pending.

## V2 Phase 6 verification

- Windows Maven Wrapper clean verify passed 265 tests with zero failures, errors, or skips, including the 259-test Phase 5 baseline.
- The explicitly selected Redis suite passed 4 tests with zero failures, errors, or skips. The environment used Java 21.0.11, Maven 3.9.15, PostgreSQL 18.7, and Redis 8.12.2.
- A real cache miss followed by a hit made one PostgreSQL repository lookup across two redirects. No latency benchmark was run.
- Packaged live checks passed against disposable PostgreSQL and Redis. They covered startup during a Redis outage, exact redirects, shortened TTL, authorized invalidation, and an intentionally restored stale entry that remained unusable before and after restarting LinkForge.
- Hosted CI execution remains unverified.

## V2 Phase 5 verification

- Windows Maven Wrapper clean verify passed 259 tests with zero failures, errors, or skips.
- The build used Java 21.0.11, Maven 3.9.15, and a dedicated disposable PostgreSQL 18.7 instance.
- PostgreSQL integration tests used genuine signed JWTs and an adjustable clock for expiration boundaries.
- The packaged application upgraded a disposable V3 database to V4 with existing users and links intact. Live requests verified public redirects, expiration, owner-only deletion, private filtering, and code reservation.

## V2 Phase 4 verification

- Windows Maven Wrapper `clean verify` passed 242 tests with Java 21.0.11, Maven 3.9.15, and PostgreSQL 18.7. All 190 baseline cases and 52 new cases passed, with zero failures, errors, or skips.
- The suite used signed JWTs and PostgreSQL to verify shared-namespace conflicts, exact alias spelling, owner-only metadata, and one successful insert during a concurrent claim. The existing three Flyway migrations are unchanged.
- The packaged JAR passed two-account checks for omitted and null aliases, case-distinct custom aliases, validation and occupancy errors, anonymous redirects, private ownership, and mixed listings. Concurrent live requests returned one 201 and one 409. A database query confirmed the winning owner, and packaged configuration inspection confirmed environment placeholders.

## V2 Phase 3 verification

- Windows Maven Wrapper `clean verify` passed 190 tests with Java 21.0.11, Maven 3.9.15, and PostgreSQL 18.7. All 173 baseline cases and 17 new cases passed, with zero failures, errors, or skips.
- The PostgreSQL suite verified the V3 foreign key, owner-scoped pagination and retrieval using signed JWTs, collision retries with the same owner, concurrent inserts, and cleanup that preserved unrelated fixtures.
- The packaged upgrade migrated a database seeded by the pre-V3 JAR. Its existing account could still sign in, and its legacy link retained a null owner and a public redirect. Two-account live checks verified separate listings, owner-scoped totals, uniform private 404 responses, public redirects, and the exact owner IDs stored by PostgreSQL.

## V2 Phase 2 verification

- Windows Maven Wrapper `clean verify` passed 173 tests on Java 21.0.11, Maven 3.9.15, and PostgreSQL 18.7. This includes all 128 Phase 1 baseline tests and 45 new tests, with zero failures, errors, or skips.
- The executable JAR passed local checks for registration, login, the protected profile, tampered and expired tokens, and public URL creation and redirection. The generated token's signature and configured expiration were verified. Startup without a signing key failed with a configuration error.
- Both existing Flyway migrations matched their original checksums. The packaged credential settings reference environment variables. GitHub Actions is configured to generate a disposable test key and still needs a hosted run.

## V2 Phase 1 verification

- Windows Maven Wrapper `clean verify` passed 128 tests with Java 21.0.11, Maven 3.9.15, and PostgreSQL 18.7. This includes all 91 V1 tests and 37 registration tests. There were zero failures, errors, or skipped tests.
- In a disposable database, a link created by the V1 JAR still redirected after the V2 JAR applied the new migration and validated the schema. The V2 JAR also passed the live health, URL creation, redirect, registration, duplicate-email, and invalid-input checks.
- PostgreSQL integration tests verified the BCrypt byte boundary, password matching and salting, database constraint handling, scoped cleanup, and one successful insert for two concurrent requests for the same normalized email.

## V1 verification baseline

- Windows wrapper version check and `clean verify` passed with Java 21.0.11, Maven 3.9.15, and a dedicated PostgreSQL 18.7 test database. All 91 tests passed, including the original 86. There were zero failures, errors, or skipped tests. The 76 unit and MVC cases, including database-selection unit tests, also passed with all database variables unset.
- The suite covered real PostgreSQL uniqueness, independent retry transactions, concurrent creation, redirect and error handling, and database selection. A seeded unrelated row survived cleanup and the separate development database was untouched by the suite.
- The executable and original JARs were inspected after the clean build. Application files contain credential placeholders, and missing credentials produced clear startup errors.
- The packaged app returned 200 for health, 201 for creation, and 302 for redirection with the exact destination and `no-store`. Live error checks returned 400, 404, and a generic 500 for invalid stored data. A PostgreSQL query confirmed persistence, and both temporary processes were stopped.
- Mockito uses JVM startup instrumentation in Maven. The dynamic attachment warning did not recur. The JVM still emitted a non-blocking class data sharing warning.
- Phase 4 recorded 10 manual checks and Phase 5 recorded 13. Those counts are the prior baseline. GitHub Actions and the Docker Testcontainers path are pending execution. The Unix wrapper passed a syntax check on Windows.

## Credential exposure and rotation

Previous copies of `src/main/resources/application.properties`, `target/classes/application.properties`, `target/linkforge-1.0.0.jar`, and `target/linkforge-1.0.0.jar.original` contained literal values for `spring.datasource.username` and `spring.datasource.password`. Treat the old password as exposed. Rotation is a manual release requirement.

1. Connect to the existing PostgreSQL server in an authorized `psql` session as the app role or an administrator. Confirm the target role and server.
2. Run `\password linkforge_app` for the example role, or substitute the actual affected role name. Enter a new unique password at the prompts. If the password was reused, rotate it where it was reused.
3. Update `DB_PASSWORD` in the shell or local IntelliJ configuration and restart LinkForge. Update any separately rotated test role through `TEST_DB_PASSWORD`. Confirm the new login and run the smoke check.
4. Remove only obsolete LinkForge JAR copies and compiled configuration files that still contain the old value. `clean verify` replaces generated copies under the project’s `target/`. Check backups, exported JARs, or other clones separately and review their Git history if available.

API errors omit database diagnostics, stack traces, submitted destinations, and query parameters. Store credentials outside version control and use dedicated roles. Requests to destinations are made by the redirect client. LinkForge allows arbitrary valid HTTP and HTTPS destinations, so a public deployment would need abuse controls. The health response is a simple application status response and does not actively probe database availability.

## Roadmap and limitations

- **V1.0** introduced public creation, persistence, redirects, and standardized API errors.
- **V2 Phase 1** implements registration and secure password storage.
- **V2 Phase 2** implements email/password login, HS256 access tokens, and the protected current-user API.
- **V2 Phase 3** requires authentication for URL creation and adds owner-only detail and paginated listing. Legacy links keep their public redirects.
- **V2 Phase 4** adds immutable custom aliases in the shared short-code namespace.
- **V2 Phase 5** adds optional expiration and owner-only soft deletion. A future retention policy must account for retained destinations and link rows while keeping old codes reserved.
- **V2 Phase 6** adds optional lifecycle-aware Redis caching for public redirects.
- **V2 Phase 7** adds optional Redis quotas for authentication attempts, link management and public redirects.
- **V2 Phase 8** adds optional asynchronous click recording and six owner-only reports. Independent manual verification is pending.
- **V3, planned** — evaluate operational monitoring and abuse controls before wider use.

The explicit HTTP 409 response reveals account existence. The application has no email verification, MFA, refresh tokens, or immediate per-token revocation. Use HTTPS outside local development. Reusing the same signing key across restarts preserves unexpired tokens. Replacing the key invalidates tokens issued under the old key, so a deployed service needs an explicit rotation and reauthentication strategy. This is a local portfolio backend. CI runs the build and tests only.

