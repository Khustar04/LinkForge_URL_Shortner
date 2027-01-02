import { render, screen, fireEvent } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { it, expect, vi, beforeAll, afterAll } from "vitest";
import { AlertDialog, Dialog } from "./Dialog";
// jsdom has no modal top layer. Real focus containment is exercised by verify-feedback.
beforeAll(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
});
afterAll(() => {
  Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
  Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
});
it("keeps visibility controlled and requests closure on native cancel", () => {
  const props = { title: "Read", description: "Details", onClose: vi.fn() };
  const { rerender } = render(
    <Dialog {...props} open>
      Body
    </Dialog>,
  );
  const dialog = screen.getByRole("dialog", { name: "Read" });
  expect(dialog).toHaveAccessibleDescription("Details");
  fireEvent(dialog, new Event("cancel", { cancelable: true }));
  expect(props.onClose).toHaveBeenCalledOnce();
  expect(dialog).toBeVisible();
  rerender(<Dialog {...props} open={false} />);
  expect(screen.queryByRole("dialog")).toBeNull();
});
it("starts destructive confirmation on cancel and never confirms on cancellation", async () => {
  const onConfirm = vi.fn(),
    onClose = vi.fn(),
    user = userEvent.setup();
  render(
    <AlertDialog
      open
      title="Clear?"
      confirmLabel="Clear"
      destructive
      pending={false}
      onConfirm={onConfirm}
      onClose={onClose}
    />,
  );
  expect(screen.getByText("Cancel").closest("button")).toHaveFocus();
  await user.keyboard("{Enter}");
  expect(onClose).toHaveBeenCalledOnce();
  expect(onConfirm).not.toHaveBeenCalled();
});
it("keeps pending focus visible and returns to cancel after a rejected action", () => {
  const props = {
    open: true,
    title: "Remove?",
    confirmLabel: "Remove",
    destructive: true,
    onConfirm: vi.fn(),
    onClose: vi.fn(),
  };
  const { rerender } = render(<AlertDialog {...props} pending={false} />);
  rerender(<AlertDialog {...props} pending />);
  expect(screen.getByRole("heading")).toHaveFocus();
  expect(screen.getByRole("status")).toHaveTextContent("Working");
  rerender(<AlertDialog {...props} pending={false} />);
  expect(screen.getByRole("button", { name: "Cancel" })).toHaveFocus();
  expect(screen.queryByRole("status")).toBeNull();
});
it("blocks repeated confirmation and dismissal during pending work", async () => {
  const props = {
      open: true,
      title: "Save?",
      confirmLabel: "Save",
      onConfirm: vi.fn(),
      onClose: vi.fn(),
    },
    user = userEvent.setup();
  const { rerender } = render(<AlertDialog {...props} pending={false} />);
  await user.click(screen.getByText("Save"));
  rerender(<AlertDialog {...props} pending />);
  await user.click(screen.getByRole("button", { name: "Save", busy: true }));
  fireEvent(screen.getByRole("alertdialog"), new Event("cancel"));
  expect(props.onConfirm).toHaveBeenCalledOnce();
  expect(props.onClose).not.toHaveBeenCalled();
});
