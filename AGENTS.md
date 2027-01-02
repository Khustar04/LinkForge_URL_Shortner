# LinkForge engineering instructions

- Keep private frontend documentation in `docs/Frontend/phase-NN/` and raw evidence in its `evidence/` subdirectory. Reference shared Phase 1 artifacts and keep backend verification separate. Reserve root `frontend/` for application source.

- Keep Maven release 21 and verify builds, tests and runtime on JDK 21 and 25. Keep Spring Boot 4.1.3, Maven 3.9.15, and Maven Wrapper 3.3.4 unless the task calls for an upgrade.
- Follow the existing `com.linkforge` packages and Java naming conventions. Name classes and records in PascalCase and methods and fields in camelCase. Use constructor injection for application components.
- Keep HTTP mapping in controllers, business logic in services, and persistence in repositories. Use DTOs at the API boundary.
- Keep each short-code insertion in a fresh `REQUIRES_NEW` transaction. Retry only the PostgreSQL unique violation for `urls_short_code_key`, with at most five attempts.
- Keep applied Flyway migrations immutable. Make future schema changes in new versioned migrations and keep Hibernate in validation mode.
- Read application credentials from `DB_*`. Keep real secrets out of source, artifacts, logs, shared IDE configurations, and CI. Commit only safe examples.
- Configure JWT signing through `JWT_SECRET_BASE64`. Keep access tokens and keys out of logs and test reports. Use generated test keys and keep Spring Security's built-in bearer verification in place.
- Preserve the explicit public route list and deny new controllers by default. When changing route authorization, test the V1 MVC error responses and verify authentication with real signed tokens.
- Use a disposable Testcontainers PostgreSQL instance or the dedicated `linkforge_test_db` and separate `TEST_DB_*` credentials for integration tests. Keep unit and MVC tests database-free. Scope cleanup to rows created by the current test.
- Preserve existing assertions and cover behavioral regressions where needed. Run the full Maven Wrapper `clean verify` with Java 21 and 25 before moving to the next phase. Report actual test results and any checks that remain pending.
- Avoid unnecessary dependencies and unrelated changes. Do not run destructive operations or create Git commits, tags, releases, or pushes without explicit permission.
- Work one version at a time. Keep V1 stable when approved V2 work begins, preserve its contract, and wait for explicit instructions before starting V2.

## Frontend visual verification and phase acceptance

- Inspect the approved original reference before implementing each production screen. After implementation, capture browser screenshots and compare them with that reference at 320, 390, 768, 1280 and 1440px in both light and dark themes.
- Verify relevant loading, empty, success, error, focus and interaction states. Correct visual defects before accepting a screen. Keep screenshots in approved Git-ignored evidence or test-output directories.
- Use native CSS animations and transitions, respect reduced motion and obtain explicit authorization before adding an animation library. Never fabricate production data or unsupported functionality.
- Automated tests alone cannot establish visual acceptance. Never claim pixel-perfect fidelity without evidence, silently skip tests or weaken acceptance criteria.
- Do not mark a phase PASS while mandatory work or verification remains unresolved. Stop and report external blockers. Resolve every PARTIAL phase and obtain project-owner approval before starting a new implementation phase.
