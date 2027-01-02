import { chromium, firefox, webkit, expect } from "@playwright/test";
import { createServer } from "vite";
import AxeBuilder from "@axe-core/playwright";
import assert from "node:assert/strict";
import { URL } from "node:url";
import console from "node:console";
const origin = "http://127.0.0.1:5191",
  dir = "../docs/Frontend/phase-03/evidence/phase3e/";
const server = await createServer({
  server: { host: "127.0.0.1", port: 5191, strictPort: true, open: false },
});
const scans = {},
  failures = [];
async function run(engine) {
  const name = engine.name();
  const browser = await engine.launch(
    name === "chromium" ? { channel: "chrome" } : {},
  );
  try {
    for (const width of [320, 390, 768, 1280, 1440]) {
      const ctx = await browser.newContext({
        viewport: { width, height: 900 },
        reducedMotion: "reduce",
        serviceWorkers: "block",
      });
      const p = await ctx.newPage();
      p.setDefaultTimeout(4000);
      const errors = [];
      p.on("pageerror", (e) => errors.push(e.message));
      await p.route("**/*", (r) => {
        const u = new URL(r.request().url());
        if (u.origin === origin) return r.continue();
        errors.push(u.origin);
        return r.abort();
      });
      const role = (what, label, root = p) =>
        root.getByRole(what, { name: label, exact: true });
      const btn = (label, root) => role("button", label, root);
      const key = (k) => p.keyboard.press(k);
      const enter = async (b) => {
        await b.focus();
        await key("Enter");
      };
      const menu = p.getByRole("menu"),
        drawer = p.getByRole("dialog");
      const bounds = async (el) => {
        const r = await el.boundingBox(),
          v = p.viewportSize();
        assert(
          r &&
            r.x >= -1 &&
            r.y >= -1 &&
            r.x + r.width <= v.width + 1 &&
            r.y + r.height <= v.height + 1,
          "bounds " + JSON.stringify(r),
        );
      };
      async function fits() {
        const bad = await p.evaluate(() => {
          const issues = [];
          if (
            globalThis.document.documentElement.scrollWidth >
            globalThis.innerWidth + 1
          )
            issues.push("document");
          for (const el of globalThis.document.querySelectorAll(
            "h1,h2,h3,button,a,li,p,[role=menu],dialog",
          )) {
            if (!el.getClientRects().length || el.classList.contains("sr-only"))
              continue;
            const r = el.getBoundingClientRect();
            if (
              el.scrollWidth > el.clientWidth + 2 ||
              r.x < -1 ||
              r.right > globalThis.innerWidth + 1 ||
              (el.matches("button,a") && r.height < 43)
            )
              issues.push([
                el.textContent.slice(0, 28),
                r.x,
                r.width,
                r.height,
                el.scrollWidth,
                el.clientWidth,
              ]);
          }
          return issues;
        });
        assert.deepEqual(bad, []);
      }
      for (const theme of ["light", "dark"]) {
        const id = [name, width, theme].join("-");
        const shot = async (state, fullPage = false) =>
          p.screenshot({ path: dir + id + "-" + state + ".png", fullPage });
        async function scan(state) {
          const { violations } = await new AxeBuilder({ page: p }).analyze();
          if (violations.length)
            console.log(
              id,
              state,
              JSON.stringify(
                violations.map((v) => [
                  v.id,
                  v.nodes[0].target,
                  v.nodes[0].failureSummary,
                ]),
              ).slice(0, 700),
            );
          assert.equal(violations.length, 0, "axe " + state);
          scans[state] = (scans[state] ?? 0) + 1;
        }
        try {
          await p.setViewportSize({ width, height: 900 });
          await p.emulateMedia({ colorScheme: theme, reducedMotion: "reduce" });
          await p.goto(origin + "/__preview/navigation");
          await p.evaluate(() =>
            globalThis.localStorage.removeItem("linkforge.appearance"),
          );
          await p.reload();
          await expect(p.locator("html")).toHaveAttribute("data-theme", theme);
          await p.locator("main img").evaluate((el) => {
            el.scrollIntoView();
            return el.decode();
          });
          await p.evaluate(async () => {
            await globalThis.document.fonts.ready;
            globalThis.scrollTo(0, 0);
          });
          await p.mouse.move(1, 1);
          const rail = p.locator("aside"),
            mobile = width < 1024;
          const toggle = btn("Open navigation"),
            collapse = btn("Collapse sidebar");
          await expect(rail).toHaveCount(mobile ? 0 : 1);
          await expect(role("navigation", "Breadcrumb")).toHaveCount(
            width < 640 ? 0 : 1,
          );
          await expect(p.getByRole("banner")).toBeVisible();
          await expect(p.locator("h1")).toHaveText("Workspace guide");
          await expect(p.locator("h2")).toHaveCount(2);
          await expect(btn("Previous page")).toBeDisabled();
          await expect(btn("ML Mira · Account menu")).toBeVisible();
          await fits();
          await shot("shell", true);
          await scan("shell-first");
          await key("Tab");
          await expect(role("link", "Skip to main content")).toBeFocused();
          await shot("skip");
          await key("Enter");
          await expect(p.getByRole("main")).toBeFocused();
          if (mobile) {
            await enter(toggle);
            await expect(drawer).toBeVisible();
            await expect(btn("Close dialog")).toBeFocused();
            await expect(drawer.locator("a[aria-current=page]")).toHaveText(
              "Overview",
            );
            await key("Shift+Tab");
            await expect(drawer.locator("button").last()).toBeFocused();
            await key("Tab");
            await expect(btn("Close dialog")).toBeFocused();
            await btn("ML Mira · Account menu").evaluate((el) => el.focus());
            await expect(btn("Close dialog")).toBeFocused();
            await expect(p.locator("html")).toHaveCSS("overflow", "hidden");
            await bounds(drawer);
            await fits();
            await shot("drawer");
            await scan("drawer");
            await enter(btn("ML Mira · Workspace menu", drawer));
            await bounds(menu);
            await shot("nested");
            await scan("nested");
            await key("Escape");
            await expect(menu).toHaveCount(0);
            await expect(btn("ML Mira · Workspace menu", drawer)).toBeFocused();
            await key("Escape");
            await expect(toggle).toBeFocused();
            await enter(toggle);
            await enter(role("link", "Link samples New", drawer));
            await expect(drawer).toHaveCount(0);
            await expect(p.locator("h1")).toHaveText("Link samples");
            await expect(p.locator("html")).not.toHaveCSS("overflow", "hidden");
          } else {
            await expect(rail).toHaveCSS("width", "256px");
            await expect(rail.locator("a[aria-current=page]")).toHaveText(
              "Overview",
            );
            await enter(collapse);
            await expect(rail).toHaveCSS("width", "80px");
            await role("link", "Link samples", rail).focus();
            await expect(p.getByRole("tooltip")).toBeVisible();
            await fits();
            await shot("compact");
            await scan("compact-focus");
            await key("Enter");
            await expect(p.locator("h1")).toHaveText("Link samples");
            await enter(btn("Expand sidebar"));
          }
          await enter(btn("ML Mira · Account menu"));
          await expect(menu.getByRole("menuitem").first()).toBeFocused();
          await key("ArrowDown");
          const disabled = role("menuitem", "Workspace management");
          await expect(disabled).toBeFocused();
          await key("Enter");
          await expect(menu).toBeVisible();
          await key("End");
          await expect(role("menuitem", "Reset example")).toBeFocused();
          await key("Home");
          await bounds(menu);
          await fits();
          await shot("account");
          await scan("account");
          await key("Escape");
          await expect(btn("ML Mira · Account menu")).toBeFocused();
          await enter(btn("Test long labels"));
          await fits();
          await shot("long", true);
          if (mobile) {
            await enter(toggle);
            await fits();
            await shot("long-drawer");
            await key("Escape");
          }
          const tabs = p.getByRole("tablist");
          await role("tab", "Navigation").focus();
          await key("End");
          await expect(role("tab", "Keyboard")).toBeFocused();
          await expect(role("tab", "Navigation")).toHaveAttribute(
            "aria-selected",
            "true",
          );
          await key("ArrowLeft");
          await expect(role("tab", "Layout")).toBeFocused();
          await key("Space");
          await expect(p.getByRole("tabpanel")).toContainText(
            "Responsive columns",
          );
          await tabs.evaluate((el) => el.scrollIntoView({ block: "center" }));
          await shot("tabs");
          await scan("selected-focus");
          await btn("Next page").click();
          await expect(
            p
              .getByRole("navigation", { name: "Pagination" })
              .locator("[aria-current=page]:visible"),
          ).toContainText("2");
          await fits();
          if (width >= 768) {
            await btn("Page 1000000").click();
            await expect(btn("Next page")).toBeDisabled();
            await scan("last");
          }
          await shot("pagination", true);
          await enter(btn("Collection actions"));
          await bounds(menu);
          await fits();
          await shot("actions");
          await p.locator("h1").click();
          await expect(menu).toHaveCount(0);
          assert.equal(
            await p.evaluate(() => globalThis.document.getAnimations().length),
            0,
          );
          if (width === 768) {
            for (const w of [
              639, 640, 641, 657, 658, 659, 767, 768, 769, 1023, 1024, 1025,
            ]) {
              await p.setViewportSize({ width: w, height: 600 });
              await expect(rail).toHaveCount(w < 1024 ? 0 : 1);
              await expect(role("navigation", "Breadcrumb")).toHaveCount(
                w < 640 ? 0 : 1,
              );
              await p.evaluate(() => globalThis.scrollTo(0, 0));
              await fits();
              await shot("resize" + w);
            }
            await role("link", "Overview", rail).focus();
            await p.setViewportSize({ width: 768, height: 360 });
            await expect(toggle).toBeFocused();
            await enter(toggle);
            await enter(btn("ML Mira · Workspace menu", drawer));
            await bounds(menu);
            await shot("short-overlay");
            await p.emulateMedia({
              colorScheme: theme === "dark" ? "light" : "dark",
            });
            await expect(p.locator("html")).toHaveAttribute(
              "data-theme",
              theme === "dark" ? "light" : "dark",
            );
            await expect(menu).toBeVisible();
            await key("Escape");
            await p.emulateMedia({ colorScheme: theme });
            await p.setViewportSize({ width: 1024, height: 600 });
            await expect(drawer).toHaveCount(0);
            await expect(collapse).toBeFocused();
            await expect(p.locator("html")).not.toHaveCSS("overflow", "hidden");
            await p.setViewportSize({ width: 768, height: 360 });
            await enter(toggle);
            await p.mouse.click(752, 120);
            await expect(drawer).toHaveCount(0);
          }
          assert.deepEqual(errors, []);
          console.log(id, "PASS");
        } catch (e) {
          console.log(id, e.message.slice(0, 470));
          failures.push(id);
        }
      }
      await ctx.close();
    }
  } finally {
    await browser.close();
  }
}
await server.listen();
try {
  const results = await Promise.allSettled(
    [chromium, firefox, webkit].map(run),
  );
  for (const result of results)
    if (result.status === "rejected") throw result.reason;
} finally {
  await server.close();
}
console.log({ scans, failures });
assert.equal(failures.length, 0);
assert.equal(
  Object.values(scans).reduce((a, b) => a + b, 0),
  156,
);
