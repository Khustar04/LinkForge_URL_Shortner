# Running LinkForge with Docker Compose

The [Compose stack](../compose.yaml) runs one Spring Boot application, PostgreSQL and Redis on a project-scoped bridge network. It is a local deployment model. There is no public ingress, TLS terminator, replica management, failover or automated backup service.

Use a current Docker Desktop with Linux containers or Docker Engine with BuildKit and Compose v2.24+ (including Compose v5). Check `docker version` and `docker compose version`. The initial build needs access to Docker Hub and Maven Central. Only the automated smoke test requires Node.js 22+.

## First-time credential setup

Start in the cloned repository root. These PowerShell commands create a **new**, Git-ignored file and refuse to replace an existing one. They generate independent random credentials without printing them. Keep this file private and backed up securely. Never use an existing host password or signing key.

```powershell
& {
    $path = Join-Path (Get-Location) '.env.compose'
    if (Test-Path -LiteralPath $path) { throw 'Keep your existing .env.compose' }
    git check-ignore -q -- .env.compose
    if ($LASTEXITCODE -ne 0) { throw 'Check Git ignore rules first' }
    $lines = [IO.File]::ReadAllLines((Resolve-Path .env.compose.example).Path)
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $bytes = New-Object byte[] 48
    try {
        foreach ($key in 'LF_POSTGRES_PASSWORD','LF_DB_PASSWORD','LF_JWT_SECRET_BASE64') {
            $i = [Array]::IndexOf($lines, $key + '=')
            if ($i -lt 0) { throw 'Unexpected template format' }
            $rng.GetBytes($bytes)
            $lines[$i] = $key + '=' + [Convert]::ToBase64String($bytes)
        }
        [IO.File]::WriteAllLines($path, $lines, [Text.UTF8Encoding]::new($false))
    } finally {
        $rng.Dispose()
        [Array]::Clear($bytes, 0, $bytes.Length)
    }
}
```

In each PowerShell session, select the Compose file of environment values before using Compose. The [Compose interpolation rules](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/) give explicit shell values precedence. Clear stale LF_* overrides first. The existing host .env and the Windows launcher are independent. Keep Compose names out of that launcher.

```powershell
$env:COMPOSE_ENV_FILES = (Resolve-Path .env.compose).Path
docker compose config --quiet
docker compose up -d --build
docker compose ps
```

Alternatively use `docker compose --env-file .env.compose up -d --build --wait --wait-timeout 150`. Repeat the same file option for all subsequent commands if COMPOSE_ENV_FILES is unset. Avoid printing the resolved configuration or inspecting container environments. Remove the session selector with `Remove-Item Env:COMPOSE_ENV_FILES` when finished.

Wait for healthy services, then check [health](http://127.0.0.1:8080/api/v1/health). For a port conflict change LF_PORT to a free port such as 18080. Rerun `docker compose up -d` after changes. A restart alone keeps the previous environment.

## Environment and boundaries

| Compose setting | Runtime meaning |
|---|---|
| LF_POSTGRES_PASSWORD | Required bootstrap password, supplied only to PostgreSQL. |
| LF_DB_NAME, LF_DB_USER | Default linkforge_compose and linkforge_app. Choose simple lowercase identifiers on first initialization. |
| LF_DB_PASSWORD | Required application role password, used by the initializer, database readiness probe and app. |
| LF_JWT_SECRET_BASE64 | Required application signing key, at least 32 random decoded bytes. Replacing it invalidates existing tokens. |
| LF_PORT | Host loopback HTTP port, default 8080. APP_BASE_URL uses the same port and 127.0.0.1. |
| LF_CACHE_ENABLED, LF_RATE_LIMIT_ENABLED, LF_ANALYTICS_ENABLED | Independently default true. Map to REDIS_CACHE_ENABLED, RATE_LIMIT_ENABLED and ANALYTICS_ENABLED. |
| LF_API_DOCS_ENABLED | Defaults false. Set true locally for Swagger at /swagger-ui/index.html and JSON at /v3/api-docs. |

Only explicitly mapped settings reach each service. The application binds container port 8080 on all container interfaces. The host publishes only its loopback HTTP port. Other containers on the network can reach service ports directly. PostgreSQL uses postgres:5432 and Redis uses redis:6379. Using localhost inside the application would address that container itself. Use separate Compose project names and LF_PORT values for independent stacks. Never attach untrusted containers to this network.

## Build and startup

The [Dockerfile](../Dockerfile) pins Eclipse Temurin 21 Jammy JDK and JRE images by index digest. The builder normalizes wrapper line endings, runs Maven 3.9.15 via the project wrapper, validates the POM before copying sources and caches Maven downloads with BuildKit. The Java release target remains 21. Assembly skips tests. CI requires the independent Maven and Windows matrices before the container job. A local image build alone provides no regression assurance.

The runtime receives only the executable JAR from the builder. Java runs directly as PID 1 with UID/GID 10001. Compose drops Linux capabilities, prohibits privilege escalation and provides a read-only root with a bounded temporary filesystem. There is no application bind mount or Docker socket. The build allowlist excludes test sources, private files, Git, local build output and all documentation.

[Compose startup ordering](https://docs.docker.com/compose/how-tos/startup-order/) waits for an authenticated SQL query and Redis PONG. The application probe uses the JRE image's curl and the existing public HTTP health route. HTTP 200 proves the application can answer that request. It does **not** test the database, cache, quotas or worker. Services use on-failure with three restart retries. Health failures alone do not restart a running process. The app has 45 seconds to stop, including the worker's five-second shutdown wait. Queued events can still be lost.

## Storage and lifecycle

The [PostgreSQL 18 image](https://github.com/docker-library/docs/blob/master/postgres/README.md) uses a versioned data directory under /var/lib/postgresql/18. The pgdata named volume mounts its parent /var/lib/postgresql. The [initializer](../docker/init.sql) runs only for an empty cluster. It creates a non-superuser login with schema creation rights for Flyway V1–V5. Hibernate validates the schema. Separate migration and runtime privileges before production use.

Changing the bootstrap variables cannot rename an existing database or update an existing role password. Reuse the same project name and credentials. For rotation, coordinate an authorized database change, update the private file and recreate the app. Back up and test restores before upgrades. Never discard a populated volume to fix a login error.

Redis uses temporary storage with snapshots and AOF disabled. Cache entries can be reconstructed. Quotas survive application restarts while Redis retains counters, but Redis restarts and eviction can reset them. Redis is unauthenticated on this isolated local network. Production requires authentication, restricted connectivity and explicit persistence and failure policies.

| Command | Effect |
|---|---|
| `docker compose stop` | Stops containers while retaining their definitions and PostgreSQL volume. |
| `docker compose start` | Starts existing containers with their original settings. |
| `docker compose restart app` | Restarts Java, creating a new redirect-cache generation. |
| `docker compose up -d --build` | Rebuilds and reconciles changed services, retaining the database volume. |
| `docker compose down` | Removes project containers and network. Named PostgreSQL storage survives. |
| `docker compose down -v` | **Deletes project volumes and database records. Only for disposable projects you own.** |

## Diagnostics and verification

- Start with `docker compose ps`, `docker compose exec redis redis-cli PING` and `docker compose logs --tail 50 app` in a private terminal. Review logs before sharing. Avoid printing environment variables, database URLs or tokens.
- On a failed startup check port conflicts, the selected file, volume history and credentials. If a build fails, verify Docker Hub and Maven Central connectivity and available disk space.
- Redis failure closes registration, login and creation. Reads and owner deletion continue under existing authorization. Limiter recovery can occur independently. After Redis recovers, restart the app to exit cache bypass.
- During a database outage a trusted warm entry can still redirect. Database-dependent requests may wait for a connection timeout. Analytics persistence can fail. Investigate the dependency even when HTTP health is green.
- Run `node scripts/verify-compose.mjs` from the root. The verifier uses a random project, loopback port, independent secrets and disposable volumes. It builds, checks both documentation modes, exercises real APIs, recreates services, stops dependencies separately and tears down its own project. The printed project ID identifies resources if a machine crash interrupts cleanup. Never substitute your normal project name.
- Keep one application process. JVM-local stripes and process generations do not coordinate invalidation across replicas. For external deployment add HTTPS, managed secrets, backup and recovery procedures, operational monitoring, capacity testing and a reviewed cache consistency model. Docker administrators can inspect runtime environment values.

## Image security review

On 29 December 2026, the local build used the Spring Boot 4.1.3 parent property `tomcat.version` to align core, EL and WebSocket at 11.0.30. This includes the [Apache fix for CVE-2026-118028](https://tomcat.apache.org/security-11.html). Compose uses `redis:8@sha256:1a83f8503a70bf0197c8a1dbf96a12ade5954714e9170955cc6e9159431b7a71` with Redis 8.12.2 on Debian Trixie. The rebuilt image removed Scout matches for CVE-2026-150246 and CVE-2026-135901.

Trivy scanned the final application image offline. Docker Scout still flags the Go runtime bundled in PostgreSQL's gosu helper and Debian Perl packages in Redis. Package matches alone do not establish which code runs. Keep the services private, monitor upstream rebuilds and review residual findings before production use. Local regression and Compose checks passed. See [hosted CI for develop/v2](https://github.com/Khustar04/LinkForge_URL_Shortner/actions/workflows/ci.yml?query=branch%3Adevelop%2Fv2) for commit-specific results.

The project owner accepted the remaining findings only for isolated development, frontend integration, localhost demonstrations and source publication. PostgreSQL had 4 critical and 33 high scanner matches, Redis had 2 critical and 1 high. Review compatible upstream rebuilds and reassess exposure before any public deployment. Production use remains unapproved.
