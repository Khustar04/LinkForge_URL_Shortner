import {
  useId,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { Link } from "react-router";
import { Button } from "../actions/Button";
import { Divider } from "../display/Display";
type Item = {
  label: string;
  icon?: ReactNode;
  disabled?: boolean;
  destructive?: boolean;
  separate?: boolean;
} & ({ to: string; action?: never } | { action: () => void; to?: never });
type Props = {
  label: string;
  trigger: ReactNode;
  items: readonly Item[];
  heading?: ReactNode;
};
export function DropdownMenu({ label, trigger, items, heading }: Props) {
  const uid = useId(),
    button = useRef<HTMLButtonElement>(null),
    menu = useRef<HTMLDivElement>(null);
  const [edge, setEdge] = useState<"first" | "last" | null>(null);
  function close() {
    setEdge(null);
    button.current?.focus({ preventScroll: true });
  }
  useLayoutEffect(() => {
    const box = menu.current,
      anchor = button.current;
    if (!edge || !box || !anchor) return;
    // Top layer escapes scrolling ancestors while retaining DOM order and dialog ownership.
    if (typeof box.showPopover === "function") {
      box.popover = "manual";
      box.showPopover();
    }
    function place() {
      if (!box || !anchor) return;
      const rect = anchor.getBoundingClientRect(),
        width = document.documentElement.clientWidth,
        height = window.innerHeight;
      const above = rect.top - 16,
        below = height - rect.bottom - 16;
      const up = below < box.scrollHeight && above > below;
      box.style.maxHeight = Math.max(44, up ? above : below) + "px";
      box.style.left =
        Math.max(
          8,
          Math.min(width - box.offsetWidth - 8, rect.right - box.offsetWidth),
        ) + "px";
      box.style.top =
        Math.max(
          8,
          Math.min(
            height - box.offsetHeight - 8,
            up ? rect.top - box.offsetHeight - 8 : rect.bottom + 8,
          ),
        ) + "px";
    }
    function outside(e: Event) {
      if (
        e.target instanceof Node &&
        !box?.contains(e.target) &&
        !anchor?.contains(e.target)
      )
        setEdge(null);
    }
    place();
    const entries = box.querySelectorAll<HTMLElement>('[role="menuitem"]');
    const initial = entries[edge === "first" ? 0 : entries.length - 1];
    initial?.focus({ preventScroll: true });
    if (edge === "last") box.scrollTop = box.scrollHeight;
    document.addEventListener("pointerdown", outside, true);
    document.addEventListener("focusin", outside);
    window.addEventListener("resize", place);
    window.addEventListener("scroll", place, true);
    return () => {
      document.removeEventListener("pointerdown", outside, true);
      document.removeEventListener("focusin", outside);
      window.removeEventListener("resize", place);
      window.removeEventListener("scroll", place, true);
    };
  }, [edge]);
  return (
    <div className="min-w-0">
      <Button
        ref={button}
        aria-label={label}
        aria-expanded={!!edge}
        aria-controls={edge ? uid : undefined}
        aria-haspopup="menu"
        size="sm"
        variant="outline"
        className="px-1!"
        disabled={!items.length}
        onClick={() => (edge ? close() : setEdge("first"))}
        onKeyDown={(e) => {
          if (e.key === "ArrowDown" || e.key === "ArrowUp") {
            e.preventDefault();
            setEdge(e.key === "ArrowUp" ? "last" : "first");
          }
        }}
      >
        {trigger}
      </Button>
      {edge && (
        <div
          ref={menu}
          id={uid}
          aria-label={label}
          role="menu"
          className="lf-menu fixed inset-auto z-50 m-0 w-72 max-w-[calc(100vw-1rem)] overflow-auto overscroll-contain rounded-lg border border-border bg-card p-2 text-ink shadow-floating"
          onKeyDown={(e) => {
            if (e.key === "Escape" || e.key === "Tab") {
              if (e.key === "Escape") e.preventDefault();
              e.stopPropagation();
              close();
              return;
            }
            const nodes = Array.from(
              e.currentTarget.querySelectorAll<HTMLElement>(
                '[role="menuitem"]',
              ),
            );
            const i = nodes.findIndex((n) => n === document.activeElement);
            const next =
              e.key === "ArrowDown"
                ? i + 1
                : e.key === "ArrowUp"
                  ? i - 1
                  : e.key === "Home"
                    ? 0
                    : e.key === "End"
                      ? nodes.length - 1
                      : null;
            if (next !== null) {
              e.preventDefault();
              nodes[(next + nodes.length) % nodes.length]?.focus();
            }
            if (e.key === " " && e.target instanceof HTMLAnchorElement) {
              e.preventDefault();
              e.target.click();
            }
          }}
        >
          {heading && (
            <div
              role="presentation"
              className="mb-1 rounded-field bg-muted p-3 text-sm font-bold wrap-anywhere"
            >
              {heading}
            </div>
          )}
          {items.map((item) => {
            const props = {
              role: "menuitem",
              tabIndex: -1,
              "aria-disabled": item.disabled,
              className: `flex min-h-11 w-full items-center gap-3 rounded-field px-3 py-2 text-left text-sm font-semibold wrap-anywhere outline-offset-[-3px] focus:bg-muted hover:bg-muted aria-disabled:cursor-not-allowed aria-disabled:opacity-60 ${item.destructive ? "text-danger" : ""}`,
            };
            const content = (
              <>
                {item.icon && <span aria-hidden>{item.icon}</span>}
                {item.label}
              </>
            );
            return (
              <div role="none" key={item.label}>
                {item.separate && <Divider />}
                {item.to !== undefined && !item.disabled ? (
                  <Link {...props} to={item.to} onClick={close}>
                    {content}
                  </Link>
                ) : (
                  <button
                    {...props}
                    type="button"
                    onClick={() => {
                      if (!item.disabled) {
                        close();
                        item.action?.();
                      }
                    }}
                  >
                    {content}
                  </button>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
