import { chromium, firefox, webkit, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { createServer } from "vite";
import { URL } from "node:url";
import console from "node:console";
import assert from "node:assert/strict";
const server = await createServer({
  server: { host: "127.0.0.1", port: 5188, strictPort: true, open: false },
});
const origin = "http://127.0.0.1:5188",
  dir = "../docs/Frontend/phase-03/evidence/phase3d/";
let failed = 0,
  scans = 0;
async function run(engine) {
  const name = engine.name();
  const browser = await engine.launch(
    name === "chromium" ? { channel: "chrome" } : {},
  );
  try {
    for (const width of [320, 390, 768, 1280, 1440]) {
      const context = await browser.newContext({
        viewport: { width, height: 900 },
        reducedMotion: "reduce",
        serviceWorkers: "block",
      });
      const page = await context.newPage();
      const errors = [];
      page.setDefaultTimeout(4500);
      page.on("pageerror", (e) => errors.push(e.message));
      await page.route("**/*", (route) => {
        if (new URL(route.request().url()).origin === origin)
          return route.continue();
        errors.push(route.request().url());
        return route.abort();
      });
      await page.goto(origin);
      const box = page.getByRole("region", { name: "Feedback showcase" });
      await box.waitFor();
      // The whole showcase is taller than the viewport. Reveal the lazy image itself.
      const illustration = box.locator("img");
      await illustration.scrollIntoViewIfNeeded();
      await expect(illustration).toHaveJSProperty("complete", true);
      await illustration.evaluate((el) => el.decode());
      await page.evaluate(() => globalThis.document.fonts.ready);
      const btn = (name, root = box) =>
        root.getByRole("button", { name, exact: true });
      const key = (k) => page.keyboard.press(k);
      for (const theme of ["light", "dark"]) {
        const id = [name, width, theme].join("-");
        const path = (state) => dir + id + state + ".png";
        async function axe(selector) {
          const { violations } = await new AxeBuilder({ page })
            .include(selector)
            .analyze();
          scans++;
          for (const v of violations)
            console.log(id, v.id, v.nodes[0].target, v.nodes[0].failureSummary);
          assert.equal(violations.length, 0);
        }
        try {
          await btn(
            theme === "dark" ? "Dark theme" : "Light theme",
            page,
          ).click();
          await expect(page.locator("html")).toHaveAttribute(
            "data-theme",
            theme,
          );
          await page.mouse.move(1, 1);
          await box.evaluate((el) => el.scrollIntoView());
          assert(
            await box.evaluate((el) => {
              const doc = el.ownerDocument;
              return (
                doc.documentElement.scrollWidth <=
                  doc.documentElement.clientWidth + 1 &&
                [...el.querySelectorAll("div,button,p,h2,h3")].every(
                  (n) => n.scrollWidth <= n.clientWidth + 1,
                ) &&
                [...el.querySelectorAll("button")].every(
                  (n) => n.offsetHeight >= 44,
                ) &&
                el.getAnimations({ subtree: true }).length === 0
              );
            }),
            "reflow, targets or motion",
          );
          await box.screenshot({ path: path("") });
          await axe('[aria-label="Feedback showcase"]');
          const launch = btn("Clear draft");
          await launch.focus();
          await key("Enter");
          const modal = box.getByRole("alertdialog");
          const cancel = btn("Cancel", modal),
            confirm = btn("Clear draft", modal);
          await expect(cancel).toBeFocused();
          await key("Shift+Tab");
          await expect(confirm).toBeFocused();
          await key("Tab");
          await expect(cancel).toBeFocused();
          await btn("View details").evaluate((el) => el.focus());
          await expect(cancel).toBeFocused();
          assert(
            await modal.evaluate(
              (el) =>
                el.matches(":modal") &&
                el.scrollWidth <= el.clientWidth + 1 &&
                el.ownerDocument.defaultView.getComputedStyle(
                  el.ownerDocument.documentElement,
                ).overflow === "hidden",
            ),
          );
          await modal.screenshot({ path: path("-confirm") });
          await axe("dialog");
          await key("Escape");
          await expect(launch).toBeFocused();
          await expect(modal).toHaveCount(0);
          const about = btn("About examples");
          await about.focus();
          await expect(about).toHaveAccessibleDescription(
            "Actions here affect this preview only.",
          );
          await key("Escape");
          await expect(page.getByRole("tooltip")).toHaveCount(0);
          if (width === 320 || width === 1440) {
            const details = btn("View details");
            await details.focus();
            await key("Enter");
            await expect(box.getByRole("dialog")).toBeVisible();
            await btn("Done").focus();
            await expect(
              box.getByRole("dialog").getByRole("tooltip"),
            ).toBeVisible();
            await box
              .getByRole("dialog")
              .screenshot({ path: path("-details") });
            await key("Escape");
            await expect(page.getByRole("tooltip")).toHaveCount(0);
            await expect(btn("Done")).toBeFocused();
            await key("Escape");
            await expect(details).toBeFocused();
            const trigger = btn("Show error");
            await trigger.focus();
            await key("Enter");
            await key("Enter");
            await expect(trigger).toBeFocused();
            const notifications = page.getByRole("region", {
              name: "Notifications",
            });
            await expect(notifications.getByText("Example error")).toHaveCount(
              1,
            );
            await notifications.screenshot({ path: path("-toast") });
            await axe('[aria-label="Notifications"]');
            await btn("Dismiss error", notifications).click();
            await launch.click();
            await confirm.click();
            await key("Escape");
            await expect(confirm).toBeDisabled();
            await expect(cancel).toBeDisabled();
            await modal.screenshot({ path: path("-pending") });
            await expect(modal).toHaveCount(0);
            await btn("Dismiss success", notifications).click();
            // A dismissed toast can leave the pointer over a banner action at 320px.
            // Isolate the motion probe from a hover transition started in normal mode.
            await page.mouse.move(1, 1);
            await page.emulateMedia({ reducedMotion: "no-preference" });
            assert(
              await box.evaluate(
                (el) => el.getAnimations({ subtree: true }).length > 0,
              ),
            );
            await page.emulateMedia({ reducedMotion: "reduce" });
            // Allow the media query change to reach the renderer before the next theme.
            await page.waitForFunction(
              () =>
                globalThis.matchMedia("(prefers-reduced-motion: reduce)")
                  .matches,
            );
            await box.evaluate(
              (el) =>
                new Promise((resolve) => {
                  const win = el.ownerDocument.defaultView;
                  win.requestAnimationFrame(() =>
                    win.requestAnimationFrame(resolve),
                  );
                }),
            );
          }
          assert.deepEqual(errors, []);
          console.log(id, "pass");
        } catch (e) {
          failed++;
          console.log(id, e.message.slice(0, 500));
          await page.reload();
        }
      }
      await context.close();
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
console.log({ scans, failed });
assert.equal(failed, 0);
assert.equal(scans, 72);
