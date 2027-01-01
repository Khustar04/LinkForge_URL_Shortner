import { QueryClient } from "@tanstack/react-query";
import { createSession } from "../features/auth";
import { transport } from "../shared/api/transport";
export function createRuntime() {
  const query = new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
        refetchInterval: false,
        refetchOnMount: false,
        staleTime: 15000,
      },
      mutations: { retry: false },
    },
  });
  const session = createSession(() => query.clear());
  const privateKey = (...parts: string[]) =>
    ["private", session.snapshot(), ...parts] as const;
  return {
    query,
    session,
    request: transport(session),
    privateKey,
    invalidate: (...parts: string[]) =>
      query.invalidateQueries({
        queryKey: privateKey(...parts),
        refetchType: "none",
      }),
  };
}
