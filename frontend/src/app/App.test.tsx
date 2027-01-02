import { onlineManager } from "@tanstack/react-query";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { expect, it, vi } from "vitest";
import { App, Boundary, safeReturn } from "./App";
import { createRuntime } from "./runtime";
function open(path: string, signed = false) {
  const runtime = createRuntime();
  if (signed) runtime.session.establish("test", 60);
  render(
    <MemoryRouter initialEntries={[path]}>
      <App runtime={runtime} />
    </MemoryRouter>,
  );
  return runtime;
}
it.each([
  ["/", "Infrastructure"],
  ["/about", "About"],
  ["/login", "Sign in"],
  ["/register", "Register"],
  ["/app/help", "Sign in"],
  ["/missing", "Page not found"],
] as const)("routes %s", (path, title) => {
  open(String(path));
  expect(screen.getByRole("heading", { level: 1, name: title })).toHaveFocus();
});
it.each([
  ["/app", "Overview"],
  ["/app/links", "My links"],
  ["/app/analytics", "Analytics"],
  ["/app/account", "Account"],
  ["/app/help", "Help"],
  ["/app/help/start", "Getting started"],
  ["/app/links/new", "Create link"],
  ["/app/links/by/new", "Link details · new"],
  ["/app/analytics/aBC", "Link analytics · aBC"],
] as const)("guards %s while preserving case", (path, name) => {
  const runtime = open(path, true);
  expect(screen.getByRole("heading", { name })).toBeVisible();
  expect(document.title).toBe(name + " | LinkForge");
  runtime.query.clear();
});
it.each([
  "/app",
  "/app/links",
  "/app/links/new",
  "/app/links/by/New",
  "/app/analytics",
  "/app/analytics/New",
  "/app/account",
  "/app/help/start",
])("blocks anonymous access to %s", (path) => {
  open(path);
  expect(screen.getByRole("heading", { name: "Sign in" })).toHaveFocus();
});
it("only returns to internal routes", () => {
  for (const path of [
    "//evil.test",
    "https://evil.test",
    "/app/../evil",
    "/app/help?url=//evil",
    "/app/edit",
  ])
    expect(safeReturn(path)).toBe("/app");
  expect(safeReturn("/app/links/by/AbC")).toBe("/app/links/by/AbC");
});
it("checks health only on keyboard activation", async () => {
  const user = userEvent.setup();
  const pending = Promise.withResolvers<Response>();
  const fn = vi.fn(() => pending.promise);
  vi.stubGlobal("fetch", fn);
  open("/");
  expect(fn).not.toHaveBeenCalled();
  screen.getByRole("button", { name: "Check health" }).focus();
  await user.keyboard("{Enter}");
  expect(await screen.findByText("Checking…")).toBeVisible();
  pending.resolve(
    Response.json({ application: "LinkForge", status: "UP", version: "1.0" }),
  );
  expect(await screen.findByText(/LinkForge UP/)).toBeVisible();
});
it("reports offline failures without delaying the health request until reconnect", async () => {
  onlineManager.setOnline(false);
  try {
    const fn = vi.fn().mockRejectedValue(new TypeError());
    vi.stubGlobal("fetch", fn);
    open("/");
    await userEvent.click(screen.getByText("Check health"));
    expect(await screen.findByText("Unavailable")).toBeVisible();
    expect(fn).toHaveBeenCalledTimes(1);
  } finally {
    onlineManager.setOnline(true);
  }
});
it("reports unavailable", async () => {
  vi.stubGlobal("fetch", vi.fn().mockRejectedValue(Error()));
  open("/");
  await userEvent.click(screen.getByText("Check health"));
  expect(await screen.findByText("Unavailable")).toBeVisible();
});
it("offers safe recovery from render failure", () => {
  function Broken(): never {
    throw Error("synthetic");
  }
  const spy = vi.spyOn(console, "error").mockImplementation(() => undefined);
  try {
    render(
      <Boundary>
        <Broken />
      </Boundary>,
    );
    expect(screen.getByRole("link", { name: "Reload home" })).toHaveAttribute(
      "href",
      "/",
    );
  } finally {
    spy.mockRestore();
  }
});
