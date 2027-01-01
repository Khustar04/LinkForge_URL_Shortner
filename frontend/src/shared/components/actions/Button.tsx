import type { ComponentPropsWithRef, ReactNode } from "react";
import { Spinner } from "../feedback/Loading";

const variants = {
  primary: "bg-brand text-action-ink enabled:hover:bg-brand-hover",
  secondary: "bg-brand-container text-ink enabled:hover:shadow-card",
  outline: "border border-border-strong bg-card enabled:hover:bg-muted",
  ghost: "enabled:hover:bg-muted",
  destructive: "bg-error text-on-status enabled:hover:shadow-card",
};
const sizes = {
  sm: "min-h-11 px-4 text-sm",
  md: "min-h-12 px-5 text-sm",
  lg: "min-h-14 px-6 text-base",
};
type Props = ComponentPropsWithRef<"button"> & {
  variant?: keyof typeof variants;
  size?: keyof typeof sizes;
  loading?: boolean;
  fullWidth?: boolean;
  leading?: ReactNode;
  trailing?: ReactNode;
};
export function Button({
  type = "button",
  variant = "primary",
  size = "md",
  loading = false,
  disabled,
  leading,
  trailing,
  fullWidth,
  className = "",
  children,
  ...rest
}: Props) {
  return (
    <button
      {...rest}
      type={type}
      disabled={disabled || loading}
      aria-busy={loading || rest["aria-busy"]}
      className={`lf-action relative inline-flex min-w-11 max-w-full items-center justify-center rounded-full font-semibold disabled:cursor-not-allowed disabled:bg-muted disabled:text-ink/65 ${variants[variant]} ${sizes[size]} ${fullWidth ? "w-full" : ""} ${className}`}
    >
      <span
        className={`flex min-w-0 items-center justify-center gap-2 wrap-anywhere ${loading ? "opacity-0" : ""}`}
      >
        {leading && (
          <span aria-hidden className="shrink-0">
            {leading}
          </span>
        )}
        {children}
        {trailing && (
          <span aria-hidden className="shrink-0">
            {trailing}
          </span>
        )}
      </span>
      {loading && (
        <span aria-hidden className="absolute inline-flex">
          <Spinner decorative size="sm" />
        </span>
      )}
    </button>
  );
}
type IconProps = Omit<
  Props,
  "leading" | "trailing" | "fullWidth" | "aria-label" | "children"
> & { label: string; children: ReactNode };
export function IconButton({
  label,
  children,
  className = "",
  size = "sm",
  variant = "secondary",
  ...props
}: IconProps) {
  if (!label.trim()) throw Error("IconButton needs a label");
  return (
    <Button
      {...props}
      size={size}
      variant={variant}
      aria-label={label}
      className={`aspect-square px-0! ${className}`}
    >
      <span aria-hidden>{children}</span>
    </Button>
  );
}
