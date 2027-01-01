import { useSyncExternalStore, Component, type ReactNode } from "react";
import { Navigate, Route, Routes, useLocation, matchPath } from "react-router";
import { QueryClientProvider, useQuery } from "@tanstack/react-query";
import { Frame } from "../layouts/Frame";
import { ThemeProvider } from "../shared/theme/Theme";
import { DesignPreview } from "./DesignPreview";
import { NavigationPreview } from "./NavigationPreview";
import { Placeholder } from "../pages/Placeholder";
import { healthSchema } from "../shared/api/transport";
import type { createRuntime } from "./runtime";
type Runtime = ReturnType<typeof createRuntime>;
const paths = {
  "/app": "Overview",
  "/app/links": "My links",
  "/app/links/new": "Create link",
  "/app/links/by/:code": "Link details",
  "/app/analytics": "Analytics",
  "/app/analytics/:code": "Link analytics",
  "/app/account": "Account",
  "/app/help": "Help",
  "/app/help/start": "Getting started",
};
export function safeReturn(path: string) {
  return /^\/app(?:\/[A-Za-z0-9_-]+)*$/.test(path) &&
    Object.keys(paths).some((pattern) =>
      matchPath({ path: pattern, caseSensitive: true }, path),
    )
    ? path
    : "/app";
}
function Guard({ session }: { session: Runtime["session"] }) {
  useSyncExternalStore(session.subscribe, session.snapshot);
  const { pathname } = useLocation();
  return session.active() ? (
    <Frame area="Protected" />
  ) : (
    <Navigate to="/login" replace state={{ from: safeReturn(pathname) }} />
  );
}
function Health({ request }: { request: Runtime["request"] }) {
  const check = useQuery({
    queryKey: ["health"],
    enabled: false,
    networkMode: "always",
    queryFn: ({ signal }) =>
      request({ op: "health" }, healthSchema, { signal, timeout: 5000 }),
  });
  return (
    <section
      aria-label="Connectivity"
      className="mt-8 grid grid-cols-1 gap-6 md:grid-cols-2 bg-surface"
    >
      <div>
        <h2 className="font-semibold">Backend HTTP process</h2>
        <p>Database and Redis readiness are separate.</p>
      </div>
      <div>
        <button
          disabled={check.isFetching}
          className="rounded-lg bg-brand px-4 py-2 text-surface"
          onClick={() => void check.refetch()}
        >
          Check health
        </button>
        <p role="status">
          {check.isFetching
            ? "Checking…"
            : check.isError
              ? "Unavailable"
              : check.data
                ? "LinkForge UP · " + check.data.version
                : "Not checked"}
        </p>
      </div>
    </section>
  );
}
export class Boundary extends Component<{ children: ReactNode }> {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  render() {
    return this.state.failed ? (
      <main>
        <h1>Unable to display this page</h1>
        <a href="/">Reload home</a>
      </main>
    ) : (
      this.props.children
    );
  }
}
export function App({ runtime }: { runtime: Runtime }) {
  return (
    <Boundary>
      <ThemeProvider>
        <QueryClientProvider client={runtime.query}>
          <Routes>
            {import.meta.env.DEV && (
              <Route
                path="/__preview/navigation/:section?"
                element={<NavigationPreview />}
              />
            )}
            <Route element={<Frame area="Public" />}>
              <Route
                path="/"
                element={
                  <>
                    <Placeholder name="Infrastructure" />
                    <Health request={runtime.request} />
                    {import.meta.env.DEV && <DesignPreview />}
                  </>
                }
              />
              <Route path="/about" element={<Placeholder name="About" />} />
            </Route>
            <Route element={<Frame area="Guest" />}>
              <Route path="/login" element={<Placeholder name="Sign in" />} />
              <Route
                path="/register"
                element={<Placeholder name="Register" />}
              />
            </Route>
            <Route element={<Guard session={runtime.session} />}>
              {Object.entries(paths).map(([path, name]) => (
                <Route
                  key={path}
                  caseSensitive
                  path={path}
                  element={<Placeholder name={name} />}
                />
              ))}
            </Route>
            <Route element={<Frame area="Error" />}>
              <Route path="*" element={<Placeholder name="Page not found" />} />
            </Route>
          </Routes>
        </QueryClientProvider>
      </ThemeProvider>
    </Boundary>
  );
}
