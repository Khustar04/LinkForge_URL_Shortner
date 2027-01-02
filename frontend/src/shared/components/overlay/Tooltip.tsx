import {
  cloneElement,
  useId,
  useLayoutEffect,
  useRef,
  useState,
  type ReactElement,
} from "react";
import { createPortal } from "react-dom";

type Props = {
  text: string;
  children: ReactElement<{ "aria-describedby"?: string }>;
};
// One focusable trigger. Keep the description supplementary and text-only.
export function Tooltip({ text, children }: Props) {
  const id = useId(),
    anchor = useRef<HTMLSpanElement>(null),
    tip = useRef<HTMLSpanElement>(null);
  const [hover, setHover] = useState(false),
    [focus, setFocus] = useState(false);
  const open = hover || focus;
  const [host, setHost] = useState<HTMLElement | null>(null);
  // Allow pointer travel between the trigger and the portaled surface.
  const closeTimer = useRef<number | undefined>(undefined);
  function enter() {
    setHost(anchor.current?.closest<HTMLElement>("dialog, aside") ?? null);
    window.clearTimeout(closeTimer.current);
    setHover(true);
  }
  function leave() {
    window.clearTimeout(closeTimer.current);
    closeTimer.current = window.setTimeout(() => setHover(false), 150);
  }
  useLayoutEffect(() => {
    if (!open) return;
    function place() {
      const a = anchor.current?.getBoundingClientRect(),
        box = tip.current;
      if (!a || !box) return;
      const width = document.documentElement.clientWidth,
        height = window.innerHeight;
      const above = a.top - 8,
        below = height - a.bottom - 8;
      box.style.maxHeight = Math.max(0, above, below) + "px";
      const left = Math.max(
        8,
        Math.min(
          width - box.offsetWidth - 8,
          a.left + (a.width - box.offsetWidth) / 2,
        ),
      );
      // Place compact rail labels beside their row, clear of adjacent icons.
      if (host?.matches("aside") && width - a.right >= box.offsetWidth + 16) {
        box.style.left = a.right + 8 + "px";
        box.style.top =
          Math.max(
            8,
            Math.min(
              height - box.offsetHeight - 8,
              a.top + (a.height - box.offsetHeight) / 2,
            ),
          ) + "px";
        return;
      }
      // A dialog footer usually has explanatory copy directly above it.
      const top =
        (above >= box.offsetHeight || above > below) &&
        !(host?.matches("dialog") && below >= box.offsetHeight)
          ? a.top - box.offsetHeight
          : a.bottom;
      box.style.left = left + "px";
      box.style.top = Math.max(8, top) + "px";
    }
    function dismiss(e: KeyboardEvent) {
      if (e.key === "Escape") {
        if (host?.matches("dialog")) e.preventDefault();
        setFocus(false);
        setHover(false);
      }
    }
    place();
    window.addEventListener("resize", place);
    window.addEventListener("scroll", place, true);
    document.addEventListener("keydown", dismiss);
    return () => {
      window.clearTimeout(closeTimer.current);
      window.removeEventListener("resize", place);
      window.removeEventListener("scroll", place, true);
      document.removeEventListener("keydown", dismiss);
    };
  }, [open, text, host]);
  const description = [children.props["aria-describedby"], open ? id : null]
    .filter(Boolean)
    .join(" ");
  return (
    <span
      ref={anchor}
      className="inline-flex max-w-full"
      onFocus={() => {
        setHost(anchor.current?.closest<HTMLElement>("dialog, aside") ?? null);
        setFocus(true);
      }}
      onBlur={() => setFocus(false)}
      onMouseEnter={enter}
      onMouseLeave={leave}
    >
      {description
        ? cloneElement(children, { "aria-describedby": description })
        : children}
      {open &&
        createPortal(
          <span
            ref={tip}
            id={id}
            role="tooltip"
            onMouseEnter={enter}
            onMouseLeave={leave}
            className="fixed z-50 w-max max-w-[min(18rem,calc(100vw-1rem))] overflow-auto py-1 text-sm wrap-anywhere"
          >
            <span className="block rounded-field bg-ink px-3 py-2 text-surface shadow-floating">
              {text}
            </span>
          </span>,
          host ?? document.body,
        )}
    </span>
  );
}
