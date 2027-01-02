import { act, render, screen, fireEvent } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import userEvent from "@testing-library/user-event";
import { it, expect, vi, beforeAll, afterAll } from "vitest";
import { AppShell } from "./AppShell";
import {
  Grid,
  Stack,
  PageHeader,
  SectionHeader,
} from "../shared/components/layout/Layout";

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
function setup(matches = true) {
  const media = Object.assign(new EventTarget(), { matches });
  vi.stubGlobal("matchMedia", () => media);
  const view = render(
    <MemoryRouter>
      <AppShell
        context="Example workspace"
        actions={<button>Options</button>}
        groups={[
          [
            { label: "Overview", icon: "O", to: "/" },
            { label: "Samples", icon: "S", to: "/samples" },
          ],
          [{ label: "Offline", icon: "X", disabled: true }],
        ]}
      >
        <Stack gap={6}>
          <PageHeader title="Long heading for the current example" />
          <Grid>
            <SectionHeader title="Collection" />
            <SectionHeader
              level={3}
              title="Nested"
              actions={<button>Details</button>}
            />
          </Grid>
        </Stack>
      </AppShell>
    </MemoryRouter>,
  );
  return {
    ...view,
    user: userEvent.setup(),
    resize: (matches: boolean) =>
      act(() => {
        media.matches = matches;
        media.dispatchEvent(Object.assign(new Event("change"), { matches }));
      }),
  };
}
const button = (name: string) => screen.getByRole("button", { name });
it("exposes the skip link before navigation and composes a semantic page", async () => {
  const { user } = setup();
  await user.tab();
  expect(screen.getByText("Skip to main content")).toHaveFocus();
  await user.keyboard("{Enter}");
  expect(screen.getByRole("main")).toHaveFocus();
  expect(screen.getByRole("banner")).toContainElement(button("Options"));
  expect(screen.getByRole("heading", { level: 1 })).toHaveTextContent(
    "Long heading",
  );
  expect(screen.getByRole("heading", { level: 2 })).toHaveTextContent(
    "Collection",
  );
  expect(screen.getByRole("heading", { level: 3 })).toHaveTextContent("Nested");
  expect(button("Details")).toBeEnabled();
});
it("preserves real link targets and active state in compact mode", async () => {
  const { user } = setup();
  expect(screen.getByRole("link", { name: "Overview" })).toHaveAttribute(
    "aria-current",
    "page",
  );
  const unavailable = screen.getByRole("link", { name: "Offline" });
  expect(unavailable).not.toHaveAttribute("href");
  expect(unavailable).toHaveAttribute("aria-disabled", "true");
  await user.click(button("Collapse sidebar"));
  const link = screen.getByRole("link", { name: "Samples" });
  expect(link).toHaveAttribute("href", "/samples");
  await user.click(link);
  expect(link).toHaveAttribute("aria-current", "page");
  await user.click(button("Expand sidebar"));
  expect(screen.getByText("Samples")).toBeVisible();
});
it("dismisses the drawer on route selection and focuses the destination", async () => {
  const { user } = setup(false);
  expect(screen.queryByRole("dialog")).toBeNull();
  await user.click(button("Open navigation"));
  expect(
    screen.getByRole("dialog", { name: "Workspace navigation" }),
  ).toBeVisible();
  await user.click(screen.getByRole("link", { name: "Samples" }));
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.getByRole("main")).toHaveFocus();
});
it("restores focus after cancel and changes modes without retaining a drawer", async () => {
  const { user, resize, unmount } = setup(false);
  await user.click(button("Open navigation"));
  fireEvent(
    screen.getByRole("dialog"),
    new Event("cancel", { cancelable: true }),
  );
  expect(button("Open navigation")).toHaveFocus();
  await user.click(button("Open navigation"));
  resize(true);
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(button("Collapse sidebar")).toHaveFocus();
  screen.getByRole("link", { name: "Samples" }).focus();
  resize(false);
  expect(button("Open navigation")).toHaveFocus();
  expect(screen.queryByRole("navigation")).toBeNull();
  unmount();
  resize(true);
});
