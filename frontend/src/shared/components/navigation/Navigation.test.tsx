import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { expect, it, vi } from "vitest";
import { Tabs } from "./Tabs";
import { Pagination } from "./Pagination";
import { DropdownMenu } from "./DropdownMenu";
import { Breadcrumb } from "./Breadcrumb";

const tabs = [
  { id: "one", label: "First", panel: "Alpha" },
  { id: "two", label: "Second", disabled: true, panel: "Beta" },
  { id: "three", label: "Third", panel: "Gamma" },
];
const tab = (name: string) => screen.getByRole("tab", { name });
const button = (name: string) => screen.getByRole("button", { name });
it("moves a single tab stop without selecting until Enter or Space", async () => {
  const user = userEvent.setup();
  render(<Tabs label="Views" tabs={tabs} />);
  await user.tab();
  await user.keyboard("{ArrowRight}");
  expect(tab("Third")).toHaveFocus();
  expect(tab("First")).toHaveAttribute("tabindex", "-1");
  expect(tab("Second")).toBeDisabled();
  expect(screen.getByRole("tabpanel")).toHaveTextContent("Alpha");
  await user.keyboard("{Enter}");
  expect(screen.getByRole("tabpanel", { name: "Third" })).toHaveAttribute(
    "id",
    tab("Third").getAttribute("aria-controls"),
  );
  await user.keyboard("{ArrowRight} ");
  expect(tab("First")).toHaveAttribute("aria-selected", "true");
  await user.keyboard("{End}");
  expect(tab("Third")).toHaveFocus();
  await user.keyboard("{Home}");
  expect(tab("First")).toHaveFocus();
});
it("requests immediate selection but leaves controlled state to the caller", async () => {
  const user = userEvent.setup(),
    change = vi.fn();
  const { rerender } = render(
    <Tabs label="Views" tabs={tabs} automatic value="one" onChange={change} />,
  );
  await user.tab();
  await user.keyboard("{ArrowLeft}");
  expect(change).toHaveBeenCalledWith("three");
  expect(tab("First")).toHaveAttribute("aria-selected", "true");
  rerender(
    <Tabs
      label="Views"
      tabs={tabs}
      automatic
      value="three"
      onChange={change}
    />,
  );
  expect(screen.getByRole("tabpanel")).toHaveTextContent("Gamma");
});
it("falls back to the first enabled panel on removal or disabling", () => {
  const { rerender } = render(
    <Tabs label="Views" tabs={tabs} defaultValue="three" />,
  );
  expect(screen.getByRole("tabpanel")).toHaveTextContent("Gamma");
  rerender(<Tabs label="Views" tabs={tabs.slice(0, 2)} />);
  expect(tab("First")).toHaveAttribute("aria-selected", "true");
  rerender(<Tabs label="Views" tabs={tabs} value="two" />);
  expect(tab("First")).toHaveAttribute("tabindex", "0");
  rerender(<Tabs label="Views" tabs={[]} />);
  expect(screen.queryByRole("tablist")).toBeNull();
});
it("orders breadcrumb links and ends with a non-interactive current page", () => {
  render(
    <MemoryRouter>
      <Breadcrumb
        parents={[
          { label: "Home", to: "/" },
          { label: "Links", to: "/links" },
        ]}
        current="Details"
      />
    </MemoryRouter>,
  );
  const nav = within(screen.getByRole("navigation", { name: "Breadcrumb" }));
  expect(nav.getAllByRole("link").map((el) => el.textContent)).toEqual([
    "Home",
    "Links",
  ]);
  expect(nav.getByText("Details")).toHaveAttribute("aria-current", "page");
  expect(
    nav
      .getAllByText("›")
      .every((el) => el.getAttribute("aria-hidden") === "true"),
  ).toBe(true);
});
it("hides pagination for no results and disables both boundaries for a single page", () => {
  const { rerender } = render(
    <Pagination page={1} totalPages={0} onChange={vi.fn()} />,
  );
  expect(screen.queryByRole("navigation")).toBeNull();
  rerender(<Pagination page={1} totalPages={1} onChange={vi.fn()} />);
  expect(button("Previous page")).toBeDisabled();
  expect(button("Next page")).toBeDisabled();
});
it("bounds the number of controls even for a million pages", async () => {
  const change = vi.fn(),
    user = userEvent.setup();
  render(<Pagination page={500} totalPages={1000000} onChange={change} />);
  expect(screen.getAllByRole("button")).toHaveLength(7);
  expect(screen.getAllByText("…")).toHaveLength(2);
  await user.click(button("Page 500"));
  expect(change).not.toHaveBeenCalled();
  await user.click(button("Next page"));
  await user.click(button("Previous page"));
  await user.click(button("Page 1000000"));
  expect(change.mock.calls).toEqual([[501], [499], [1000000]]);
});
it("clamps invalid or stale pages without requesting invalid transitions", async () => {
  const change = vi.fn(),
    user = userEvent.setup();
  const { rerender } = render(
    <Pagination page={-6} totalPages={20} onChange={change} />,
  );
  await user.click(button("Previous page"));
  rerender(<Pagination page={15} totalPages={4} onChange={change} />);
  expect(button("Page 4")).toHaveAttribute("aria-current", "page");
  await user.click(button("Next page"));
  expect(change).not.toHaveBeenCalled();
  await user.click(button("Previous page"));
  expect(change).toHaveBeenCalledWith(3);
});
function menu() {
  const action = vi.fn();
  const view = render(
    <MemoryRouter>
      <DropdownMenu
        label="Options"
        trigger="Options"
        items={[
          { label: "Open", to: "/open" },
          { label: "Disabled", disabled: true, action },
          { label: "Clear", action, separate: true, destructive: true },
        ]}
      />
      <button>Outside</button>
    </MemoryRouter>,
  );
  return { action, user: userEvent.setup(), ...view };
}
it("navigates menu edges, wraps, honors disabled items and restores focus", async () => {
  const { action, user } = menu();
  await user.tab();
  await user.keyboard("{ArrowUp}");
  expect(screen.getByText("Clear")).toHaveFocus();
  await user.keyboard("{ArrowDown}");
  expect(screen.getByText("Open")).toHaveAttribute("href", "/open");
  expect(screen.getByText("Open")).toHaveFocus();
  await user.keyboard("{ArrowDown}{Enter}");
  expect(action).not.toHaveBeenCalled();
  await user.keyboard("{End}{Enter}");
  expect(action).toHaveBeenCalledOnce();
  expect(button("Options")).toHaveFocus();
  expect(screen.queryByRole("menu")).toBeNull();
});
it("dismisses on Escape and outside interaction and removes listeners on unmount", async () => {
  const { user, unmount } = menu();
  await user.click(button("Options"));
  await user.keyboard("{Escape}");
  expect(button("Options")).toHaveFocus();
  await user.keyboard("{Enter}");
  await user.click(button("Outside"));
  expect(screen.queryByRole("menu")).toBeNull();
  expect(button("Outside")).toHaveFocus();
  await user.click(button("Options"));
  unmount();
  window.dispatchEvent(new Event("resize"));
  expect(screen.queryByRole("menu")).toBeNull();
});
