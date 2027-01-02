import {
  createContext,
  useContext,
  useLayoutEffect,
  useState,
  useSyncExternalStore,
  type ReactNode,
} from "react";

const preferences = ["light", "system", "dark"] as const;
type Preference = (typeof preferences)[number];
type Theme = {
  preference: Preference;
  resolved: "light" | "dark";
  select: (choice: Preference) => void;
};
const storageKey = "linkforge.appearance";
const ThemeContext = createContext<Theme | null>(null);

function readPreference(): Preference {
  try {
    const saved = window.localStorage.getItem(storageKey);
    return preferences.find((choice) => choice === saved) ?? "system";
  } catch {
    return "system";
  }
}

function watchSystem() {
  const media = window.matchMedia?.("(prefers-color-scheme: dark)");
  return {
    subscribe(notify: () => void) {
      media?.addEventListener("change", notify);
      return () => media?.removeEventListener("change", notify);
    },
    snapshot: () => media?.matches ?? false,
  };
}

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [preference, setPreference] = useState(readPreference);
  const [system] = useState(watchSystem);
  const dark = useSyncExternalStore(system.subscribe, system.snapshot);
  const resolved =
    preference === "system" ? (dark ? "dark" : "light") : preference;

  useLayoutEffect(() => {
    document.documentElement.dataset.theme = resolved;
    return () => {
      delete document.documentElement.dataset.theme;
    };
  }, [resolved]);

  function select(choice: Preference) {
    setPreference(choice);
    try {
      window.localStorage.setItem(storageKey, choice);
    } catch {
      /* Storage can be disabled. Retain the selection for this page. */
    }
  }
  return (
    <ThemeContext.Provider value={{ preference, resolved, select }}>
      {children}
    </ThemeContext.Provider>
  );
}

export function useTheme() {
  const theme = useContext(ThemeContext);
  if (!theme) throw Error("ThemeProvider is required");
  return theme;
}

export function ThemeSwitcher() {
  const { preference, select } = useTheme();
  const labels = { light: "Light", dark: "Dark", system: "System" };
  return (
    <div
      role="group"
      aria-label="Appearance"
      className="flex flex-wrap gap-1 rounded-xl border border-border bg-card p-1 sm:ml-auto sm:rounded-full"
    >
      {preferences.map((choice) => (
        <button
          type="button"
          key={choice}
          aria-label={labels[choice] + " theme"}
          aria-pressed={choice === preference}
          onClick={() => select(choice)}
          className="min-h-11 rounded-full px-3 text-sm font-semibold hover:bg-muted aria-pressed:bg-brand aria-pressed:text-surface motion-safe:transition-colors"
        >
          {labels[choice]}
        </button>
      ))}
    </div>
  );
}
