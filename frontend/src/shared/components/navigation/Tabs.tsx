import {
  useId,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
type Tab = { id: string; label: string; panel: ReactNode; disabled?: boolean };
type Props = {
  label: string;
  tabs: readonly Tab[];
  automatic?: boolean;
  onChange?: (id: string) => void;
} & (
  | { value: string; defaultValue?: never }
  | { value?: never; defaultValue?: string }
);
export function Tabs({
  tabs,
  label,
  value,
  defaultValue,
  onChange,
  automatic = false,
}: Props) {
  const uid = useId();
  const enabled = tabs.filter((t) => !t.disabled);
  const [local, setLocal] = useState(defaultValue);
  const chosen = value ?? local;
  const current = enabled.find((t) => t.id === chosen)?.id ?? enabled[0]?.id;
  const [cursor, setCursor] = useState<string>();
  const list = useRef<HTMLDivElement>(null);
  const focusId = enabled.find((t) => t.id === cursor)?.id ?? current;
  useLayoutEffect(() => {
    if (cursor !== undefined && cursor !== focusId) {
      list.current?.querySelector<HTMLButtonElement>('[tabindex="0"]')?.focus();
    }
  }, [cursor, focusId]);
  if (!current) return null;
  function choose(id: string) {
    if (value === undefined) setLocal(id);
    if (id !== current) onChange?.(id);
  }
  return (
    <div className="@container min-w-0 space-y-4">
      <div
        role="tablist"
        ref={list}
        aria-label={label}
        className="grid max-w-full grid-cols-[repeat(auto-fit,minmax(min(100%,6.5rem),1fr))] gap-1 rounded-xl border border-border bg-muted p-2 @md:flex @md:w-fit @md:flex-wrap @md:rounded-full"
        onBlur={(e) => {
          if (!e.currentTarget.contains(e.relatedTarget)) setCursor(undefined);
        }}
      >
        {tabs.map((tab) => (
          <button
            key={tab.id}
            role="tab"
            type="button"
            id={uid + "-tab-" + tab.id}
            aria-controls={uid + "-panel-" + tab.id}
            aria-selected={current === tab.id}
            disabled={tab.disabled}
            tabIndex={focusId === tab.id ? 0 : -1}
            className="min-h-11 min-w-0 flex-auto rounded-full px-4 text-sm font-medium wrap-anywhere hover:enabled:bg-card disabled:cursor-not-allowed disabled:opacity-60 aria-selected:bg-brand! aria-selected:font-bold aria-selected:text-action-ink aria-selected:shadow-card motion-safe:transition-colors"
            onClick={() => choose(tab.id)}
            onFocus={() => setCursor(tab.id)}
            onKeyDown={(e) => {
              const buttons = Array.from(
                list.current?.querySelectorAll<HTMLButtonElement>(
                  "button:enabled",
                ) ?? [],
              );
              const index = buttons.indexOf(e.currentTarget);
              const next =
                e.key === "Home"
                  ? 0
                  : e.key === "End"
                    ? buttons.length - 1
                    : e.key === "ArrowRight"
                      ? index + 1
                      : e.key === "ArrowLeft"
                        ? index - 1
                        : null;
              if (next === null) return;
              e.preventDefault();
              const target = (next + buttons.length) % buttons.length;
              buttons[target]?.focus();
              const tab = enabled[target];
              if (automatic && tab) choose(tab.id);
            }}
          >
            {tab.label}
          </button>
        ))}
      </div>
      {tabs.map((tab) => (
        <div
          key={tab.id}
          role="tabpanel"
          tabIndex={0}
          id={uid + "-panel-" + tab.id}
          aria-labelledby={uid + "-tab-" + tab.id}
          hidden={tab.id !== current}
          className="min-w-0 wrap-anywhere"
        >
          {tab.panel}
        </div>
      ))}
    </div>
  );
}
