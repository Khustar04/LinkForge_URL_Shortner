import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi, afterEach } from "vitest";
import { ThemeProvider, ThemeSwitcher } from "./Theme";

function setup(dark = false) {
  const media = Object.assign(new EventTarget(), { matches: dark });
  vi.stubGlobal("matchMedia", () => media);
  const remove = vi.spyOn(media, "removeEventListener");
  const view = render(
    <ThemeProvider>
      <ThemeSwitcher />
    </ThemeProvider>,
  );
  return {
    user: userEvent.setup(),
    remove,
    unmount: view.unmount,
    system(value: boolean) {
      act(() => {
        media.matches = value;
        media.dispatchEvent(new Event("change"));
      });
    },
  };
}
const button = (name: string) =>
  screen.getByRole("button", { name: name + " theme" });
const theme = () => document.documentElement.dataset.theme;
afterEach(() => {
  vi.restoreAllMocks();
  localStorage.removeItem("linkforge.appearance");
});

it("tracks system changes and releases the listener on unmount", () => {
  const { system, remove, unmount } = setup(true);
  expect(button("System")).toHaveAttribute("aria-pressed", "true");
  expect(theme()).toBe("dark");
  system(false);
  expect(theme()).toBe("light");
  unmount();
  expect(remove).toHaveBeenCalledWith("change", expect.any(Function));
});
it.each(["Light", "Dark"])(
  "keeps explicit %s through OS changes and remount",
  async (name) => {
    const { user, system, unmount } = setup();
    await user.click(button(name));
    system(true);
    system(false);
    expect(theme()).toBe(name.toLowerCase());
    expect(localStorage.getItem("linkforge.appearance")).toBe(
      name.toLowerCase(),
    );
    unmount();
    setup(name === "Light");
    expect(theme()).toBe(name.toLowerCase());
    expect(button(name)).toHaveAttribute("aria-pressed", "true");
  },
);
it("offers keyboard selection and resumes system tracking", async () => {
  const { user, system } = setup(true);
  expect(screen.getByRole("group", { name: "Appearance" })).toBeVisible();
  await user.tab();
  expect(button("Light")).toHaveFocus();
  await user.keyboard(" ");
  expect(theme()).toBe("light");
  await user.tab();
  await user.keyboard("{Enter}");
  expect(theme()).toBe("dark");
  system(false);
  expect(theme()).toBe("light");
  expect(localStorage.getItem("linkforge.appearance")).toBe("system");
});
it("falls back to system on invalid preference", () => {
  localStorage.setItem("linkforge.appearance", "invalid");
  setup(true);
  expect(theme()).toBe("dark");
  expect(button("System")).toHaveAttribute("aria-pressed", "true");
});
it("keeps a usable in-page preference with storage blocked", async () => {
  vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
    throw new Error("blocked");
  });
  vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
    throw new Error("blocked");
  });
  const { user } = setup(true);
  expect(theme()).toBe("dark");
  await user.click(button("Light"));
  expect(theme()).toBe("light");
});
