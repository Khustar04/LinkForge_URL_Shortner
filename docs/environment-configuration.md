# LinkForge local environment configuration

An environment variable is a named string a program receives from its launcher. External configuration lets developers run the same build against different services without putting passwords in source code. The local file is **plaintext**. Keep it private, outside shared backups, support bundles, screenshots, images and Git.

## First run on Windows

1. Open PowerShell in the folder containing `pom.xml`, `mvnw.cmd` and `scripts`. Use a trusted checkout. Set `JAVA_HOME` to a JDK 21 or 25 directory for this session if needed and put its bin directory first on PATH. Check `.\mvnw.cmd -version`.
2. Run `git check-ignore -v .env` and `git ls-files -- .env`. Expect an ignore rule and **no tracked path** respectively. Stop if either check fails. Never force-add a secret file. Review `git status --short` and staged filenames before committing.
3. Only if the file does not exist, run `Copy-Item .env.example .env`. Set DB_USERNAME in your private file and confirm DB_URL targets your local development database. Use an existing local role with a fresh password. The local postgres account is for development only. The application cannot set or rotate the database password for you.
4. For blank DB_PASSWORD and JWT_SECRET_BASE64 lines, run the block below once. It prompts without echoing, creates a fresh random 48-byte signing key locally, and fills only those two empty entries. Avoid transcripts, screen sharing and clipboard history. Do not paste secrets into commands. Close the terminal after setup. Plaintext exists temporarily in memory.
5. Start PostgreSQL and, if using rate limiting or caching, the intended local Redis instance. Run `.\scripts\run-local.ps1`. Stop with Ctrl+C. A fresh checkout defaults to caching, limiting, recording and API docs off. A private file can opt in independently.

```powershell
& {
    git check-ignore -q -- .env
    if ($LASTEXITCODE -ne 0) { throw 'Check .env ignore rule first.' }
    $tracked = git ls-files -- .env
    if ($LASTEXITCODE -ne 0 -or $tracked) { throw 'Check Git tracking first.' }
    $path = (Resolve-Path -LiteralPath .env -ErrorAction Stop).Path
    $lines = [IO.File]::ReadAllLines($path)
    $db = [Array]::IndexOf($lines, 'DB_PASSWORD=')
    $jwt = [Array]::IndexOf($lines, 'JWT_SECRET_BASE64=')
    if ($db -lt 0 -or $jwt -lt 0 -or @($lines -match '^(DB_PASSWORD|JWT_SECRET_BASE64)=').Count -ne 2) {
        throw 'Expected exactly two empty secret entries. Check the file privately.'
    }
    $secret = Read-Host 'Fresh local PostgreSQL password' -AsSecureString
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $password = [Net.NetworkCredential]::new('', $secret).Password
        if ([string]::IsNullOrWhiteSpace($password)) { throw 'Password required.' }
        $rng.GetBytes($bytes)
        $lines[$db] = 'DB_PASSWORD=' + $password
        $lines[$jwt] = 'JWT_SECRET_BASE64=' + [Convert]::ToBase64String($bytes)
        [IO.File]::WriteAllLines($path, $lines, [Text.UTF8Encoding]::new($false))
    } finally {
        $rng.Dispose()
        $secret.Dispose()
        [Array]::Clear($bytes, 0, $bytes.Length)
    }
}
```

For an existing configuration, update individual entries privately. Never reuse an exposed value. If disclosure is suspected, rotate the affected credentials at their source first. Have the authorized database administrator change the affected role password through a secure prompt such as psql's `\password role_name`. Coordinate the cutover, update all relevant secret stores and overrides, restart and verify connectivity. Replacing the single JWT signing key invalidates outstanding tokens. Plan reauthentication. Rotate Redis credentials separately if affected. Review logs and Git exposure with the maintainer. Removing a file alone does not revoke a secret.

## Switching JDKs

Java 21 and 25 are supported runtimes. The Maven compiler always targets Java 21 so a build made on 25 can run on 21. Keep the IDE language level at 21. The launcher rejects other major versions and fails on a broken JAVA_HOME. Without JAVA_HOME it selects the first java.exe on PATH. A bare java command always uses PATH, so check the wrapper too.

Use a fresh Windows PowerShell session in the Maven project directory. Enter the installed JDK root without quotes or the bin suffix when prompted. These settings last only in this shell. Close it to restore the original selection. Do not add JAVA_HOME or PATH to .env.

```powershell
$env:JAVA_HOME = Read-Host 'Installed JDK 25 directory'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
where.exe java
java -version
.\mvnw.cmd -version
.\scripts\test-run-local.ps1 -ExpectedJava 25
.\scripts\run-local.ps1
```

For Java 21 choose the JDK 21 directory and use `-ExpectedJava 21`. The optional parameter checks the JDK release file and exercises both JAVA_HOME and PATH with a temporary wrapper. Running without the parameter keeps the original standalone checks. CI runs both Windows launcher configurations and the complete Linux Maven suite for each JDK, including Redis, rate limiting, analytics and OpenAPI.

## File syntax and precedence

- Use UTF-8, one uppercase `KEY=value` per line. No spaces around the key, export prefix, trailing semicolon, wrapping quotes, inline comments or multiline values. Blank lines and lines beginning with # after optional whitespace are ignored.
- The PowerShell launcher splits once. Every character after the first equals sign, including further equals signs, spaces, quotes, #, dollar signs and backslashes, is literal. There is no shell evaluation or interpolation. Spring can still interpret Spring placeholder syntax in property values. Native IDE file parsers can differ. Use an explicit process variable for ambiguous values.
- Use the application names below only. Unknown keys, duplicates, NULs and malformed entries fail even if overridden. Test-only names are recognized but removed from the application child. Never store test credentials in the development file.
- **Launcher order** for each name is an existing process variable, then the file, then the application's default if absent. A present blank required value fails. Empty optional assignments can displace defaults. Omit a setting to inherit its default. The launcher requires the file, validates required settings and Java 21 or 25, then passes its copy of the environment to the wrapper process. The parent session is untouched. The wrapper returns the exit status. Only run trusted Maven plugins and wrapper code.
- This is an opt-in local launch. No Spring configuration imports, global profile changes or new dependencies. A global import would also affect other starts and use Java properties escaping rules. Plain Maven, tests and java -jar do not automatically read this file. Higher-priority JVM, command-line or direct Spring property overrides can still change settings. Avoid conflicting sources such as SPRING_DATASOURCE_URL. See [Spring Boot external configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html).

### Temporary Swagger override

```powershell
$env:SERVER_ADDRESS = '127.0.0.1'
$env:API_DOCS_ENABLED = 'true'
.\scripts\run-local.ps1
# After stopping, remove this temporary value to return to the file.
Remove-Item Env:API_DOCS_ENABLED -ErrorAction SilentlyContinue
```

Use 'false' to force docs off. Restart after each change. With the default port, check /api/v1/health and, only when enabled, /swagger-ui/index.html and /v3/api-docs on http://127.0.0.1:8080. SERVER_ADDRESS is a Spring setting supplied directly in this shell or IntelliJ, outside the file allowlist. Keep the loopback binding while using local Swagger. APP_BASE_URL does not control the listening address.

## IntelliJ IDEA

1. Open the Maven project folder containing pom.xml. Set **File → Project Structure → Project SDK** to 21 or 25 and language level to 21. Under **Settings → Build Tools → Maven → Runner**, select JDK 21 or 25.
2. **Run → Edit Configurations → Application**. Keep your original configuration. Use **Duplicate** for experiments. Main class is `com.linkforge.LinkForgeApplication`, JRE 21 or 25, project module classpath and working directory the folder containing pom.xml. Keep **Store as project file** off.
3. **Explicit mode** keeps your existing environment variables with no file selected. Edit API_DOCS_ENABLED there and restart with Run. Check for stale inherited or explicitly saved secrets before using this mode.
4. **Native file mode** uses the folder/browse control in **Environment variables → Browse for .env files and scripts**. Choose the absolute project-root .env, no scripts. Avoid overlapping names in inherited, explicit and file sources. Change the file to switch Swagger, or remove that line and define the flag explicitly. Apply and Run. Attach only to the application. IntelliJ passes file entries directly, without the launcher's allowlist or test-variable stripping. Never select a file containing test credentials. [JetBrains documentation](https://www.jetbrains.com/help/idea/program-arguments-and-environment-variables.html) describes file selection. This guide does not assume duplicate priority across IDE versions.
5. **Guaranteed override mode** uses the same launcher from IntelliJ's PowerShell terminal. For a Run button with the Shell Script plugin available, add a local Shell Script configuration, select script path scripts/run-local.ps1, interpreter powershell.exe, interpreter options -NoProfile -File, and project root working directory. Set explicit variables on that configuration and leave native file loading off. Run the configuration. The launcher reads the file exactly once. This starts Maven as a child and is separate from direct Java debugging.

## Configuration reference

These are the supported application settings for the launcher. Defaults below come from application configuration or normal logging levels. The framework itself supports other options outside this allowlist.

| Names | Default and validation |
|---|---|
| APP_BASE_URL | http://localhost:8080, absolute HTTP(S), no user info, query or fragment. Trailing slash normalized. |
| DB_URL | jdbc:postgresql://localhost:5432/linkforge_db. Keep credentials out of URLs. |
| DB_USERNAME, DB_PASSWORD | Both required, no fallback. Keep the password private. |
| JWT_SECRET_BASE64 | Required secret. Standard Base64 encoding of at least 32 cryptographically random bytes. Length cannot prove randomness. |
| JWT_ISSUER, JWT_AUDIENCE, JWT_ACCESS_TOKEN_TTL_SECONDS | linkforge, linkforge-api, 900. Nonblank identifiers and 60–3600 seconds. |
| REDIS_HOST, REDIS_PORT, REDIS_DATABASE, REDIS_PASSWORD | localhost, 6379, 0, no authentication. Nonblank host, port 1–65535, nonnegative database. Password is sensitive. |
| REDIS_CONNECT_TIMEOUT, REDIS_TIMEOUT | 200ms each, connection and command separately, 1ms–2s. |
| REDIS_CACHE_ENABLED, REDIS_CACHE_TTL_SECONDS | false, 300 seconds (1–3600). |
| RATE_LIMIT_ENABLED, RATE_LIMIT_WINDOW_SECONDS | false, 60 seconds (1–86400). |
| RATE_LIMIT_REGISTER_MAX_REQUESTS, RATE_LIMIT_LOGIN_MAX_REQUESTS | 5 each. All request limits are 1–1,000,000. |
| RATE_LIMIT_CREATE_MAX_REQUESTS, RATE_LIMIT_DELETE_MAX_REQUESTS | 20 each. |
| RATE_LIMIT_DETAILS_MAX_REQUESTS, RATE_LIMIT_LIST_MAX_REQUESTS | 60 each. |
| RATE_LIMIT_REDIRECT_MAX_REQUESTS, RATE_LIMIT_ANALYTICS_MAX_REQUESTS | 120 and 30. |
| ANALYTICS_ENABLED, ANALYTICS_MAX_RANGE_DAYS | false, 90 days (1–366). Recording is independent of historical reads. |
| ANALYTICS_ASYNC_CORE_POOL_SIZE, ANALYTICS_ASYNC_MAX_POOL_SIZE, ANALYTICS_ASYNC_QUEUE_CAPACITY | 2, 4, 1000. Core and maximum 1–16, maximum at least core, queue 1–10000. |
| API_DOCS_ENABLED | false. Controls Swagger UI and OpenAPI. |
| LOGGING_LEVEL_COM_LINKFORGE_ANALYTICS, LOGGING_LEVEL_COM_LINKFORGE_CACHE, LOGGING_LEVEL_COM_LINKFORGE_SERVICE | Spring Boot package logging, normally INFO. DEBUG only for local diagnostics. |

## Isolation and troubleshooting

- Run `.\scripts\test-run-local.ps1` with JDK 21 or 25. It uses temporary fixtures and a wrapper double. For the Java suites, open a clean test terminal. Set no development secrets. CI runs Maven directly and generates its own TEST_JWT_SECRET_BASE64. Tests can also generate their own key.
- Leave TEST_DB_URL, TEST_DB_USERNAME and TEST_DB_PASSWORD **unset** for Docker/Testcontainers or supply all three for a dedicated linkforge_test_db with a separate role. Use a single-host PostgreSQL JDBC URL without options. Never point these at development. TEST_REDIS_PORT must identify a separate disposable loopback Redis for the integration suites. The launcher ignores even a test port listed in the file. Confirm the port mapping before running the following commands. See README for container setup.

```powershell
.\mvnw.cmd -B clean verify
$env:TEST_REDIS_PORT = '6380'
.\mvnw.cmd -B "-Dtest=RedisRedirectIT" test
.\mvnw.cmd -B "-Dtest=RateLimitIT" test
.\mvnw.cmd -B "-Dtest=AnalyticsIT,AnalyticsFallbackIT,ClickWorkerIT" test
.\mvnw.cmd -B "-Dtest=OpenApiIT" test
```

- If startup fails, check the exact filename (no .txt), working directory, line number and Java version. Use `Test-Path Env:DB_PASSWORD` to check presence without printing it. Remove stale overrides by name in the current shell only. Follow your organization's execution policy. Do not change machine policy. Avoid verbose Maven debug output and environment dumps. Launcher redaction is a precaution, not a guarantee against arbitrary logging.
- Database errors require checking the selected instance, database name and role. Redis limiter outages can produce 503 on registration, login and creation even when health works. Verify Redis separately. Check API_DOCS_ENABLED and inherited overrides if Swagger is unexpectedly unavailable.

## V2 production preparation checklist

- [ ] Provision a dedicated least-privilege PostgreSQL application role. Separate migration privileges where possible.
- [ ] Separate development, test, CI and production credentials. Use a secret manager, documented rotation and a JWT cutover plan.
- [ ] Protect CI/CD secrets and mask logs. Keep private files and values out of GitHub, artifacts and build output.
- [ ] Exclude .env variants from Docker build contexts and images. Inject runtime secrets securely. Avoid Dockerfile ARG or ENV secrets.
- [ ] Require HTTPS, restrict proxy trust and isolate Redis with authentication and network controls.
- [ ] Keep Swagger disabled by default. Review logging at INFO or stricter and check for sensitive output.
- [ ] Review production rate limiting, dependency availability and cache deployment limits separately. Never launch production with the development script.
