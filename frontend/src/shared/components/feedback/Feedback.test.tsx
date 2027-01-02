import { render, screen, fireEvent, act } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { it, expect, vi } from "vitest";
import { ToastProvider, useToast } from "./Toast";
import { Alert, Banner } from "./Notice";
import { Spinner, Skeleton, ProgressBar } from "./Loading";
import { EmptyState, ErrorState } from "./States";

function Trigger() {
  const notify = useToast();
  return (
    <>
      {(["success", "info", "warning", "error"] as const).map((tone) => (
        <button
          key={tone}
          onClick={() =>
            notify({
              tone,
              message: tone + " notice",
              duration: tone === "error" ? 0 : 1000,
            })
          }
        >
          {tone}
        </button>
      ))}
    </>
  );
}
function setup() {
  render(
    <ToastProvider>
      <Trigger />
    </ToastProvider>,
  );
  return (name: string) =>
    fireEvent.click(screen.getByRole("button", { name }));
}
it("bounds the stack, merges visible duplicates and announces urgent messages separately", () => {
  const send = setup();
  send("success");
  send("info");
  send("info");
  send("warning");
  expect(screen.getAllByText(/ notice$/)).toHaveLength(3);
  expect(screen.getByText("success notice")).toBeVisible();
  send("error");
  expect(screen.queryByText("success notice")).toBeNull();
  expect(
    screen.getByText("error notice").closest("[aria-live]"),
  ).toHaveAttribute("aria-live", "assertive");
  expect(
    screen.getByText("info notice").closest("[aria-live]"),
  ).toHaveAttribute("aria-live", "polite");
});
it("pauses for pointer and focus together and resumes only the remaining duration", () => {
  vi.useFakeTimers();
  const send = setup();
  send("info");
  const close = screen.getByRole("button", { name: "Dismiss information" });
  const tick = (ms: number) =>
    act(() => {
      vi.advanceTimersByTime(ms);
    });
  tick(400);
  fireEvent.mouseEnter(close);
  fireEvent.focus(close);
  fireEvent.mouseLeave(close);
  tick(1500);
  expect(close).toBeVisible();
  fireEvent.blur(close);
  tick(599);
  expect(close).toBeVisible();
  tick(1);
  expect(close).not.toBeInTheDocument();
});
it("leaves persistent notifications in place until dismissed without moving focus on arrival", () => {
  vi.useFakeTimers();
  const send = setup();
  const trigger = screen.getByText("error");
  trigger.focus();
  send("error");
  act(() => {
    vi.advanceTimersByTime(60000);
  });
  expect(trigger).toHaveFocus();
  send("Dismiss error");
  expect(screen.queryByText("error notice")).toBeNull();
});
it("separates live copy from interactive alert actions", async () => {
  const action = vi.fn(),
    dismiss = vi.fn(),
    user = userEvent.setup();
  render(
    <>
      <Alert
        tone="error"
        title="Failed"
        action={<button onClick={action}>Retry</button>}
      />
      <Banner tone="warning" description="Check" onDismiss={dismiss} />
    </>,
  );
  expect(screen.getByRole("alert")).toHaveTextContent("Failed");
  expect(screen.getByRole("alert")).not.toHaveTextContent("Retry");
  expect(screen.getByRole("status")).toHaveTextContent("Check");
  await user.click(screen.getByText("Retry"));
  await user.click(screen.getByLabelText("Dismiss warning"));
  expect(action).toHaveBeenCalledOnce();
  expect(dismiss).toHaveBeenCalledOnce();
});
it("hides placeholder geometry and exposes one loading status", () => {
  const { container } = render(
    <>
      <Skeleton shape="circle" width={40} />
      <Spinner decorative />
      <Spinner label="Reading" />
    </>,
  );
  expect(container.firstChild).toHaveAttribute("aria-hidden", "true");
  expect(screen.getByRole("status")).toHaveTextContent("Reading");
});
it("clamps finite progress and omits aria-valuenow for unknown totals", () => {
  const { rerender } = render(<ProgressBar label="Loading" value={-1} />);
  const bar = screen.getByRole("progressbar", { name: "Loading" });
  expect(bar).toHaveAttribute("aria-valuenow", "0");
  rerender(<ProgressBar label="Loading" value={121} />);
  expect(bar).toHaveAttribute("aria-valuenow", "100");
  rerender(<ProgressBar label="Loading" value={Number.NaN} />);
  expect(bar).not.toHaveAttribute("aria-valuenow");
});
it("distinguishes urgent errors from polite warnings without relying on color", () => {
  render(
    <>
      <Alert tone="error" title="Invalid" />
      <Banner tone="warning" title="Unsaved" />
    </>,
  );
  expect(screen.getByRole("alert")).toHaveTextContent("Error: Invalid");
  expect(screen.getByRole("status")).toHaveTextContent("Warning: Unsaved");
});
it("offers only the supplied recovery actions", async () => {
  const retry = vi.fn(),
    reset = vi.fn(),
    user = userEvent.setup();
  const { rerender } = render(
    <>
      <EmptyState
        heading="No results"
        description="Search again"
        primary={<button onClick={reset}>Reset</button>}
      />
      <ErrorState onRetry={retry} />
    </>,
  );
  await user.click(screen.getByText("Reset"));
  await user.click(screen.getByText("Try again"));
  expect(retry).toHaveBeenCalledOnce();
  expect(reset).toHaveBeenCalledOnce();
  rerender(<ErrorState reason="missing" />);
  expect(screen.queryByRole("button")).toBeNull();
  expect(screen.getByRole("alert")).toHaveTextContent("Page unavailable");
});
