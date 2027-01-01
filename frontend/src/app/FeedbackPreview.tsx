import { useState, useEffect } from "react";
import { Button } from "../shared/components/actions/Button";
import { Dialog, AlertDialog } from "../shared/components/overlay/Dialog";
import { Tooltip } from "../shared/components/overlay/Tooltip";
import { Alert, Banner } from "../shared/components/feedback/Notice";
import {
  Skeleton,
  Spinner,
  ProgressBar,
} from "../shared/components/feedback/Loading";
import { EmptyState, ErrorState } from "../shared/components/feedback/States";
import { useToast } from "../shared/components/feedback/Toast";
import { Card } from "../shared/components/display/Display";
import { Illustration } from "../shared/components/Illustration";
import { illustrations } from "../shared/assets/illustrations";

import { Select } from "../shared/components/forms/Fields";

const examples = [
  [
    "No matches",
    "Try clearing a filter or changing your search.",
    "Clear filters",
    "capsule",
  ],
  [
    "Welcome to your workspace",
    "Start with a destination you want to share.",
    "Get started",
    "portal",
  ],
  [
    "No links yet",
    "Your saved links will appear here.",
    "Create a link",
    "capsule",
  ],
  [
    "No search results",
    "Check the spelling or try searching for a shorter part of the destination address.",
    "Clear search",
    "capsule",
  ],
  [
    "No analytics yet",
    "Visit counts will appear after the first click.",
    "View links",
    "analytics",
  ],
  [
    "No visits in this range",
    "Choose a longer date range to check for earlier visits.",
    "Change dates",
    "analytics",
  ],
] as const;

export function FeedbackPreview() {
  const [example, setExample] = useState(0);
  const [heading, description, action, artwork] =
    examples[example] ?? examples[0];
  const [mode, setMode] = useState<"details" | "clear" | "save" | null>(null);
  const [pending, setPending] = useState(false);
  const [visible, setVisible] = useState(true);
  const notify = useToast();
  const close = () => setMode(null);
  useEffect(() => {
    if (!pending) return;
    const timer = setTimeout(() => {
      setPending(false);
      setMode(null);
      notify({ tone: "success", message: "Example complete" });
    }, 1800);
    return () => clearTimeout(timer);
  }, [pending, notify]);
  return (
    <section
      aria-label="Feedback showcase"
      className="space-y-5 bg-surface py-6"
    >
      <h2 className="text-headline-lg">Feedback &amp; interaction</h2>
      <p className="text-secondary">
        Interactive examples only. No data is changed.
      </p>
      <Card header="Dialogs and cues">
        <div className="flex flex-wrap gap-3">
          <Button onClick={() => setMode("details")}>View details</Button>
          <Button variant="secondary" onClick={() => setMode("save")}>
            Save example
          </Button>
          <Button variant="outline" onClick={() => setMode("clear")}>
            Clear draft
          </Button>
          <Tooltip text="Actions here affect this preview only.">
            <Button variant="ghost">About examples</Button>
          </Tooltip>
        </div>
      </Card>
      <Dialog
        title="Example details"
        description="A local interaction preview."
        open={mode === "details"}
        onClose={close}
        footer={
          <Tooltip text="Return to the preview">
            <Button onClick={close}>Done</Button>
          </Tooltip>
        }
      >
        Use Escape or either close action to return.
      </Dialog>
      <AlertDialog
        open={mode === "clear" || mode === "save"}
        destructive={mode === "clear"}
        title={mode === "clear" ? "Clear this draft?" : "Save this example?"}
        description={
          mode === "clear"
            ? "Any changes in this example will be lost. This cannot be undone."
            : "Confirm to preview the pending state."
        }
        onClose={close}
        pending={pending}
        confirmLabel={mode === "clear" ? "Clear draft" : "Save"}
        onConfirm={() => setPending(true)}
      />
      <div className="grid gap-4 md:grid-cols-2">
        <Alert
          tone="success"
          title="Preview ready"
          description="The example is ready to explore."
        />
        <Alert
          tone="error"
          title="Couldn’t save"
          description="Check the fields and try again."
        />
        {visible ? (
          <Banner
            tone="info"
            title="Preview mode"
            description="Very-long-example-reference-without-breakpoints-1234567890"
            onDismiss={() => setVisible(false)}
          />
        ) : (
          <Button onClick={() => setVisible(true)}>Restore banner</Button>
        )}
        <Banner
          tone="warning"
          title="Unsaved changes"
          action={
            <Button
              variant="outline"
              className="text-ink"
              onClick={() => setMode("save")}
            >
              Review
            </Button>
          }
        />
      </div>
      <Card header="Toast notifications">
        <div className="flex flex-wrap gap-2">
          {(["success", "info", "warning", "error"] as const).map((tone) => (
            <Button
              key={tone}
              size="sm"
              variant="outline"
              onClick={() => notify({ tone, message: "Example " + tone })}
            >
              Show {tone}
            </Button>
          ))}
        </div>
      </Card>
      <div className="grid gap-4 md:grid-cols-2">
        <Card header="Loading placeholders">
          <div className="flex items-center gap-3">
            <Skeleton shape="circle" />
            <div className="flex-1 space-y-2">
              <Skeleton />
              <Skeleton width="65%" />
            </div>
          </div>
          <div className="grid grid-cols-2 gap-3">
            <Skeleton shape="card" height={88} />
            <Skeleton shape="rectangle" height={88} />
          </div>
        </Card>
        <Card header="Progress">
          <div className="flex flex-wrap items-center gap-4">
            {(["sm", "md", "lg"] as const).map((size) => (
              <Spinner key={size} size={size} label="Loading" />
            ))}
            <Button loading>Saving</Button>
          </div>
          <ProgressBar label="Example transfer" value={65} />
          <ProgressBar label="Preparing" />
        </Card>
        <EmptyState
          heading={heading}
          description={description}
          visual={<Illustration {...illustrations[artwork]} decorative />}
          primary={
            <Button
              onClick={() => notify({ tone: "info", message: "Example reset" })}
            >
              {action}
            </Button>
          }
          secondary={
            <Button variant="secondary" onClick={() => setMode("details")}>
              Help
            </Button>
          }
        />
        <ErrorState
          reason="offline"
          onRetry={() => notify({ tone: "info", message: "Retry example" })}
        />
      </div>
      <label className="block space-y-2">
        <span>Empty state example</span>
        <Select
          value={example}
          onChange={(event) => setExample(event.currentTarget.selectedIndex)}
        >
          {examples.map(([name], index) => (
            <option key={name} value={index}>
              {name}
            </option>
          ))}
        </Select>
      </label>
    </section>
  );
}
