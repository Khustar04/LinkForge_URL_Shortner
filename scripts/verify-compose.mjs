// Node 22+ and Docker Compose. No npm dependencies or developer env files.
import { spawnSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { createServer } from 'node:net';
import { once } from 'node:events';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const project = 'lfcheck-' + randomBytes(10).toString('hex');
const root = fileURLToPath(new URL('../', import.meta.url));
const env = { ...process.env };
for (const name of Object.keys(env)) {
  if (/^(LF_|COMPOSE_)/i.test(name)) delete env[name];
}
env.COMPOSE_DISABLE_ENV_FILE = '1';
const secrets = ['LF_POSTGRES_PASSWORD', 'LF_DB_PASSWORD', 'LF_JWT_SECRET_BASE64'];
for (const name of secrets) env[name] = randomBytes(48).toString('base64');
const listener = createServer().listen(0, '127.0.0.1');
await once(listener, 'listening');
env.LF_PORT = String(listener.address().port);
listener.close();
await once(listener, 'close');
const base = 'http://127.0.0.1:' + env.LF_PORT;
const destination = 'https://example.org/guide?q=compose';
let checks = 0;
let phase = 'configuration';

function check(ok, label) {
  if (!ok) throw new Error('Check failed: ' + label);
  console.log('PASS', ++checks, label);
}

// Never forward Compose diagnostics, environment dumps or HTTP bodies to CI.
function docker(...args) {
  const result = spawnSync('docker', args, {
    cwd: root, env, encoding: 'utf8', timeout: args.includes('build') ? 900000 : 210000,
    maxBuffer: 16 * 1024 * 1024
  });
  if (result.status !== 0) {
    const reason = result.error?.code || 'exit ' + result.status;
    throw new Error('Docker failed: ' + phase + ' (' + reason + ')');
  }
  return result.stdout.trim();
}
const compose = (...args) => docker('compose', '-p', project, '-f', 'compose.yaml', ...args);
const exec = (service, ...args) => compose('exec', '-T', service, ...args);
const sql = query => exec('postgres', 'psql', '-XAt', '-U', 'postgres', '-d', 'linkforge_compose', '-c', query);
const redis = (...args) => exec('redis', 'redis-cli', '--raw', ...args);
const ttl = code => Number(redis('PTTL', 'linkforge:redirect:v2:' + code));
const up = (...args) => compose('up', '-d', '--wait', '--wait-timeout', '150', '--no-build', ...args);
const id = service => compose('ps', '-q', service);
const inspect = service => JSON.parse(docker('inspect', id(service)))[0];

async function until(label, fn, seconds = 30) {
  const deadline = Date.now() + seconds * 1000;
  do {
    if (await fn()) return check(true, label);
    await delay(350);
  } while (Date.now() < deadline);
  check(false, label);
}
async function request(path, { token, body, method = body ? 'POST' : 'GET' } = {}) {
  // Synchronous Docker calls can delay socket close events across app replacement.
  const headers = { Connection: 'close' };
  if (token) headers.Authorization = 'Bearer ' + token;
  if (body) headers['Content-Type'] = 'application/json';
  const response = await fetch(base + path, {
    method, headers, redirect: 'manual', signal: AbortSignal.timeout(48000),
    body: body && JSON.stringify(body)
  });
  const text = await response.text();
  const data = response.headers.get('content-type')?.includes('json') ? JSON.parse(text) : {};
  return { status: response.status, headers: response.headers, text, data };
}
async function expect(path, status, options = {}, error) {
  const r = await request(path, options);
  const label = (options.method || (options.body ? 'POST' : 'GET')) + ' ' + path + ' ' + r.status;
  check(r.status === status && (!error || (r.data.errorCode === error &&
    r.headers.get('content-type')?.startsWith('application/problem+json'))), label + (error ? ' ' + error : ''));
  return r;
}
const health = '/api/v1/health', me = '/api/v1/auth/me', urls = '/api/v1/urls';
const login = '/api/v1/auth/login', register = '/api/v1/auth/register', docs = '/v3/api-docs';
const password = randomBytes(24).toString('hex');
const credentials = name => ({ email: name.toLowerCase() + '@example.test', password });
async function account(name) {
  await expect(register, 201, { body: { ...credentials(name), name } });
  const r = await expect(login, 200, { body: credentials(name) });
  const token = r.data.accessToken;
  const profile = await expect(me, 200, { token });
  check(profile.data.email === credentials(name).email, 'current account');
  return token;
}
const link = customAlias => ({ originalUrl: destination, customAlias });
async function redirect(code) {
  const r = await expect('/' + code, 302);
  check(r.headers.get('location') === destination && r.headers.get('cache-control') === 'no-store'
    && !r.text, 'exact uncached redirect');
}
async function gone(code) {
  const r = await expect('/' + code, 410, {}, 'URL_DELETED');
  check(!r.headers.has('location'), 'no location on deleted link');
}
async function run() {
  compose('config', '--quiet');
  phase = 'image build';
  console.log('Building isolated project', project);
  compose('build', 'app');
  phase = 'initial startup';
  up();
  const app = inspect('app');
  for (const service of ['app', 'postgres', 'redis']) {
    const c = inspect(service);
    check(c.State.Health.Status === 'healthy', service + ' healthy');
    if (service !== 'app') check(!Object.values(c.NetworkSettings.Ports).some(Boolean), service + ' private');
  }
  check(exec('app', 'id', '-u') === '10001' && exec('app', 'cat', '/proc/1/comm') === 'java',
    'non-root Java PID 1');
  check(app.HostConfig.ReadonlyRootfs && !app.HostConfig.Privileged &&
    app.HostConfig.CapDrop.includes('ALL') && !app.Mounts.some(m => m.Type === 'bind') &&
    app.HostConfig.SecurityOpt.some(s => s.includes('no-new-privileges')), 'app restrictions');
  const image = docker('image', 'inspect', app.Image);
  const history = docker('history', '--no-trunc', app.Image);
  check(!secrets.some(k => image.includes(env[k]) || history.includes(env[k])), 'no runtime secrets in image or history');
  console.log('Image bytes', JSON.parse(image)[0].Size);
  check(sql("SELECT string_agg(version, ',' ORDER BY installed_rank) FROM flyway_schema_history WHERE success") === '1,2,3,4,5,6,7', 'Flyway V1 to V7');
  check(sql("SELECT rolsuper FROM pg_roles WHERE rolname='linkforge_app'") === 'f', 'non-superuser database role');
  check(sql('SHOW data_directory').startsWith('/var/lib/postgresql/18/'), 'PostgreSQL 18 volume layout');
  const pgVolume = inspect('postgres').Mounts.find(m => m.Destination === '/var/lib/postgresql').Name;
  await expect(health, 200);
  for (const path of ['/swagger-ui.html', '/swagger-ui/index.html', docs, docs + '.yaml', docs + '/swagger-config']) {
    await expect(path, 404);
  }
  await expect(me, 401);
  phase = 'business workflows';
  const token = await account('Owner'), other = await account('Reader');
  for (let i = 0; i < 3; i++) await expect(login, 400, { body: {} });
  const limited = await expect(login, 429, { body: {} }, 'RATE_LIMIT_EXCEEDED');
  check(Number(limited.headers.get('retry-after')) > 0, 'positive Retry-After');
  for (const code of ['Warm', 'Remove', 'Fallback']) {
    const r = await expect(urls, 201, { token, body: link(code) });
    check(r.data.shortUrl === base + '/' + code, 'external host port');
  }
  await expect(urls + '/Warm', 404, { token: other });
  await expect(urls + '/Warm', 404, { token: other, method: 'DELETE' });
  await redirect('Warm');
  check(ttl('Warm') > 0 && ttl('Warm') <= 300000, 'finite cache TTL');
  const report = urls + '/Warm/analytics';
  await until('click visible', async () => (await request(report, { token })).data.totalClicks === 1);
  await redirect('Remove');
  await expect(urls + '/Remove', 204, { token, method: 'DELETE' });
  check(ttl('Remove') === -2, 'post-commit invalidation');
  await gone('Remove');

  phase = 'app recreation';
  env.LF_API_DOCS_ENABLED = 'true';
  up('--force-recreate', '--no-deps', 'app');
  check(app.Id !== id('app'), 'app recreated');
  await expect(me, 200, { token });
  await expect(urls + '/Warm', 200, { token });
  await gone('Remove');
  const spec = await expect(docs, 200);
  check(Object.values(spec.data.paths).flatMap(p => Object.keys(p)).filter(
    k => /^(get|post|put|patch|delete|options|head|trace)$/.test(k)).length === 15, '15 OpenAPI operations');
  await expect('/swagger-ui/index.html', 200);
  phase = 'database recreation';
  const previous = id('postgres');
  compose('stop', 'app');
  check(docker('inspect', '--format', '{{.State.ExitCode}}', compose('ps', '-aq', 'app')) !== '137', 'shutdown without SIGKILL');
  up('--force-recreate', '--no-deps', 'postgres');
  check(previous !== id('postgres') && inspect('postgres').Mounts.some(m => m.Name === pgVolume), 'database recreated on same volume');
  up();
  await expect(me, 200, { token });
  await expect(urls + '/Warm', 200, { token });
  check((await expect(report, 200, { token })).data.totalClicks === 1, 'historical clicks retained');
  await gone('Remove');
  await redirect('Warm');
  await until('fresh cache generation', () => ttl('Warm') > 0);

  phase = 'PostgreSQL outage';
  compose('stop', 'postgres');
  await expect(health, 200);
  await redirect('Warm');
  await expect(urls, 503, { token }, 'DATABASE_UNAVAILABLE');
  await expect('/ColdCode', 503, {}, 'DATABASE_UNAVAILABLE');
  up('--no-deps', 'postgres');
  await until('PostgreSQL recovery', async () => (await request(me, { token })).status === 200, 75);

  phase = 'Redis outage';
  await redirect('Fallback');
  check(ttl('Fallback') > 0, 'cache warm before outage');
  compose('stop', 'redis');
  await expect(health, 200);
  await expect(docs, 200);
  await expect(me, 401);
  await expect(urls, 200, { token });
  await redirect('Warm');
  await gone('Remove');
  await expect(urls + '/Fallback', 404, { method: 'DELETE', token: other });
  await expect(urls + '/Fallback', 204, { method: 'DELETE', token });
  await expect(register, 503, { body: {} }, 'RATE_LIMITER_UNAVAILABLE');
  await expect(login, 503, { body: {} }, 'RATE_LIMITER_UNAVAILABLE');
  await expect(urls, 503, { token, body: link('Blocked') }, 'RATE_LIMITER_UNAVAILABLE');
  up('--no-deps', 'redis');
  await until('limiter recovery', async () => {
    const r = await request(login, { body: {} });
    return r.status === 400;
  });
  await gone('Fallback');
  await redirect('Warm');
  check(ttl('Warm') === -2, 'cache remains bypassed after Redis returns');
  const keys = () => redis('--scan', '--pattern', 'linkforge:ratelimit:v1:redirect:*');
  const key = keys();
  check(key.length > 0 && !key.includes('\n'), 'one aggregate IP quota');
  const count = redis('GET', key);
  await expect(docs, 200);
  check(redis('GET', key) === count, 'docs leave redirect quota unchanged');
  compose('restart', 'app');
  up();
  await redirect('Warm');
  check(ttl('Warm') > 0, 'cache repopulates after restart');
  await gone('Fallback');
}

let cleaned = false;
function cleanup() {
  if (cleaned) return;
  phase = 'isolated teardown';
  compose('down', '--volumes', '--rmi', 'local', '--timeout', '45');
  for (const kind of ['container', 'network', 'volume']) {
    const flag = kind === 'container' ? '-aq' : '-q';
    check(!docker(kind, 'ls', flag, '--filter', 'label=com.docker.compose.project=' + project),
      'removed project ' + kind + ' resources');
  }
  cleaned = true;
}
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, () => {
    try { cleanup(); } finally { process.exit(1); }
  });
}
try {
  await run();
} catch (error) {
  const code = error.cause?.code;
  const transport = typeof code === 'string' && /^[A-Z][A-Z0-9_]{1,39}$/.test(code) ? ' ' + code : '';
  console.error('FAILED', phase, /^(Check failed:|Docker failed:)/.test(error.message) ? error.message : error.name + transport);
  process.exitCode = 1;
} finally {
  try { cleanup(); } catch {
    console.error('Cleanup incomplete for', project);
    process.exitCode = 1;
  }
}
if (!process.exitCode) console.log(checks, 'container checks passed');
