import {
  useId,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
  type Ref,
} from "react";
import { useLocation } from "react-router";
import { BrandLogo } from "../shared/components/Brand";

import {
  Sidebar,
  type Navigation,
} from "../shared/components/navigation/Sidebar";
import { Dialog } from "../shared/components/overlay/Dialog";
import { IconButton } from "../shared/components/actions/Button";
import { Container } from "../shared/components/layout/Layout";

type HeaderProps = {
  context: ReactNode;
  actions?: ReactNode;
  compact: boolean;
  desktop: boolean;
  trigger: Ref<HTMLButtonElement>;
  toggle: () => void;
};
export function Topbar({
  context,
  actions,
  compact,
  desktop,
  trigger,
  toggle,
}: HeaderProps) {
  return (
    <header className="border-b border-border bg-surface py-3 md:py-4">
      <Container full>
        <div className="flex flex-wrap items-center gap-2 sm:gap-4">
          <IconButton
            ref={trigger}
            label={
              desktop
                ? compact
                  ? "Expand sidebar"
                  : "Collapse sidebar"
                : "Open navigation"
            }
            aria-haspopup={desktop ? undefined : "dialog"}
            aria-expanded={desktop ? !compact : undefined}
            variant="ghost"
            onClick={(e) => {
              e.currentTarget.focus();
              toggle();
            }}
          >
            <svg
              width="20"
              height="20"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
            >
              <path
                d={
                  desktop ? "M3 4h18v16H3zM10 4v16" : "M3 6h18M3 12h18M3 18h18"
                }
              />
            </svg>
          </IconButton>
          <div className="min-w-0 flex-1 text-sm font-bold wrap-anywhere">
            {context}
          </div>
          <div className="ml-auto flex min-w-0 flex-wrap items-center justify-end gap-2">
            {actions}
          </div>
        </div>
      </Container>
    </header>
  );
}
export function AppShell({
  groups,
  footer,
  context,
  actions,
  children,
}: Navigation & {
  context: ReactNode;
  actions?: ReactNode;
  children: ReactNode;
}) {
  const id = useId();
  const [media] = useState(() => window.matchMedia?.("(min-width: 64rem)"));
  const [desktop, setDesktop] = useState(media?.matches ?? false);
  const [compact, setCompact] = useState(false);
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null),
    rail = useRef<HTMLElement>(null),
    main = useRef<HTMLElement>(null);
  const location = useLocation();
  const last = useRef(location.key);
  useLayoutEffect(() => {
    if (last.current !== location.key) {
      last.current = location.key;
      setOpen(false);
      main.current?.focus();
    }
  }, [location.key]);
  useLayoutEffect(() => {
    if (!media) return;
    function resize(e: MediaQueryListEvent) {
      if (rail.current?.contains(document.activeElement))
        trigger.current?.focus();
      setOpen(false);
      setDesktop(e.matches);
    }
    media.addEventListener("change", resize);
    return () => media.removeEventListener("change", resize);
  }, [media]);
  return (
    <div className="flex min-h-dvh bg-surface text-ink">
      <a
        className="sr-only focus:not-sr-only focus:fixed focus:top-3 focus:left-3 focus:z-50 focus:rounded-md focus:bg-card focus:p-3"
        href={"#" + id}
        tabIndex={0}
        onClick={(e) => {
          e.preventDefault();
          main.current?.focus();
        }}
      >
        Skip to main content
      </a>
      {desktop ? (
        <aside
          ref={rail}
          className={`sticky top-0 h-dvh shrink-0 overflow-y-auto border-r border-border bg-muted motion-safe:transition-[width] ${compact ? "w-20" : "w-64"}`}
        >
          <Sidebar groups={groups} footer={footer} compact={compact} />
        </aside>
      ) : (
        <Dialog
          drawer
          headingVisual={<BrandLogo size={36} />}
          open={open}
          title="Workspace navigation"
          onClose={() => setOpen(false)}
        >
          <Sidebar
            mobile
            groups={groups}
            footer={footer}
            onSelect={() => setOpen(false)}
          />
        </Dialog>
      )}
      <div className="min-w-0 flex-1">
        <Topbar
          desktop={desktop}
          trigger={trigger}
          compact={compact}
          context={context}
          actions={actions}
          toggle={() => (desktop ? setCompact((v) => !v) : setOpen(true))}
        />
        <main
          id={id}
          ref={main}
          tabIndex={-1}
          className="py-6 outline-offset-[-4px] md:py-8"
        >
          <Container>{children}</Container>
        </main>
      </div>
    </div>
  );
}
