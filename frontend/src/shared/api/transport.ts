import { z } from "zod";
const operations = {
  health: { path: "/api/v1/health", method: "GET", private: false },
  me: { path: "/api/v1/auth/me", method: "GET", private: true },
  register: { path: "/api/v1/auth/register", method: "POST", private: false },
  remove: { path: "/api/v1/urls/", method: "DELETE", private: true },
} as const;
type RequestSpec =
  | { op: "health" | "me" }
  | { op: "register"; body: { name: string; email: string; password: string } }
  | { op: "remove"; code: string };
type Credentials = {
  token: string | undefined;
  epoch: number;
  signal: AbortSignal;
};
type Identity = {
  credentials: () => Credentials;
  invalidate: (epoch: number) => void;
};
const problem = z.object({
  errorCode: z.string().regex(/^[A-Z_]{1,80}$/),
  status: z.number(),
});
export class ApiError extends Error {
  constructor(
    readonly kind:
      | "http"
      | "network"
      | "cancelled"
      | "timeout"
      | "schema"
      | "json"
      | "request"
      | "redirect"
      | "session",
    readonly status?: number,
    readonly code?: string,
    readonly retryAfter?: number,
  ) {
    super(kind);
  }
}
export function transport(identity: Identity) {
  return async function request<T>(
    spec: RequestSpec,
    schema: z.ZodType<T>,
    options: { signal?: AbortSignal; timeout?: number } = {},
  ): Promise<T> {
    if (!Object.hasOwn(operations, spec.op)) throw new ApiError("request");
    const route = operations[spec.op];
    if (spec.op === "remove" && !/^[a-zA-Z0-9_-]{3,16}$/.test(spec.code))
      throw new ApiError("request");
    const path = route.path + (spec.op === "remove" ? spec.code : "");
    const credentials = route.private ? identity.credentials() : undefined;
    const headers = new Headers({
      Accept: "application/json, application/problem+json",
    });
    if (route.private) {
      if (!credentials?.token) throw new ApiError("session");
      headers.set("Authorization", "Bearer " + credentials.token);
    }
    if (spec.op === "register") headers.set("Content-Type", "application/json");
    const timeout = AbortSignal.timeout(options.timeout ?? 45000);
    const signals = [timeout];
    if (options.signal) signals.push(options.signal);
    if (credentials) signals.push(credentials.signal);
    const signal = AbortSignal.any(signals);
    function assertCurrent() {
      signal.throwIfAborted();
      if (credentials && identity.credentials().epoch !== credentials.epoch)
        throw new ApiError("cancelled");
    }
    try {
      assertCurrent();
      const response = await fetch(new URL(path, window.location.origin), {
        method: route.method,
        credentials: "omit",
        cache: "no-store",
        redirect: "error",
        headers,
        signal,
        ...(spec.op === "register" ? { body: JSON.stringify(spec.body) } : {}),
      });
      assertCurrent();
      if (
        response.redirected ||
        response.type === "opaqueredirect" ||
        (response.status >= 300 && response.status < 400)
      )
        throw new ApiError("redirect");
      const mime = response.headers
        .get("Content-Type")
        ?.split(";")[0]
        ?.trim()
        .toLowerCase();
      if (!response.ok) {
        const info =
          mime === "application/problem+json"
            ? problem.safeParse(await response.json().catch(() => null)).data
            : undefined;
        assertCurrent();
        const wait = Number(response.headers.get("Retry-After"));
        if (response.status === 401 && credentials)
          identity.invalidate(credentials.epoch);
        throw new ApiError(
          "http",
          response.status,
          info?.status === response.status ? info.errorCode : undefined,
          Number.isSafeInteger(wait) && wait > 0 ? wait : undefined,
        );
      }
      let value: unknown;
      if (response.status !== 204) {
        if (mime !== "application/json") throw new ApiError("schema");
        try {
          value = await response.json();
        } catch {
          assertCurrent();
          throw new ApiError("json");
        }
      }
      assertCurrent();
      const result = schema.safeParse(value);
      if (!result.success) throw new ApiError("schema");
      return result.data;
    } catch (error) {
      if (error instanceof ApiError) throw error;
      throw new ApiError(
        timeout.aborted ? "timeout" : signal.aborted ? "cancelled" : "network",
      );
    }
  };
}
export const healthSchema = z.object({
  application: z.literal("LinkForge"),
  status: z.literal("UP"),
  version: z.literal("1.0"),
});
