import type { ReactNode } from "react";
type Content = { children: ReactNode };
const gaps = { 2: "gap-2", 3: "gap-3", 4: "gap-4", 6: "gap-6", 8: "gap-8" };
const align = {
  start: "items-start",
  center: "items-center",
  stretch: "items-stretch",
  end: "items-end",
};
const justify = {
  start: "justify-start",
  between: "justify-between",
  center: "justify-center",
  end: "justify-end",
};
export function Container({
  children,
  full = false,
}: Content & { full?: boolean }) {
  return (
    <div
      className={`mx-auto w-full min-w-0 px-4 md:px-8 ${full ? "" : "max-w-6xl"}`}
    >
      {children}
    </div>
  );
}
export function Stack({
  children,
  row = false,
  wrap = false,
  gap = 4,
  items = "stretch",
  placement = "start",
}: Content & {
  row?: boolean;
  wrap?: boolean;
  gap?: keyof typeof gaps;
  items?: keyof typeof align;
  placement?: keyof typeof justify;
}) {
  return (
    <div
      className={`flex min-w-0 wrap-anywhere ${row ? "flex-row" : "flex-col"} ${wrap ? "flex-wrap" : ""} ${gaps[gap]} ${align[items]} ${justify[placement]}`}
    >
      {children}
    </div>
  );
}
export function Grid({
  children,
  gap = 4,
  columns = 2,
}: Content & { gap?: keyof typeof gaps; columns?: 2 | 4 }) {
  return (
    <div
      className={`grid min-w-0 grid-cols-1 wrap-anywhere md:grid-cols-2 ${columns === 4 ? "xl:grid-cols-4" : ""} ${gaps[gap]}`}
    >
      {children}
    </div>
  );
}
type Heading = { title: string; description?: string; actions?: ReactNode };
function HeadingRow({
  title,
  description,
  actions,
  level,
  metadata,
}: { level: 1 | 2 | 3 | 4; metadata?: ReactNode } & Heading) {
  const Tag =
    level === 1 ? "h1" : level === 2 ? "h2" : level === 3 ? "h3" : "h4";
  return (
    <Stack row wrap gap={3} items="center" placement="between">
      <div className="min-w-0 flex-[1_1_15rem]">
        <Tag
          className={
            level === 1
              ? "text-2xl font-extrabold tracking-tight md:text-headline-lg"
              : "text-lg font-bold"
          }
        >
          {title}
        </Tag>
        {description && (
          <p className="mt-1 text-sm text-secondary">{description}</p>
        )}
        {metadata}
      </div>
      {actions && (
        <Stack row wrap gap={2} items="center">
          {actions}
        </Stack>
      )}
    </Stack>
  );
}
export function PageHeader({
  breadcrumb,
  ...props
}: Heading & { breadcrumb?: ReactNode }) {
  return (
    <div className="space-y-3">
      {breadcrumb}
      <HeadingRow {...props} level={1} />
    </div>
  );
}
export function SectionHeader({
  level = 2,
  ...props
}: Heading & { level?: 2 | 3 | 4; metadata?: ReactNode }) {
  return <HeadingRow {...props} level={level} />;
}
