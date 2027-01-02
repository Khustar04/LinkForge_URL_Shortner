type BrandProps = { monochrome?: boolean; size?: number };

// Board 01 provides separate capsule geometry for the one-color mark.
export function BrandMark({
  monochrome,
  size = 40,
  decorative = false,
}: BrandProps & { decorative?: boolean }) {
  const label = decorative ? undefined : "LinkForge";
  if (!monochrome)
    return (
      <img
        src="/favicon.svg"
        alt={label ?? ""}
        width={size}
        height={size}
        className="shrink-0"
      />
    );
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 28 28"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.8"
      role={decorative ? undefined : "img"}
      aria-label={label}
      aria-hidden={decorative}
      className="shrink-0"
    >
      <rect x="3" y="9" width="13" height="10" rx="5" />
      <rect x="12" y="9" width="13" height="10" rx="5" />
    </svg>
  );
}

export function BrandLogo(props: BrandProps) {
  return (
    <span className="inline-flex items-center gap-2 font-display text-xl font-extrabold tracking-tight">
      <BrandMark {...props} decorative />
      LinkForge
    </span>
  );
}

export function BrandLockup(props: BrandProps) {
  return (
    <span className="inline-flex flex-col items-start gap-2">
      <BrandLogo {...props} />
      <span className="text-sm">Small links. Big possibilities.</span>
    </span>
  );
}
