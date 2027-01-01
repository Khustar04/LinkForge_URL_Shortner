import { NavLink } from "react-router";
import type { ReactNode } from "react";
import { BrandLogo, BrandMark } from "../Brand";
import { Tooltip } from "../overlay/Tooltip";
import { Divider, Badge } from "../display/Display";
export type Destination = { label: string; icon: ReactNode; badge?: string } & (
  { to: string; disabled?: false } | { disabled: true; to?: never }
);
export type Navigation = {
  groups: readonly (readonly Destination[])[];
  footer?: ((compact: boolean) => ReactNode) | undefined;
};
export function Sidebar({
  groups,
  footer,
  compact = false,
  mobile = false,
  onSelect,
}: Navigation & {
  compact?: boolean;
  mobile?: boolean;
  onSelect?: () => void;
}) {
  return (
    <div
      className={`flex flex-col gap-6 ${mobile ? "min-h-[calc(100dvh-7rem)]" : "min-h-full px-3 py-5"}`}
    >
      {!mobile && (
        <div
          className={`flex min-h-11 items-center ${compact ? "justify-center" : "pl-3"}`}
        >
          {compact ? <BrandMark /> : <BrandLogo />}
        </div>
      )}
      <nav
        aria-label={mobile ? "Mobile workspace" : "Workspace"}
        className="space-y-4"
      >
        {groups.map((links, i) => (
          <div key={i} className="space-y-2">
            {i > 0 && <Divider decorative />}
            {links.map((item) => {
              const content = (
                <>
                  <span className="shrink-0" aria-hidden>
                    {item.icon}
                  </span>
                  {!compact && (
                    <>
                      <span className="min-w-0 wrap-anywhere">
                        {item.label}
                      </span>
                      {item.badge && (
                        <span className="ml-auto">
                          <Badge tone="success">{item.badge}</Badge>
                        </span>
                      )}
                    </>
                  )}
                </>
              );
              const base =
                "lf-nav flex min-h-12 items-center gap-3 rounded-xl px-3 text-sm font-medium motion-safe:transition-colors " +
                (compact ? "justify-center" : "");
              const link = item.disabled ? (
                <span
                  role="link"
                  aria-label={item.label}
                  aria-disabled="true"
                  className={base + " text-secondary"}
                >
                  {content}
                </span>
              ) : (
                <NavLink
                  end
                  aria-label={compact ? item.label : undefined}
                  className={
                    base +
                    " hover:bg-card aria-[current=page]:bg-brand-container aria-[current=page]:font-bold"
                  }
                  to={item.to}
                  onClick={(event) => {
                    if (
                      event.button === 0 &&
                      !event.ctrlKey &&
                      !event.metaKey &&
                      !event.altKey &&
                      !event.shiftKey
                    )
                      onSelect?.();
                  }}
                >
                  {content}
                </NavLink>
              );
              return compact ? (
                <div key={item.label} className="flex justify-center">
                  <Tooltip text={item.label}>{link}</Tooltip>
                </div>
              ) : (
                <div key={item.label}>{link}</div>
              );
            })}
          </div>
        ))}
      </nav>
      {footer && (
        <div className="mt-auto border-t border-border pt-4">
          {footer(compact)}
        </div>
      )}
    </div>
  );
}
