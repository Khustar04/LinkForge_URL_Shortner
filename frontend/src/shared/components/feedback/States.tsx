import type { ReactNode } from "react";
import { Button } from "../actions/Button";
import { Card } from "../display/Display";

type EmptyProps = {
  heading: string;
  description: string;
  visual?: ReactNode;
  primary?: ReactNode;
  secondary?: ReactNode;
};
export function EmptyState({
  heading,
  description,
  visual,
  primary,
  secondary,
}: EmptyProps) {
  return (
    <Card className="flex flex-col items-center justify-center text-center">
      {visual && (
        <div className="w-32 max-w-full rounded-xl bg-muted p-2 ring-1 ring-border">
          {visual}
        </div>
      )}
      <div>
        <h3 className="text-xl font-bold">{heading}</h3>
        <p className="mt-2 max-w-prose text-secondary">{description}</p>
      </div>
      {(primary || secondary) && (
        <div className="flex w-full flex-wrap justify-center gap-3">
          {primary}
          {secondary}
        </div>
      )}
    </Card>
  );
}
const messages = {
  offline: ["Connection interrupted", "Check your connection and try again."],
  unavailable: [
    "Temporarily unavailable",
    "Please try again in a few minutes.",
  ],
  missing: ["Page unavailable", "This page may have moved or been removed."],
  unexpected: ["Something went wrong", "We couldn’t finish this request."],
};
// Map failures to reviewed copy. Never render response bodies or exception messages.
export function ErrorState({
  reason = "unexpected",
  onRetry,
}: {
  reason?: keyof typeof messages;
  onRetry?: () => void;
}) {
  const [heading, description] = messages[reason];
  return (
    <Card>
      <div role="alert">
        <p className="mb-2 text-sm font-bold text-danger">Error</p>
        <h3 className="text-xl font-bold">{heading}</h3>
        <p className="mt-2 text-secondary">{description}</p>
      </div>
      {onRetry && <Button onClick={onRetry}>Try again</Button>}
    </Card>
  );
}
