import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { ToastProvider } from "../shared/components/feedback/Toast";
import { ComponentPreview } from "./ComponentPreview";

const original = Object.getOwnPropertyDescriptor(navigator, "clipboard");
afterEach(() => {
  if (original) Object.defineProperty(navigator, "clipboard", original);
  else Reflect.deleteProperty(navigator, "clipboard");
});

function setup(clipboard?: Pick<Clipboard, "writeText">) {
  const user = userEvent.setup();
  Object.defineProperty(navigator, "clipboard", {
    configurable: true,
    value: clipboard,
  });
  render(
    <ToastProvider>
      <ComponentPreview />
    </ToastProvider>,
  );
  const button = screen.getByRole("button", { name: "Copy example URL" });
  return { button, user };
}

it("copies the exact displayed URL by keyboard and waits for completion before reporting success", async () => {
  const pending = Promise.withResolvers<void>();
  const writeText = vi.fn(() => pending.promise);
  const { button, user } = setup({ writeText });
  button.focus();
  await user.keyboard("{Enter} ");
  expect(writeText).toHaveBeenCalledOnce();
  expect(writeText).toHaveBeenCalledWith(
    screen.getByText("https://example.com/LinkForge").textContent,
  );
  expect(screen.queryByText("Link copied")).toBeNull();
  await act(async () => {
    pending.resolve();
    await pending.promise;
  });
  expect(
    screen.getByText("Link copied").closest("[aria-live]"),
  ).toHaveAttribute("aria-live", "polite");
  expect(button).toHaveFocus();
});

it("replaces an earlier success with accessible manual-copy guidance when permission is denied", async () => {
  const writeText = vi
    .fn<Clipboard["writeText"]>()
    .mockResolvedValueOnce(undefined)
    .mockRejectedValueOnce(
      new DOMException("Private diagnostic", "NotAllowedError"),
    );
  const { button, user } = setup({ writeText });
  await user.click(button);
  expect(screen.getByText("Link copied")).toBeVisible();
  await user.keyboard(" ");
  expect(writeText).toHaveBeenCalledTimes(2);
  expect(
    screen.getByText(/copy it manually/).closest("[aria-live]"),
  ).toHaveAttribute("aria-live", "assertive");
  expect(screen.queryByText("Link copied")).toBeNull();
  expect(screen.queryByText(/Private diagnostic/)).toBeNull();
});

it("never announces success when the clipboard API is unavailable", async () => {
  const { button, user } = setup();
  await user.click(button);
  expect(screen.getByText(/copy it manually/)).toBeVisible();
  expect(screen.queryByText("Link copied")).toBeNull();
});
