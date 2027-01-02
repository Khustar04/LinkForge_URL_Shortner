import type { ReactNode } from "react";
import { IconButton } from "../actions/Button";
const tones = {
  info: ["bg-info text-ink", "i", "Information"],
  success: ["bg-mint text-on-mint", "✓", "Success"],
  warning: ["bg-caution text-on-caution", "!", "Warning"],
  error: ["bg-danger/10 text-danger", "×", "Error"],
} as const;
export type Tone = keyof typeof tones;
type Props = {
  tone: Tone;
  title?: string;
  description?: string;
  icon?: ReactNode;
  action?: ReactNode;
  onDismiss?: () => void;
  announce?: boolean;
};
function Notice({
  tone,
  title,
  description,
  icon,
  action,
  onDismiss,
  announce = true,
  banner = false,
}: Props & { banner?: boolean }) {
  const [color, symbol, name] = tones[tone];
  return (
    <div
      className={`flex min-w-0 flex-wrap items-center gap-3 rounded-md border border-border p-4 ${banner ? color : "bg-card text-ink"}`}
    >
      <div
        role={announce ? (tone === "error" ? "alert" : "status") : undefined}
        className="flex min-w-0 flex-[1_1_11rem] items-start gap-3 wrap-anywhere"
      >
        {icon !== null && (
          <span
            aria-hidden
            className={`grid size-9 shrink-0 place-items-center rounded-full font-bold ${banner ? "bg-card text-ink" : color}`}
          >
            {icon ?? symbol}
          </span>
        )}
        <div className="min-w-0 text-sm">
          <span className="sr-only">{name}: </span>
          {title && (
            <strong
              className={
                tone === "error"
                  ? "block font-display text-danger"
                  : "block font-display"
              }
            >
              {title}
            </strong>
          )}
          {description && <p>{description}</p>}
        </div>
      </div>
      {action}
      {onDismiss && (
        <IconButton
          label={"Dismiss " + name.toLowerCase()}
          variant="outline"
          className="ml-auto text-ink"
          onClick={onDismiss}
        >
          ×
        </IconButton>
      )}
    </div>
  );
}
export function Alert(props: Props) {
  return <Notice {...props} />;
}
export function Banner(props: Props) {
  return <Notice {...props} banner />;
}
