# Phase 8 manual verification

Use only a disposable local database and a Redis container dedicated to this run. Report your observations separately from the expected results below. Do not reuse development keys, accounts or production destinations.

## Prepare a Windows session

From the project directory, use a new PowerShell window. The following example uses loopback ports 55438, 56388 and 8080. Check that the names and ports are free. Stop on any error. If a container already exists, choose fresh names throughout. Do not attach to an existing instance. Keep the shell private.

```powershell
$env:JAVA_HOME = "$HOME\.jdks\jbr-21.0.11"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
docker version
docker ps -a --format '{{.Names}}'
$env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString('N')
docker run -d --name lf8-check-pg -p 127.0.0.1:55438:5432 -e POSTGRES_PASSWORD -e POSTGRES_DB=linkforge_manual postgres:18.7-alpine
docker run -d --name lf8-check-cache -p 127.0.0.1:56388:6379 redis@sha256:e490f9a6ba3361161b216cfd6f2fc4126c6e41d63b4c3611fb36dd3f14757030
docker exec lf8-check-pg pg_isready -U postgres -d linkforge_manual
docker exec lf8-check-cache redis-cli PING
$env:DB_URL = 'jdbc:postgresql://127.0.0.1:55438/linkforge_manual'
$env:DB_USERNAME = 'postgres'
$env:DB_PASSWORD = $env:POSTGRES_PASSWORD
$key = New-Object byte[] 48
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($key)
$env:JWT_SECRET_BASE64 = [Convert]::ToBase64String($key)
$env:REDIS_HOST = '127.0.0.1'
$env:REDIS_PORT = '56388'
$env:REDIS_CACHE_ENABLED = 'true'
$env:RATE_LIMIT_ENABLED = 'true'
$env:ANALYTICS_ENABLED = 'true'
$env:RATE_LIMIT_ANALYTICS_MAX_REQUESTS = '30'
java -jar target/linkforge-1.0.0.jar --server.address=127.0.0.1 --logging.level.com.linkforge.analytics=DEBUG --logging.level.com.linkforge.service.UrlService=DEBUG
```

Use the packaged JAR from clean verify. Wait for PostgreSQL readiness, PONG and application startup. To inspect the database use DBeaver on localhost port 55438, database linkforge_manual, role postgres and the temporary password. For a manually chosen password use a local secure prompt instead of the generated POSTGRES_PASSWORD above. Alternatively use the following local console in another terminal without printing credentials.

```powershell
docker exec -it lf8-check-pg psql -U postgres -d linkforge_manual
docker exec lf8-check-cache redis-cli --scan --pattern 'linkforge:ratelimit:v1:analytics:*'
docker exec lf8-check-cache redis-cli PTTL linkforge:redirect:v2:Study-8
```

Use the following read-only SQL in DBeaver or psql. Replace Study-8 with the exact alias under test. Q2 uses count(e.id) so a link with no events reports zero. Q3 shows only the normalized categories. Do not export visitor-level data.

```sql
-- Q1
SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;
SELECT column_name, data_type FROM information_schema.columns
WHERE table_schema='public' AND table_name='click_events' ORDER BY ordinal_position;
SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND tablename='click_events';
-- Q2
SELECT u.short_code, u.expires_at, u.deleted_at, count(e.id) AS clicks, max(e.clicked_at) AS latest
FROM urls u LEFT JOIN click_events e ON u.id=e.url_id
WHERE u.short_code='Study-8' GROUP BY u.id;
-- Q3
SELECT (e.clicked_at AT TIME ZONE 'UTC')::date AS day, e.referrer_domain,
       e.browser, e.operating_system, e.device_type, count(*) AS clicks
FROM click_events e JOIN urls u ON u.id=e.url_id
WHERE u.short_code='Study-8' GROUP BY 1,2,3,4,5 ORDER BY 1,2,3,4,5;
```

## Postman conventions

Disable automatic redirect following at the request level. Set local variables `base=http://127.0.0.1:8080`, `code=Study-8`, `report={{base}}/api/v1/urls/{{code}}/analytics`. If nested variables are disabled, paste the full report URL. Use two new addresses and two generated passwords of 20–40 ASCII characters in private local variables. Do not sync credentials, export tokens or log response bodies. A and B below mean Authorization Bearer with the corresponding private access token. Public requests use No Auth. POSTs use Content-Type application/json. GET, HEAD and DELETE use no body. Unless stated otherwise every step requires the running fixture and the previous steps. If a token expires, log in again. Wait out unrelated quotas according to Retry-After.

**Polling rule.** After each successful redirect, refresh Q2 or GET {{report}} as A every 500 ms for up to five seconds. Stop at the expected count. Use SQL if approaching the API budget. The worker may commit after the first read. A persistent mismatch, unexpected header, wrong status or new loss counter fails the corresponding experiment. Check the privacy-safe debug totals and avoid repeated redirects while polling.

### 1. Upgrade and create isolated accounts

1. Run Q1. Expect five successful migrations and seven event columns, including the URL key and timestamp. Check the composite index. An empty database starts with no events. This verifies Flyway ordering and field minimization.
2. For each user POST `{{base}}/api/v1/auth/register` with `{"name":"Account A","email":"{{emailA}}","password":"{{passwordA}}"}`. Replace A with B for the second user. Expect 201. POST `{{base}}/api/v1/auth/login` with `{"email":"{{emailA}}","password":"{{passwordA}}"}` for each account. Expect 200. Keep each accessToken in a separate private local variable.
3. POST `{{base}}/api/v1/urls` as A with `{"originalUrl":"https://example.test/event","customAlias":"Study-8"}`. Expect 201. GET `{{report}}` as A. Expect 200 with four zero counts and null lastClickedAt. Confirm Q2 shows zero. Creation establishes ownership and the aggregate query handles an empty set without inventing clicks.

### 2. Cold and warm redirects

1. GET `{{base}}/Study-8` publicly with Referer `https://Blog.Example.test/article?private=example` and User-Agent `Mozilla/5.0 (Linux Android Mobile) Chrome/120.0`. Disable any duplicate automatic User-Agent. Expect 302, exact Location https://example.test/event, Cache-Control no-store and an empty body. Poll to one.
2. Check PTTL above immediately. Expect a positive value no higher than 300000 with the default TTL. Repeat the same GET before expiry. Poll to two. Expect one PostgreSQL redirect lookup and a cache hit in the service logs. Q3 should show blog.example.test, Chrome, Android, Mobile and two clicks. Paths, queries and raw headers must be absent. This proves both resolution paths supply the same immutable URL ID.
3. Send the same public GET with Referer `https://127.0.0.1/path` and User-Agent `unclassified`. Poll to three. Q3 should show Unknown labels for the extra event. This checks literal-IP rejection and safe classification.

### 3. Exclusions and access control

1. Record Q2. GET `{{base}}/api/v1/urls/Study-8` as A (200), GET `{{base}}/missing-8` publicly (404 on a fresh fixture), then HEAD `{{base}}/Study-8` without a token. The existing public permission is GET only, so an anonymous HEAD can receive 401. No extra event is allowed. Check Q2 after the worker drains.
2. GET `{{report}}` anonymously and with an invalid Bearer token (401), as B with `?ownerId=1` (404), and as A with Study-8 changed to study-8 (404). Repeat as A with the exact code (200). Verify Q2 remains three. This checks JWT verification, exact owner filtering and the absence of report-generated clicks.

### 4. Calendar windows and dimensions

1. Set local variables today and yesterday to current and previous UTC dates (YYYY-MM-DD). GET `{{report}}/daily?from={{yesterday}}&to={{today}}` as A. Expect two ascending dates with counts 0 and 3 if all requests were today. Compare Q3 when crossing UTC midnight. GET the same route without parameters for seven dates. The database groups by UTC day and Java fills gaps.
2. As A append each of `/referrers`, `/devices`, `/browsers`, `/os` to {{report}} with the same query. Expect 200, totalClicks 3 and items matching Q3. Sum item clicks and otherClicks to check the total. This tests stable grouping and how omitted labels are accounted for.
3. GET `{{report}}/daily` as A with each query `?from=bad`, `?from=2020-02-02&to=2020-02-01`, `?from=2020-01-01&to=2020-04-01`, `?to=9999-01-01`. Expect 400 INVALID_DATE_RANGE with a path-only instance. Confirm Q2 is unchanged. The bounds prevent excessive result construction.

### 5. Shared report quota and independent redirect budget

1. Stop only the test app with Ctrl+C. Set `$env:RATE_LIMIT_ANALYTICS_MAX_REQUESTS='2'` and `$env:RATE_LIMIT_REDIRECT_MAX_REQUESTS='1'`. Wait for previous counters to expire using SCAN and PTTL on the returned keys, then restart the same JAR command. An application restart does not clear quotas.
2. Within 60 seconds GET {{report}} and {{report}}/daily as A. Both should return 200. GET {{report}}/os?from={{today}} as A (429 RATE_LIMIT_EXCEEDED, positive Retry-After). GET {{report}} as B (404). The account quota spans report names and still respects ownership. Check the analytics key using SCAN above and `docker exec lf8-check-cache redis-cli PTTL '<exact-key>'`. Expect a finite window.
3. GET `{{base}}/Study-8` twice publicly. Expect 302 then 429 without Location. Q2 increases by one only. The limiter blocks the second request before resolution. Restore both limits to 30 and 120 respectively, restart and wait for the window to end.

### 6. Expiration and deletion

1. Create a second link as in step 1 using alias Timed-8 and add `"expiresAt":"{{future}}"` with a UTC timestamp about two minutes ahead. GET `{{base}}/Timed-8` publicly before expiry. Poll Q2 for Timed-8 to one. After the deadline repeat it (410 URL_EXPIRED). GET `{{base}}/api/v1/urls/Timed-8/analytics` as A (200, one click). Expiration stops new redirects while keeping history visible.
2. DELETE `{{base}}/api/v1/urls/Timed-8` as A (204). Repeat the public GET (410 URL_DELETED) and the owner report (404). Q2 must still show one click and a deletion timestamp. This checks soft deletion and the non-cascading foreign key.

### 7. Redis outage and disabled recording

1. Check Q2 for Study-8. Stop only the disposable Redis with `docker stop lf8-check-cache`. GET `{{base}}/Study-8` publicly (302). Poll Q2 for exactly one additional click. GET {{report}} as A (200) and B (404). Quota failure permits the read to reach normal authorization. Redirects fall back to PostgreSQL.
2. Run `docker start lf8-check-cache`, check PONG, and repeat the owner report. Expect 200 within quota. The cache remains bypassed until restart because earlier invalidation might have failed. The limiter can recover separately.
3. Stop the test app, set `$env:ANALYTICS_ENABLED='false'` and restart. Publicly GET Study-8 (302), then GET {{report}} as A (200 with the prior total). Q2 must stay unchanged. This checks historical access without an event producer.

### 8. Failure isolation and cleanup

Run the ClickWorkerIT and AnalyticsTests commands below using Java 21. These are automated substitutes for breaking database access or flooding the API. They require no HTTP headers, bodies, Redis writes or database modifications. The worker fixture blocks a transaction on another thread, then fails it. The pool test fills one queue slot, rejects an extra task and drains accepted work. Passing tests demonstrate asynchronous isolation, observable loss and shutdown handling. They cannot prove durability.

```powershell
.\mvnw.cmd -B "-Dtest=ClickWorkerIT,AnalyticsTests" test
```

Stop the fixture app and disconnect DBeaver. Only if you created these containers for this guide, stop and remove them and their disposable anonymous volumes. Close the test shell and clear private Postman values.

```powershell
docker stop lf8-check-cache lf8-check-pg
docker rm -v lf8-check-cache lf8-check-pg
```

## Copyable checklist

- [ ] Fresh V5 schema and index verified
- [ ] Two accounts and zero-count owner report
- [ ] Exact 302, cold lookup, warm hit and two events
- [ ] Domain-only storage and Unknown fallback
- [ ] Missing, HEAD and private requests excluded
- [ ] Missing or invalid token 401 and foreign or wrong-case 404
- [ ] UTC summary, daily gaps and all four breakdowns
- [ ] Malformed, reversed, excessive and future dates rejected
- [ ] Shared analytics quota, separate accounts and blocked redirects
- [ ] Expired history visible and deleted history retained privately in PostgreSQL
- [ ] Redis outage, owner protection and safe recovery
- [ ] Disabled recording preserves historical reads
- [ ] Worker failure, queue rejection and drain tests
- [ ] Only temporary resources removed

## Interview practice

1. **What counts as a click?** One successful public GET resolved to 302. The browser might never reach the destination.
2. **Why record events instead of incrementing a URL field?** Separate events support dates and dimensions without updating the same URL row on every redirect.
3. **Why capture time before submitting work?** Queue delays could otherwise move a click into another UTC day.
4. **Why use an MVC completion interceptor?** It can see the final response status and ignore failed calls, other methods and repeated dispatches.
5. **Why consume the request marker?** A second completion callback should find no eligible event.
6. **What is a Spring proxy?** A wrapper that intercepts calls to a bean. Here it dispatches the writer method to the configured executor.
7. **Why separate the writer bean?** A direct call inside the same object can skip the proxy and run on the redirect thread.
8. **Why use immutable worker input?** Servlet objects can be recycled and managed entities belong to their original persistence context. Small immutable values travel safely.
9. **Why give workers their own transaction?** Transactions belong to threads. A worker needs a separate commit or rollback boundary.
10. **What does eventual consistency mean here?** A report can briefly miss a click while the insert waits for a worker or commit.
11. **Why bound the queue?** A database slowdown must not cause unlimited memory growth. Excess events can be dropped and counted.
12. **Why avoid CallerRunsPolicy?** It could force the redirect thread to perform the blocked database write.
13. **Can a successful redirect lose its event?** Yes. Rejection, a crash or an insert failure can lose it. There is no durable replay.
14. **What does the Redis URL ID solve?** A hit can reference the correct row without asking PostgreSQL to resolve the code again.
15. **Why version the cache?** An old entry lacks the ID. A fresh namespace makes the first lookup miss safely.
16. **What prevents cross-account reads?** A verified JWT identifies the account and a database predicate requires that owner, the exact code and an undeleted row.
17. **Why use an exclusive end timestamp?** Midnight after the final day covers every supported timestamp precision without guessing the last fraction of a second.
18. **How does the composite index help?** PostgreSQL can narrow the scan to one URL and then a time interval within it.
19. **How do top-50 results reconcile?** A window sum counts all groups before limiting. Subtracting displayed counts gives otherClicks.
20. **Why keep the analytics quota separate?** Reading several reports should not spend the owner's creation or deletion budget. All dimensions share a budget so changing the report cannot reset it.
21. **Are domains anonymous?** No. A subdomain might identify someone, and client headers can be forged. Limit access and plan retention.
22. **Why preserve history after deletion?** The URL row still exists and its code remains reserved. The owner query hides its reports while the foreign key preserves historical integrity.
