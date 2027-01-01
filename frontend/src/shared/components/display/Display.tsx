import { useState, type ComponentPropsWithRef, type ReactNode } from "react";
const surfaces = {
  plain: "bg-card",
  muted: "bg-muted",
  lavender: "bg-brand-container",
  mint: "bg-mint text-on-mint",
  peach: "bg-peach text-on-peach",
  blue: "bg-info",
};
type CardProps = ComponentPropsWithRef<"div"> & {
  surface?: keyof typeof surfaces;
  header?: ReactNode;
  footer?: ReactNode;
};
export function Card({
  surface = "plain",
  header,
  footer,
  children,
  className = "",
  ...props
}: CardProps) {
  return (
    <div
      {...props}
      className={`min-w-0 space-y-4 rounded-xl border border-border p-4 wrap-anywhere sm:p-6 ${surfaces[surface]} ${className}`}
    >
      {header != null && (
        <div className="font-display text-lg font-bold">{header}</div>
      )}
      {children}
      {footer != null && <div>{footer}</div>}
    </div>
  );
}
const tones = {
  neutral: "bg-muted text-ink",
  primary: "bg-brand-container text-ink",
  success: "bg-mint text-on-mint",
  warning: "bg-caution text-on-caution",
  error: "bg-error text-on-status",
  info: "bg-info text-ink",
};
export function Badge({
  tone = "neutral",
  children,
  className = "",
  ...props
}: ComponentPropsWithRef<"span"> & {
  tone?: keyof typeof tones;
  children: string;
}) {
  return (
    <span
      {...props}
      className={`inline-flex max-w-full items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold wrap-anywhere ${tones[tone]} ${className}`}
    >
      {children}
    </span>
  );
}
type MetricProps = {
  label: string;
  value?: number | string | null;
  description?: string;
  icon?: ReactNode;
  surface?: keyof typeof surfaces;
};
export function MetricCard({
  label,
  value,
  description,
  icon,
  surface = "plain",
}: MetricProps) {
  return (
    <Card surface={surface}>
      <dl className="space-y-2 sm:space-y-5">
        <dt className="flex items-center justify-between gap-2 text-sm font-semibold sm:min-h-10">
          {label}
          {icon && (
            <span
              aria-hidden
              className="shrink-0 rounded-full bg-card p-2 text-ink"
            >
              {icon}
            </span>
          )}
        </dt>
        <dd className="font-display text-2xl font-extrabold tabular-nums sm:text-headline-lg">
          {value == null ||
          value === "" ||
          (typeof value === "number" && !Number.isFinite(value))
            ? "No data"
            : value}
        </dd>
      </dl>
      {description && <p className="text-sm">{description}</p>}
    </Card>
  );
}
export function Divider({
  vertical = false,
  decorative = false,
}: {
  vertical?: boolean;
  decorative?: boolean;
}) {
  return vertical ? (
    <div
      role={decorative ? undefined : "separator"}
      aria-orientation={decorative ? undefined : "vertical"}
      aria-hidden={decorative}
      className="min-h-6 w-px self-stretch bg-border-strong"
    />
  ) : (
    <hr aria-hidden={decorative} className="border-border-strong" />
  );
}
function first(text: string) {
  const segmenter = new Intl.Segmenter(undefined, { granularity: "grapheme" });
  return segmenter.segment(text)[Symbol.iterator]().next().value?.segment ?? "";
}
export function Avatar({
  name,
  src,
  decorative = false,
}: {
  name: string;
  src?: string;
  decorative?: boolean;
}) {
  const [failed, setFailed] = useState<string>();
  const words = name.trim().split(/\s+/);
  const initials =
    first(words[0] ?? "") + (words.length > 1 ? first(words.at(-1) ?? "") : "");
  const local =
    src &&
    src !== failed &&
    /^\/(?!\/)[a-zA-Z0-9_./-]+\.(png|jpe?g|webp|avif)$/i.test(src) &&
    !src.includes("..");
  return (
    <span
      className="inline-grid size-11 shrink-0 place-items-center overflow-hidden rounded-full bg-brand-container text-sm font-bold text-ink"
      role={decorative ? undefined : "img"}
      aria-hidden={decorative}
      aria-label={decorative ? undefined : name.trim() || "Unknown user"}
    >
      {local ? (
        <img
          alt=""
          width={44}
          height={44}
          className="size-full object-cover"
          src={src}
          onError={() => setFailed(src)}
        />
      ) : (
        initials.toUpperCase() || "?"
      )}
    </span>
  );
}
