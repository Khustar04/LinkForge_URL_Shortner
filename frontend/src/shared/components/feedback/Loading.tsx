import type { CSSProperties } from "react";
const shapes = {
  text: "h-4 w-full rounded-full",
  rectangle: "h-28 w-full rounded-md",
  circle: "size-11 rounded-full",
  card: "h-44 w-full rounded-xl",
};
export function Skeleton({
  shape = "text",
  width,
  height,
}: {
  shape?: keyof typeof shapes;
  width?: CSSProperties["width"];
  height?: CSSProperties["height"];
}) {
  return (
    <span
      aria-hidden
      className={`lf-skeleton block max-w-full ${shapes[shape]}`}
      style={{ width, height }}
    />
  );
}
const sizes = { sm: "size-4", md: "size-6", lg: "size-9" };
type Spin = { size?: keyof typeof sizes } & (
  { decorative: true; label?: never } | { decorative?: false; label: string }
);
export function Spinner({ size = "md", decorative, label }: Spin) {
  return (
    <span
      role={decorative ? undefined : "status"}
      aria-hidden={decorative}
      className={`inline-flex ${decorative ? "text-current" : "text-brand"} ${sizes[size]}`}
    >
      <span className="lf-spin size-full rounded-full border-2 border-r-transparent" />
      {!decorative && <span className="sr-only">{label}</span>}
    </span>
  );
}
export function ProgressBar({
  label,
  value,
}: {
  label: string;
  value?: number;
}) {
  const percent =
    value !== undefined && Number.isFinite(value)
      ? Math.min(100, Math.max(0, value))
      : undefined;
  return (
    <div className="space-y-2 text-sm wrap-anywhere">
      <div className="flex justify-between gap-2">
        <span>{label}</span>
        {percent !== undefined && <span>{Math.round(percent)}%</span>}
      </div>
      <div
        role="progressbar"
        aria-label={label}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={percent}
        className="h-2 overflow-hidden rounded-full bg-brand/15"
      >
        <div
          className={`h-full rounded-full bg-brand ${percent === undefined ? "lf-indeterminate w-1/3" : ""}`}
          style={{ width: percent === undefined ? undefined : percent + "%" }}
        />
      </div>
    </div>
  );
}
