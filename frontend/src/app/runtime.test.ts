import { expect, it, vi } from "vitest";
import { z } from "zod";
import { createRuntime } from "./runtime";
import { healthSchema } from "../shared/api/transport";
const health = { op: "health" } as const;
const me = { op: "me" } as const;
const mock = () => {
  const fn = vi.fn<typeof fetch>();
  vi.stubGlobal("fetch", fn);
  return fn;
};
const up = { application: "LinkForge", status: "UP", version: "1.0" };
it("uses public JSON without credentials even when signed in", async () => {
  const runtime = createRuntime();
  runtime.session.establish("test", 30);
  const fn = mock().mockResolvedValue(Response.json(up));
  expect(await runtime.request(health, healthSchema)).toEqual(up);
  const call = fn.mock.calls[0];
  expect(String(call?.[0])).toBe(location.origin + "/api/v1/health");
  expect(new Headers(call?.[1]?.headers).has("Authorization")).toBe(false);
  expect(call?.[1]?.redirect).toBe("error");
  runtime.session.clear();
});
it("requires credentials before private requests", async () => {
  const fn = mock();
  await expect(createRuntime().request(me, z.unknown())).rejects.toMatchObject({
    kind: "session",
  });
  expect(fn).not.toHaveBeenCalled();
});
it("attaches bearer on authorized deletion and handles 204", async () => {
  const runtime = createRuntime();
  runtime.session.establish("test", 60);
  const fn = mock().mockResolvedValue(new Response(null, { status: 204 }));
  await expect(
    runtime.request({ op: "remove", code: "New" }, z.undefined()),
  ).resolves.toBeUndefined();
  expect(new Headers(fn.mock.calls[0]?.[1]?.headers).get("Authorization")).toBe(
    "Bearer test",
  );
  runtime.session.clear();
});
it("prevents path injection", async () => {
  const fn = mock();
  await expect(
    createRuntime().request(
      { op: "remove", code: "//evil.test" },
      z.undefined(),
    ),
  ).rejects.toMatchObject({ kind: "request" });
  expect(fn).not.toHaveBeenCalled();
});
it.each([
  [
    "json",
    new Response("{", { headers: { "content-type": "application/json" } }),
  ],
  ["schema", Response.json({})],
  ["http", new Response(null, { status: 503 })],
  ["redirect", new Response(null, { status: 302 })],
] as const)("classifies %s", async (kind, response) => {
  mock().mockResolvedValue(response);
  await expect(
    createRuntime().request(health, healthSchema),
  ).rejects.toMatchObject({ kind });
});
it("extracts safe rate limit metadata", async () => {
  mock().mockResolvedValue(
    Response.json(
      { status: 429, errorCode: "RATE_LIMIT_EXCEEDED", detail: "omit" },
      {
        status: 429,
        headers: {
          "Content-Type": "application/problem+json",
          "Retry-After": "3",
        },
      },
    ),
  );
  await expect(
    createRuntime().request(health, healthSchema),
  ).rejects.toMatchObject({
    kind: "http",
    status: 429,
    retryAfter: 3,
    code: "RATE_LIMIT_EXCEEDED",
  });
});
it("never retries an ambiguous POST", async () => {
  const fn = mock().mockRejectedValue(Error());
  const body = {
    name: "demo",
    email: "demo@example.test",
    password: "synthetic",
  };
  await expect(
    createRuntime().request({ op: "register", body }, z.unknown()),
  ).rejects.toMatchObject({ kind: "network" });
  expect(fn).toHaveBeenCalledTimes(1);
  expect(fn.mock.calls[0]?.[1]?.body).toBe(JSON.stringify(body));
});
it("distinguishes timeout", async () => {
  mock().mockImplementation(
    (_, init) =>
      new Promise((_, reject) =>
        init?.signal?.addEventListener("abort", () => reject(Error())),
      ),
  );
  await expect(
    createRuntime().request(health, healthSchema, { timeout: 10 }),
  ).rejects.toMatchObject({ kind: "timeout" });
});
it("honors pre-cancellation", async () => {
  const fn = mock();
  await expect(
    createRuntime().request(health, healthSchema, {
      signal: AbortSignal.abort(),
    }),
  ).rejects.toMatchObject({ kind: "cancelled" });
  expect(fn).not.toHaveBeenCalled();
});
it("expires and clears private cache without storage writes", () => {
  vi.useFakeTimers();
  const runtime = createRuntime();
  const spy = vi.spyOn(Storage.prototype, "setItem");
  expect(runtime.session.active()).toBe(false);
  runtime.session.establish("test", 1);
  runtime.query.setQueryData(runtime.privateKey("me"), "first");
  expect(runtime.session.active()).toBe(true);
  vi.advanceTimersByTime(1000);
  expect(runtime.session.active()).toBe(false);
  expect(runtime.query.getQueryCache().getAll()).toHaveLength(0);
  expect(spy).not.toHaveBeenCalled();
  spy.mockRestore();
});
it("blocks obsolete completions and stale 401s", async () => {
  const runtime = createRuntime();
  runtime.session.establish("first", 30);
  mock().mockImplementation(async () => {
    runtime.session.establish("second", 30);
    return new Response(null, { status: 401 });
  });
  await expect(runtime.request(me, z.unknown())).rejects.toMatchObject({
    kind: "cancelled",
  });
  expect(runtime.session.credentials().token).toBe("second");
  runtime.session.clear();
});
it("isolates a delayed success and old cache on account change", async () => {
  const r = createRuntime();
  r.session.establish("first", 30);
  const key = r.privateKey("detail");
  r.query.setQueryData(key, "private");
  const pending = Promise.withResolvers<Response>();
  mock().mockReturnValue(pending.promise);
  const old = r.request(me, z.unknown());
  r.session.establish("second", 30);
  pending.resolve(Response.json({ name: "first" }));
  await expect(old).rejects.toMatchObject({ kind: "cancelled" });
  expect(r.privateKey("detail")).not.toEqual(key);
  expect(r.query.getQueryData(key)).toBeUndefined();
  r.session.clear();
  expect(r.session.credentials().token).toBeUndefined();
});
it("rejects invalid header values before establishing a session", () => {
  const r = createRuntime();
  expect(() => r.session.establish("bad\\r\\nvalue", 5)).toThrow();
  expect(r.session.active()).toBe(false);
});
it("rejects a private success after expiry even when the timer has not fired", async () => {
  vi.useFakeTimers();
  const r = createRuntime();
  r.session.establish("first", 2);
  mock().mockImplementation(async () => {
    vi.setSystemTime(Date.now() + 3000);
    return Response.json({ name: "first" });
  });
  await expect(r.request(me, z.unknown())).rejects.toMatchObject({
    kind: "cancelled",
  });
  expect(r.session.credentials().token).toBeUndefined();
});
it("clears on current 401", async () => {
  const runtime = createRuntime();
  runtime.session.establish("first", 30);
  mock().mockResolvedValue(new Response(null, { status: 401 }));
  await expect(runtime.request(me, z.unknown())).rejects.toMatchObject({
    status: 401,
  });
  expect(runtime.session.active()).toBe(false);
});
